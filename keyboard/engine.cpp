#include "engine.h"
#include "mixed.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <queue>
#include <string>
#include <string_view>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <unordered_set>
#include <utility>
#include <vector>

namespace {
using Str = std::string_view;
using Id = uint32_t;
constexpr Id mask = 0xffffff;
constexpr size_t header = 80;
constexpr int beam = 6;

struct Word {
    Str text, reading;
    Id frequency;
};

struct Index {
    size_t base, count, blocks;
};

struct Input {
    std::string key;
    std::array<int, 65> consumed{};
    std::array<bool, 65> boundary{};

    bool parse(Str raw, bool phone) {
        int position = 0;
        for (char ch : raw) {
            if (ch == ' ' || ch == '\'') boundary[key.size()] = true;
            else {
                if (ch >= 'A' && ch <= 'Z') ch += 'a' - 'A';
                if (phone ? (ch < '2' || ch > '9') : (ch < 'a' || ch > 'z')) return false;
                key += ch;
            }
            consumed[key.size()] = ++position;
        }
        return !key.empty();
    }

    // A user-specified break cannot land inside a matched syllable.
    // Count compressed syllables for scoring, including mixed forms.
    int match(Str reading, Id bits, size_t start) const {
        int abbreviated = 0;
        size_t pos = start;
        while (!reading.empty()) {
            size_t len = std::min(reading.find(' '), reading.size());
            bool shortForm = (bits & 1) && len > 1;
            size_t width = shortForm ? 1 : len;
            if (!width || pos + width > 64) return -1;
            for (size_t j = 1; j < width && pos + j < key.size(); ++j)
                if (boundary[pos + j]) return -1;
            if (shortForm) ++abbreviated;
            if (bits != 255) bits >>= 1;
            pos += width;
            reading.remove_prefix(std::min(len + 1, reading.size()));
        }
        return abbreviated;
    }
};

struct Output {
    int limit;
    std::string& data;
    std::unordered_set<std::string> seen;

    bool full() const { return static_cast<int>(seen.size()) >= limit; }
    void add(int consumed, Str text, Str reading) {
        if (full() || text.empty() || !seen.emplace(text).second) return;
        if (!data.empty()) data += '\n';
        data += std::to_string(consumed);
        data += '\t';
        data += text;
        data += '\t';
        data += reading;
    }
};

struct Path {
    std::string text, reading;
    double score;
    int consumed;
    int shortcuts = 0;
    bool operator<(const Path& other) const { return score > other.score; }
};

using Paths = std::vector<Path>;
void offer(Paths& paths, const Path& prior, Word next, double score, int consumed, int shorts) {
    if (paths.size() >= beam && paths.back().score >= score) return;
    Path value{prior.text, prior.reading, score, consumed, prior.shortcuts + shorts};
    value.text += next.text;
    if (!value.reading.empty()) value.reading += ' ';
    value.reading += next.reading;
    auto same = std::find_if(paths.begin(), paths.end(), [&](const Path& p) { return p.text == value.text; });
    if (same != paths.end()) {
        if (same->score >= score) return;
        paths.erase(same);
    }
    paths.insert(std::upper_bound(paths.begin(), paths.end(), value), std::move(value));
    if (paths.size() > beam) paths.pop_back();
}

// Match a word to ordered visits. Crossing a row of intermediate keys on a
// straight segment is cheap. Skipping a turn or doubling back is expensive.
struct Glide {
    std::string visits;
    float skip[64][64];

    struct Point { float x, y; };
    static Point center(char letter) {
        constexpr Str keys = "qwertyuiopasdfghjklzxcvbnm";
        size_t i = keys.find(letter);
        if (i < 10) return {float(i), 0};
        if (i < 19) return {float(i - 10) + .5f, 1};
        return {float(i - 19) + 1.5f, 2};
    }

    bool parse(Str raw) {
        for (char c : raw) {
            if (c < 'a' || c > 'z') return false;
            if (visits.empty() || c != visits.back()) visits += c;
        }
        if (visits.size() < 3) return false;
        std::array<Point, 64> points;
        std::transform(visits.begin(), visits.end(), points.begin(), center);
        for (size_t i = 0; i + 1 < visits.size(); ++i) {
            skip[i][i + 1] = 0;
            for (size_t j = i + 2; j < visits.size(); ++j) {
                float dx = points[j].x - points[i].x, dy = points[j].y - points[i].y;
                float norm = std::max(.01f, dx * dx + dy * dy);
                float error = 0, progress = 0;
                for (size_t k = i + 1; k < j; ++k) {
                    float x = points[k].x - points[i].x, y = points[k].y - points[i].y;
                    float t = std::clamp((x * dx + y * dy) / norm, progress, 1.f);
                    progress = t;
                    x -= t * dx;
                    y -= t * dy;
                    error += x * x + y * y;
                }
                skip[i][j] = .32f * (j - i - 1) + 1.5f * error;
            }
        }
        return true;
    }

    float cost(Str spelling) const {
        constexpr float miss = 1e6f;
        const size_t n = visits.size();
        if (spelling.empty() || spelling.front() != visits.front() ||
            spelling.back() != visits.back()) return miss;
        // Descending positions keep each visit available to only one letter.
        std::array<float, 64> costs;
        costs.fill(miss);
        costs[0] = 0;
        size_t matched = 1;
        char previous = spelling.front();
        for (char c : spelling.substr(1)) {
            if (c == '\'' || c == previous) continue;
            previous = c;
            bool found = false;
            for (size_t j = n - 1; j >= matched; --j) {
                float best = miss;
                if (visits[j] == c) {
                    for (size_t i = matched - 1; i < j; ++i)
                        if (costs[i] < miss) best = std::min(best, costs[i] + skip[i][j]);
                }
                costs[j] = best;
                found |= best < miss;
            }
            if (!found) return miss;
            ++matched;
        }
        // The trace must visit three keys, but a straight sweep may spell
        // just two distinct letters ("tyuio" -> "to" or "too").
        return costs[n - 1];
    }
};

// Each template contains six equally spaced points per stroke in a shared
// 16x16 box. Match the entire polyline, including the inside of turns.
struct Ink {
    static constexpr size_t strokes = 40, samples = 6;
    struct Point { float x, y; };
    std::array<Point, strokes * samples> points;
    size_t count = 0;
    bool dot = false;

    static Point point(Str path, size_t i) {
        return {float(path[2 * i] - 'a'), float(path[2 * i + 1] - 'a')};
    }

    void sample(Str path) {
        std::array<float, 512> distance;
        distance[0] = 0;
        for (size_t i = 1; i < path.size() / 2; ++i) {
            auto a = point(path, i - 1), b = point(path, i);
            float dx = b.x - a.x, dy = b.y - a.y;
            distance[i] = distance[i - 1] + std::sqrt(dx * dx + dy * dy);
        }
        float length = distance[path.size() / 2 - 1];
        auto* stroke = points.data() + samples * count++;
        if (!length) {
            std::fill_n(stroke, samples, point(path, 0));
            return;
        }
        stroke[0] = point(path, 0);
        size_t i = 1;
        for (size_t j = 1; j + 1 < samples; ++j) {
            float target = length * j / (samples - 1);
            while (distance[i] < target) ++i;
            float t = (target - distance[i - 1]) / (distance[i] - distance[i - 1]);
            auto a = point(path, i - 1), b = point(path, i);
            stroke[j] = {a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t};
        }
        stroke[samples - 1] = point(path, path.size() / 2 - 1);
    }

    bool parse(Str raw) {
        Point lo{25, 25}, hi{0, 0};
        if (raw.back() == '/') return false;
        while (!raw.empty()) {
            Str path = raw.substr(0, raw.find('/'));
            if (count == strokes || path.empty() || path.size() % 2 ||
                path.find_first_not_of("abcdefghijklmnopqrstuvwxyz") != Str::npos) return false;
            for (size_t i = 0; i < path.size() / 2; ++i) {
                auto p = point(path, i);
                lo.x = std::min(lo.x, p.x);
                hi.x = std::max(hi.x, p.x);
                lo.y = std::min(lo.y, p.y);
                hi.y = std::max(hi.y, p.y);
            }
            sample(path);
            raw.remove_prefix(std::min(raw.size(), path.size() + 1));
        }
        float width = hi.x - lo.x, height = hi.y - lo.y, side = std::max(width, height);
        if (!side) {
            dot = count == 1;
            return dot;
        }
        float sx = 30 / (width + side), sy = 30 / (height + side);
        for (size_t i = 0; i < count * samples; ++i) {
            auto& p = points[i];
            p.x = 7.5f + (p.x - (lo.x + hi.x) / 2) * sx;
            p.y = 7.5f + (p.y - (lo.y + hi.y) / 2) * sy;
        }
        return true;
    }

    float cost(const uint8_t* pattern) const {
        float total = 0, x = 0, y = 0;
        for (size_t i = 0; i < count * samples; i += samples) {
            float firstX = 0, firstY = 0;
            for (size_t j = i; j < i + samples; ++j) {
                float dx = points[j].x - (pattern[j] >> 4);
                float dy = points[j].y - (pattern[j] & 15);
                x += dx;
                y += dy;
                total += dx * dx + dy * dy;
                if (j == i) {
                    firstX = dx;
                    firstY = dy;
                } else if (j == i + samples - 1) {
                    // Direction helps separate strokes with nearby centers.
                    total += .4f * ((dx - firstX) * (dx - firstX) + (dy - firstY) * (dy - firstY));
                }
            }
        }
        // A hook or a long last stroke can move the bounding box. Allow
        // part of that shift while retaining the relative stroke positions.
        float n = samples * count;
        return (total - .8f * (x * x + y * y) / n) / n;
    }
};

struct Invalid {};

class Lexicon {
    void* mapping = MAP_FAILED;
    size_t mapped = 0;
    const uint8_t* bytes = nullptr;
    size_t size = 0, pool = 0, rows = 0;
    size_t poolEnd = 0, wubiCount = 0;
    std::array<size_t, Ink::strokes + 1> ink{};
    Index index[4]{};

    Id u32(size_t offset) const {
        const auto* p = bytes + offset;
        return Id(p[0]) | (Id(p[1]) << 8) | (Id(p[2]) << 16) | (Id(p[3]) << 24);
    }

    Str string(Id offset) const {
        if (offset >= poolEnd - pool) throw Invalid{};
        const auto* begin = reinterpret_cast<const char*>(bytes + pool + offset);
        auto* end = static_cast<const char*>(memchr(begin, 0, std::min<size_t>(257, poolEnd - pool - offset)));
        if (!end) throw Invalid{};
        return {begin, static_cast<size_t>(end - begin)};
    }

    Word word(Id item) const {
        size_t rank = item & mask;
        if (rank >= rows) throw Invalid{};
        size_t pos = header + rank * 12;
        return {string(u32(pos)), string(u32(pos + 4)), u32(pos + 8)};
    }

    Str key(Index ix, size_t n) const { return string(u32(ix.base + n * 8)); }
    Id entry(Index ix, size_t n) const { return u32(ix.base + n * 8 + 4); }

    size_t lower(Index ix, Str query) const {
        size_t left = 0, right = ix.count;
        while (left < right) {
            size_t mid = left + (right - left) / 2;
            if (key(ix, mid) < query) left = mid + 1;
            else right = mid;
        }
        return left;
    }

    // Keys are lexical, row IDs are descending frequency. A minimum row ID
    // per 32 entries avoids paging in every word starting with a common key.
    std::vector<Id> prefix(Index ix, Str query, size_t cap) const {
        size_t left = lower(ix, query);
        size_t right = lower(ix, std::string(query) + '\xff');
        std::priority_queue<std::pair<Id, Id>> best;
        for (size_t i = left; i < right;) {
            if (i % 32 == 0 && i + 32 <= right && best.size() == cap &&
                u32(ix.blocks + (i / 32) * 4) >= best.top().first) {
                i += 32;
                continue;
            }
            Id v = entry(ix, i++);
            if (best.size() < cap || (v & mask) < best.top().first) {
                best.emplace(v & mask, v);
                if (best.size() > cap) best.pop();
            }
        }
        std::vector<Id> result(best.size());
        while (!best.empty()) {
            result[best.size() - 1] = best.top().second;
            best.pop();
        }
        return result;
    }

    // Try a single adjacent swap, repeated letter or dropped vowel.
    // Only offer an attested multi-syllable word, never a new sentence.
    void spelling(Output& out, Str q) const {
        if (out.full() || q.size() < 4 || q.size() > 18) return;
        const auto ix = index[0];
        Word best{{}, {}, 0};
        auto probe = [&](const std::string& trial) {
            size_t pos = lower(ix, trial);
            for (size_t end = std::min(ix.count, pos + 6);
                 pos < end && key(ix, pos) == trial; ++pos) {
                const Id id = entry(ix, pos);
                if (id >> 24) continue;
                Word w = word(id);
                if (w.frequency > best.frequency && w.reading.find(' ') != Str::npos) best = w;
            }
        };
        std::string trial(q);
        for (size_t i = 1; i < q.size(); ++i) {
            if (q[i] == q[i-1]) probe(std::string(q).erase(i, 1));
            else {
                std::swap(trial[i-1], trial[i]);
                probe(trial);
                std::swap(trial[i-1], trial[i]);
            }
        }
        if (best.text.empty()) {
            for (size_t i = 1; i < q.size(); ++i)
                for (char vowel : Str("aeiouv")) probe(std::string(q).insert(i, 1, vowel));
        }
        if (!best.text.empty()) out.add(static_cast<int>(q.size()), best.text, best.reading);
    }

    // A separate best path lets a technical token bridge fully spelled
    // Chinese words. Never let it consume a separator or a nine-key digit.
    struct Mixed {
        std::string text;
        double score = 0;
        bool latin = false;
        void extend(Str prefix, double rank, bool previousLatin, Str suffix, bool nextLatin) {
            if (!text.empty() && rank <= score) return;
            text.assign(prefix);
            if (!text.empty() && (previousLatin || nextLatin)) text += ' ';
            text += suffix;
            latin = nextLatin;
            score = rank;
        }
    };

    void chinese(Output& out, Str raw, bool phone) const {
        Input input;
        if (!input.parse(raw, phone)) return;
        const Str q = input.key;
        const Index ix = index[phone ? 1 : 0];
        const bool plain = !phone && q.size() == raw.size();
        std::array<Mixed,65> mixed;
        std::array<Paths, 65> lattice;
        lattice[0].push_back({"", "", 0, 0});
        Paths whole, parts, completion, initials;
        for (size_t start = 0; start < q.size(); ++start) {
            const auto& prior = mixed[start];
            if (lattice[start].empty() && prior.text.empty()) continue;
            if (plain) {
                const auto& paths = lattice[start];
                const auto exact = std::find_if(paths.begin(), paths.end(), [](const Path& p) {
                    return p.shortcuts == 0;
                });
                for (const auto& term : ls::typing::terms) {
                    if (term.key[0] != q[start] || q.substr(start, term.key.size()) != term.key) continue;
                    auto& next = mixed[start + term.key.size()];
                    if (exact != paths.end()) next.extend(exact->text, exact->score - 4, false, term.display, true);
                    if (!prior.text.empty() && !prior.latin)
                        next.extend(prior.text, prior.score - 4, false, term.display, true);
                }
            }
            for (size_t end = start + 1; end <= q.size(); ++end) {
                Str wanted = q.substr(start, end - start);
                size_t at = lower(ix, wanted);
                if (at == ix.count || key(ix, at).substr(0, wanted.size()) != wanted) break;
                // Homophones are already frequency-sorted within one spelling.
                size_t stop = std::min(ix.count, at + (start ? 24 : 192));
                for (; at < stop && key(ix, at) == wanted; ++at) {
                    const Id item = entry(ix, at);
                    Word w = word(item);
                    int shortCount = input.match(w.reading, item >> 24, start);
                    if (shortCount < 0) continue;
                    double cost = std::log(w.frequency + 1.0) - 19.5 - 4.5 * shortCount;
                    if (!shortCount && !prior.text.empty())
                        mixed[end].extend(prior.text, prior.score + cost, prior.latin, w.text, false);
                    if (!start) {
                        auto& list = end == q.size() ? whole :
                                     shortCount && !input.boundary[end] ? initials : parts;
                        list.push_back({std::string(w.text), std::string(w.reading),
                                        cost + 1.5 * end, input.consumed[end], shortCount});
                    }
                    for (const auto& prev : lattice[start]) {
                        double total = prev.score + cost;
                        if (lattice[end].size() == beam && total <= lattice[end].back().score) break;
                        offer(lattice[end], prev, w, total, input.consumed[end], shortCount);
                    }
                }
            }
        }
        std::stable_sort(whole.begin(), whole.end());
        std::stable_sort(parts.begin(), parts.end());
        auto emit = [&](const Path& p) { out.add(p.consumed, p.text, p.reading); };
        const auto& sentences = lattice[q.size()];
        const bool predict = whole.empty() && (sentences.empty() || sentences.front().shortcuts);
        if (!input.boundary[q.size()] && (whole.empty() || out.limit > 1)) {
            for (Id item : prefix(ix, q, 160)) {
                Word w = word(item);
                int shorts = input.match(w.reading, item >> 24, 0);
                if (shorts < 0) continue;
                if (shorts && !predict) continue;
                double score = std::log(w.frequency + 1.0) - 4.5 * shorts;
                completion.push_back({std::string(w.text), std::string(w.reading), score, input.consumed[q.size()]});
            }
            std::stable_sort(completion.begin(), completion.end());
        }
        // A best sentence is useful. A row of invented homophones is not.
        // Keep real alternatives, a selectable prefix and the leading character
        // visible without scrolling past every path generated by the decoder.
        if (parts.empty() && !sentences.empty() && sentences.front().shortcuts &&
            std::none_of(input.boundary.begin(), input.boundary.end(), [](bool b) { return b; })) {
            std::stable_sort(initials.begin(), initials.end());
            parts.swap(initials);
        }
        auto take = [&](const Paths& list, size_t count) {
            size_t before = out.seen.size();
            for (const auto& path : list) {
                if (out.full() || out.seen.size() - before == count) break;
                emit(path);
            }
        };
        // Prefer a frequent word one keystroke away to a speculative split
        // such as ni + ha. Never outrank an exact entry or an explicit break.
        const bool nearlyComplete = whole.empty() && q.size() >= 3 && !completion.empty()
            && completion.front().score >= std::log(20000.0)
            && std::count_if(completion.front().reading.begin(), completion.front().reading.end(),
                             [](char c) { return c != ' '; }) == static_cast<int>(q.size() + 1);
        const bool finishingWord = (predict || nearlyComplete) && !completion.empty();
        const auto& hybrid = mixed[q.size()].text;
        const auto mixedChoice = [&] {
            if (!hybrid.empty()) out.add(static_cast<int>(raw.size()), hybrid, raw);
        };
        if (whole.empty() && q.size() > 2 && (sentences.empty() || sentences.front().shortcuts))
            mixedChoice();
        if (finishingWord) take(completion, 1);
        if (!whole.empty() && !whole.front().shortcuts) emit(whole.front());
        else if (!finishingWord) take(sentences, 1);
        take(whole, 1);
        mixedChoice();
        if (plain && hybrid.empty() && !out.full()) {
            if (q.size() >= 4 && whole.empty()) {
                const auto en = index[2];
                const auto pos = lower(en, q);
                if (pos < en.count && key(en, pos) == q) {
                    const Word w = word(entry(en, pos));
                    out.add(static_cast<int>(raw.size()), w.text, w.text);
                }
            }
            if (whole.empty()) spelling(out, q);
        }
        take(parts, 1);
        for (const auto& part : parts) {
            if (part.reading.find(' ') == Str::npos) { emit(part); break; }
        }
        take(completion, 2);
        if (nearlyComplete && !predict) take(sentences, 1);
        take(whole, 4);
        take(parts, 3);
        take(completion, 4);
        take(whole, 96);
        take(parts, 96);
        take(completion, 96);
        if (whole.empty() && !finishingWord) take(sentences, 96);
    }

    void continuation(Output& out, Str q) const {
        size_t syllables = 0;
        for (unsigned char ch : q) if ((ch & 0xc0) != 0x80) ++syllables;
        if (!syllables || syllables > 64) return;
        for (Id item : prefix(index[3], q, 192)) {
            Word w = word(item);
            if (w.text.size() <= q.size() || w.text.substr(0, q.size()) != q) continue;
            Str reading = w.reading;
            for (size_t i = 0; i < syllables; ++i) {
                size_t pos = reading.find(' ');
                if (pos == Str::npos) { reading = {}; break; }
                reading.remove_prefix(pos + 1);
            }
            if (!reading.empty()) out.add(0, w.text.substr(q.size()), reading);
            if (out.full()) return;
        }
    }

    void english(Output& out, Str raw) const {
        std::string q(raw);
        for (char& ch : q) {
            if (ch >= 'A' && ch <= 'Z') ch += 'a' - 'A';
            if ((ch < 'a' || ch > 'z') && ch != '\'') return;
        }
        if (q.front() == '\'' || q.find("''") != Str::npos) return;
        const Index ix = index[2];
        bool capital = raw.front() >= 'A' && raw.front() <= 'Z';
        bool caps = capital && q.size() > 1 && raw.find_first_of("abcdefghijklmnopqrstuvwxyz") == Str::npos;
        auto emit = [&](Id id) {
            std::string text(word(id).text);
            if (text.empty()) return;
            if (capital && text.front() >= 'a' && text.front() <= 'z') text.front() -= 'a' - 'A';
            if (caps) for (char& c : text) if (c >= 'a' && c <= 'z') c -= 'a' - 'A';
            out.add(static_cast<int>(raw.size()), text, text);
        };
        auto exact = [&](Str s) -> Id {
            size_t pos = lower(ix, s);
            return pos < ix.count && key(ix, pos) == s ? entry(ix, pos) : UINT32_MAX;
        };
        Id match = exact(q);
        auto candidates = prefix(ix, q, 120);
        // A rare short stem may itself be a dictionary entry. Keep it
        // selectable, without hiding a much more frequent completion.
        if (match != UINT32_MAX && q.size() <= 3 && !candidates.empty() &&
            word(candidates.front()).frequency > 16ULL * word(match).frequency)
            emit(candidates.front());
        if (match != UINT32_MAX) emit(match);
        std::vector<Id> edits;
        if (match == UINT32_MAX && !out.full() && q.size() >= 3 && q.size() <= 20 &&
            q.find('\'') == Str::npos) {
            auto check = [&](Str trial) {
                Id id = exact(trial);
                if (id != UINT32_MAX) edits.push_back(id);
            };
            for (size_t i = 1; i < q.size(); ++i) {
                std::string trial = q;
                std::swap(trial[i - 1], trial[i]);
                check(trial);
            }
            if (edits.empty() && q.size() >= 4) {
                for (size_t i = 1; i <= q.size(); ++i) {
                    if (i < q.size()) check(std::string(q).erase(i, 1));
                    for (char c = 'a'; c <= 'z'; ++c) {
                        check(std::string(q).insert(i, 1, c));
                        if (i < q.size()) check(std::string(q).replace(i, 1, 1, c));
                    }
                }
            }
            std::sort(edits.begin(), edits.end());
            edits.erase(std::unique(edits.begin(), edits.end()), edits.end());
            // Prefer a common correction ("teh" -> "the") to a rare place name
            // that happens to begin with the mistyped letters. Never commit it here.
            if (!edits.empty() && (candidates.empty() ||
                word(edits.front()).frequency > 8ULL * word(candidates.front()).frequency))
                emit(edits.front());
        }
        if (!candidates.empty()) emit(candidates.front());
        for (size_t i = 0; i < std::min<size_t>(3, edits.size()); ++i) emit(edits[i]);
        for (Id id : candidates) emit(id);
    }

    bool loadInk(size_t start, size_t end) {
        constexpr size_t directory = 4 * (Ink::strokes + 1);
        constexpr Str notice = "LocalScribe stroke templates,";
        if (end - start < directory || std::memcmp(bytes + start, notice.data(), notice.size()))
            return false;
        const size_t table = end - directory;
        for (size_t i = 0; i <= Ink::strokes; ++i) {
            size_t offset = u32(table + 4 * i);
            if (offset < notice.size() || offset > table - start) return false;
            ink[i] = start + offset;
            if (!i) continue;
            size_t stride = 3 + Ink::samples * i;
            if (ink[i] < ink[i - 1] || (ink[i] - ink[i - 1]) % stride ||
                (ink[i] - ink[i - 1]) / stride > 2048) return false;
        }
        return ink.back() == table;
    }

    void handwriting(Output& out, Str raw) const {
        Ink trace;
        if (!ink[0] || !trace.parse(raw)) return;
        if (trace.dot) {
            out.add(static_cast<int>(raw.size()), "丶", "丶");
            return;
        }
        const size_t stride = 3 + Ink::samples * trace.count;
        std::vector<std::pair<float, Str>> matches;
        for (size_t pos = ink[trace.count - 1]; pos < ink[trace.count]; pos += stride) {
            float distance = trace.cost(bytes + pos + 3);
            if (distance > 22) continue;
            // Only accept a single BMP Han character. Never forward arbitrary
            // asset bytes (including row separators) as a candidate.
            const auto* p = bytes + pos;
            if (p[0] < 0xe3 || p[0] > 0xe9 || (p[0] == 0xe3 && p[1] < 0x90) ||
                (p[1] & 0xc0) != 0x80 || (p[2] & 0xc0) != 0x80) throw Invalid{};
            Str text(reinterpret_cast<const char*>(p), 3);
            matches.emplace_back(std::log1p(distance), text);
        }
        // Use the same shortlist for every requested limit. The language
        // prior breaks close shape matches without dominating the drawing.
        const size_t keep = std::min<size_t>(matches.size(), 128);
        std::partial_sort(matches.begin(), matches.begin() + keep, matches.end());
        matches.resize(keep);
        const Index ix = index[3];
        for (auto& match : matches) {
            size_t at = lower(ix, match.second);
            if (at < ix.count && key(ix, at) == match.second)
                match.first -= .10f * std::log1p(float(word(entry(ix, at)).frequency));
        }
        std::sort(matches.begin(), matches.end());
        for (auto match : matches) {
            out.add(static_cast<int>(raw.size()), match.second, match.second);
            if (out.full()) break;
        }
    }

    void wubi(Output& out, Str raw) const {
        if (!wubiCount || raw.size() > 4 || raw.find_first_not_of("abcdefghijklmnopqrstuvwxyz") != Str::npos)
            return;
        auto code = [&](size_t pos) {
            const char* key = reinterpret_cast<const char*>(bytes + poolEnd + pos * 8);
            return Str(key, strnlen(key, 4));
        };
        size_t left = 0, right = wubiCount;
        while (left < right) {
            size_t mid = (left + right) / 2;
            if (code(mid) < raw) left = mid + 1;
            else right = mid;
        }
        // Exact short codes come first. Rank completions by word frequency,
        // keeping only the best few offsets even for a one-letter prefix.
        // One character can occupy up to four slots before deduplication.
        const size_t cap = 4 * out.limit;
        std::priority_queue<std::pair<Id, size_t>> best;
        const size_t stop = std::min(wubiCount, left + 32768);
        for (; left < stop; ++left) {
            Str key = code(left);
            if (key.substr(0, raw.size()) != raw) break;
            Id rank = u32(poolEnd + left * 8 + 4);
            if (key == raw) {
                out.add(static_cast<int>(raw.size()), word(rank).text, key);
                if (out.full()) return;
            } else if (best.size() < cap || rank < best.top().first) {
                best.emplace(rank, left);
                if (best.size() > cap) best.pop();
            }
        }
        std::vector<size_t> positions(best.size());
        while (!best.empty()) {
            positions[best.size() - 1] = best.top().second;
            best.pop();
        }
        for (size_t pos : positions) {
            out.add(static_cast<int>(raw.size()), word(u32(poolEnd + pos * 8 + 4)).text, code(pos));
            if (out.full()) break;
        }
    }

    void glide(Output& out, Str raw) const {
        Glide trace;
        if (!trace.parse(raw)) return;
        const Index ix = index[2];
        Str initial = raw.substr(0, 1);
        size_t start = lower(ix, initial);
        size_t end = lower(ix, std::string(initial) + '\xff');
        if (end - start > 16384) throw Invalid{};
        std::vector<std::pair<float, Id>> matches;
        for (size_t i = start; i < end; ++i) {
            float cost = trace.cost(key(ix, i));
            if (cost > 1.f + .85f * trace.visits.size()) continue;
            Id id = entry(ix, i);
            float score = .45f * std::log1p(float(word(id).frequency)) - cost;
            // A direct spelling is stronger evidence than deleting a letter
            // for a very common shorter word ("three" versus "the").
            if (cost == 0) score += 1.1f;
            matches.emplace_back(-score, id);
        }
        std::sort(matches.begin(), matches.end());
        for (auto match : matches) {
            Str text = word(match.second).text;
            out.add(static_cast<int>(raw.size()), text, text);
            if (out.full()) break;
        }
    }

    bool map(int fd, long long start, long long length, const struct stat& st) {
        if (!S_ISREG(st.st_mode) || start < 0 || length < static_cast<long long>(header) ||
            length > UINT32_MAX || start > st.st_size || length > st.st_size - start) return false;
        const long page = sysconf(_SC_PAGESIZE);
        if (page <= 0) return false;
        const size_t leading = static_cast<size_t>(start % page);
        size = static_cast<size_t>(length);
        if (leading > SIZE_MAX - size) return false;
        mapped = leading + size;
        mapping = mmap(nullptr, mapped, PROT_READ, MAP_PRIVATE, fd, static_cast<off_t>(start - leading));
        if (mapping == MAP_FAILED) return false;
        bytes = static_cast<const uint8_t*>(mapping) + leading;
        if (u32(4) != size) return false;
        poolEnd = size;
        if (!std::memcmp(bytes, "LSK2", 4)) {
            poolEnd = u32(size - 8);
            size_t inkStart = u32(size - 4);
            if (inkStart > size - 8 || poolEnd > inkStart || (inkStart - poolEnd) % 8) return false;
            if (inkStart < size - 8 && !loadInk(inkStart, size - 8)) return false;
            wubiCount = (inkStart - poolEnd) / 8;
        } else if (std::memcmp(bytes, "LSK1", 4)) return false;
        rows = u32(8);
        pool = u32(12);
        if (!rows || rows > mask || pool >= poolEnd || wubiCount > rows * 4) return false;
        size_t next = header + rows * 12;
        for (size_t i = 0; i < 4; ++i) {
            size_t pos = 16 + i * 16;
            Index ix{u32(pos), u32(pos + 4), u32(pos + 8)};
            if (ix.base != next || ix.count > rows * 16 || u32(pos + 12) != 32) return false;
            next += ix.count * 8;
            if (next != ix.blocks) return false;
            next += ((ix.count + 31) / 32) * 4;
            index[i] = ix;
        }
        return next == pool && !bytes[pool] && !bytes[poolEnd - 1];
    }

public:
    std::string result;
    ~Lexicon() { if (mapping != MAP_FAILED) munmap(mapping, mapped); }

    bool open(const char* path) {
        if (!path || !*path) return false;
        int fd = ::open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) return false;
        struct stat st{};
        bool ok = !fstat(fd, &st) && map(fd, 0, st.st_size, st);
        ::close(fd);
        return ok;
    }

    bool region(int fd, long long start, long long length) {
        struct stat st{};
        return fd >= 0 && !fstat(fd, &st) && map(fd, start, length, st);
    }

    void lookup(const char* input, int mode, int limit) {
        result.clear();
        if (!input || !*input || mode < 0 || mode > 6 || limit < 1 || limit > 96) return;
        size_t maxBytes = mode == 6 ? 1024 : mode == 3 ? 256 : 64;
        size_t n = strnlen(input, maxBytes + 1);
        if (n > maxBytes) return;
        Output out{limit, result, {}};
        Str raw(input, n);
        if (mode == 6) handwriting(out, raw);
        else if (mode == 5) glide(out, raw);
        else if (mode == 4) wubi(out, raw);
        else if (mode == 3) continuation(out, raw);
        else if (mode == 2) english(out, raw);
        else chinese(out, raw, mode == 1);
    }
};
}

extern "C" void* ls_keys_open(const char* path) try {
    auto lexicon = std::make_unique<Lexicon>();
    return lexicon->open(path) ? lexicon.release() : nullptr;
} catch (...) { return nullptr; }

extern "C" void* ls_keys_open_region(int fd, long long start, long long length) try {
    auto lexicon = std::make_unique<Lexicon>();
    return lexicon->region(fd, start, length) ? lexicon.release() : nullptr;
} catch (...) { return nullptr; }

extern "C" void ls_keys_close(void* handle) { delete static_cast<Lexicon*>(handle); }

extern "C" const char* ls_keys_lookup(void* handle, const char* input, int mode, int limit) try {
    if (!handle) return "";
    auto& lexicon = *static_cast<Lexicon*>(handle);
    lexicon.lookup(input, mode, limit);
    return lexicon.result.c_str();
} catch (...) { return ""; }
