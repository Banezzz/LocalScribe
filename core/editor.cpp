#include "detail.h"
#include <algorithm>
#include <cctype>
#include <sstream>
#include <set>
#include <stdexcept>

namespace ls {
// Compare acronyms without penalizing a change in letter case alone.
bool changedTerms(const std::string &a, const std::string &b) {
    std::set<std::string> terms;
    auto scan = [&](const std::string &s) {
        std::multiset<std::string> words;
        for (size_t i = 0; i < s.size();) {
            std::string word;
            size_t capitals = 0;
            while (i < s.size()) {
                char c = s[i];
                if (c >= 'A' && c <= 'Z') { ++capitals; word += char(c+'a'-'A'); }
                else if (c >= 'a' && c <= 'z') word += c;
                else break;
                ++i;
            }
            // Qwen can spell an acronym as separate letters on some CPUs.
            if (word.size() == 1 && capitals == 1) {
                while (i < s.size() && s[i] == ' ' && word.size() < 24) {
                    size_t j = s.find_first_not_of(' ', i);
                    if (j == std::string::npos || s[j] < 'A' || s[j] > 'Z') break;
                    if (j+1 < s.size() && ((s[j+1] >= 'a' && s[j+1] <= 'z') ||
                                          (s[j+1] >= 'A' && s[j+1] <= 'Z'))) break;
                    word += char(s[j]+'a'-'A');
                    ++capitals;
                    i = j+1;
                }
            }
            if (!word.empty()) words.insert(word);
            if (capitals >= 2 && word.size() <= 24) terms.insert(word);
            if (i < s.size()) ++i;
        }
        return words;
    };
    auto left = scan(a);
    auto right = scan(b);
    for (const auto &term : terms) if (left.count(term) != right.count(term)) return true;
    return false;
}

static std::string trim(const std::string &s) {
    auto begin = s.find_first_not_of(" \t\n\r");
    return begin == std::string::npos ? "" : s.substr(begin, s.find_last_not_of(" \t\n\r") - begin + 1);
}

static bool letter(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
}

static std::string folded(std::string text) {
    for (char &c : text) if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
    text.erase(std::remove(text.begin(), text.end(), ' '), text.end());
    return text;
}

Dictionary::Dictionary(const std::string &lines) {
    if (lines.size() > 32768) throw std::invalid_argument("dictionary size");
    std::istringstream input(lines);
    std::string line;
    std::set<std::string> indexed;
    while (std::getline(input, line)) {
        // Expansion text stays out of the ASR prompt and all ordinary substitutions.
        if (trim(line).compare(0, 2, "::") == 0) continue;
        auto divider = line.find("=>");
        auto key = trim(line.substr(0, divider));
        auto target = divider == std::string::npos ? key : trim(line.substr(divider + 2));
        if (key.empty() || target.empty()) continue;
        if (key.size() > 256 || target.size() > 256) throw std::invalid_argument("entry size");
        if (prompt.size() + target.size() + 2 <= 384) {
            if (!prompt.empty()) prompt += ", ";
            prompt += target;
        }
        if (target != key) rules.emplace_back(key, target);
        // Whisper has a small initial prompt. A local verifier can instead
        // match the full vocabulary against each bounded speech segment.
        const auto canonical = folded(target);
        if (canonical.size() >= 3 && target.size() <= 40
            && target.find_first_of("@:/<>,\t\r\n") == target.npos && indexed.insert(canonical).second)
            hints.emplace_back(canonical, target);
        // Preserve deliberate capitalization only for explicitly listed
        // Latin names. A replacement rule must match its own source exactly.
        if (divider == std::string::npos && target.size() >= 3 && target.size() <= 24
            && std::all_of(target.begin(), target.end(), letter) && canonical != target) {
            auto inserted = spellings.emplace(canonical, target);
            if (!inserted.second && inserted.first->second != target) inserted.first->second.clear();
        }
    }
    std::stable_sort(rules.begin(), rules.end(), [](const auto &a, const auto &b) {
        return a.first.size() > b.first.size();
    });
}

// Accept one local spelling change. A one-letter sound may also be
// recognized in place of a digraph, but both flanks must then agree.
static bool closeToken(const std::string &a, const std::string &b) {
    const size_t shorter = std::min(a.size(), b.size());
    if (shorter < 5 || std::max(a.size(), b.size()) > shorter + 1) return false;
    size_t left = 0, right = 0;
    while (left < shorter && a[left] == b[left]) ++left;
    while (left + right < shorter && a[a.size()-1-right] == b[b.size()-1-right]) ++right;
    const size_t width = shorter - left - right;
    return width == 0 || (width == 1 && (a.size() == b.size() || (left >= 2 && right >= 2)));
}

// Supplying the entire glossary can cause an ASR decoder to recite unrelated
// terms. Narrow it to a few words that actually occurred in this segment.
std::string Dictionary::segmentHints(const std::string &initial) const {
    const auto spoken = folded(initial);
    std::string result;
    int count = 0;
    for (const auto &item : hints) {
        if (spoken.find(item.first) == spoken.npos) continue;
        if (!result.empty()) result += ',';
        result += item.second;
        if (++count == 3) return result;
    }
    // At most one unambiguous near match may guide the second recognizer.
    // The first pass is never rewritten using edit distance.
    size_t budget = 32768;
    for (size_t i = 0; i < initial.size() && budget; ) {
        if (!letter(initial[i])) { ++i; continue; }
        size_t start = i;
        while (i < initial.size() && letter(initial[i])) ++i;
        if (i - start < 5 || i - start > 24) continue;
        const auto token = folded(initial.substr(start, i - start));
        if (spellings.count(token)) continue;
        const std::string *match = nullptr;
        for (const auto &item : spellings) {
            if (!--budget) return result;
            if (item.second.empty() || !closeToken(token, item.first)
                || spoken.find(item.first) != spoken.npos) continue;
            if (match) { match = nullptr; break; }
            match = &item.second;
        }
        if (match) {
            if (!result.empty()) result += ',';
            result += *match;
            break;
        }
    }
    return result;
}

static bool word(unsigned char c) {
    return c < 128 && (std::isalnum(c) || c == '_');
}
static bool boundary(const std::string &s, size_t i) {
    return !i || i == s.size() || !word(s[i-1]) || !word(s[i]);
}

// Only standalone names in prose qualify. Leave URLs, paths, addresses,
// identifiers and version strings untouched. Never look into the host editor.
static size_t restoreSpelling(const std::string &s, size_t i, const Dictionary &dict, std::string &out) {
    if (dict.spellings.empty() || !letter(s[i])) return 0;
    auto delimiter = [](unsigned char c) {
        return c >= 128 || std::isspace(c) || c == ',' || c == ';' || c == '!' || c == '(' || c == ')';
    };
    if (i && !delimiter(s[i - 1])) return 0;
    size_t end = i;
    while (end < s.size() && letter(s[end])) ++end;
    if (end - i == 1) {
        // Spoken initials such as A P I or B T C.
        while (end + 1 < s.size() && s[end] == ' ' && letter(s[end+1]) &&
               (end+2 == s.size() || !letter(s[end+2])) && end - i < 47) end += 2;
    }
    if (end - i < 3 || end - i > 47) return 0;
    if (end < s.size() && !delimiter(s[end]) &&
        !(s[end] == '.' && (end+1 == s.size() || std::isspace(static_cast<unsigned char>(s[end+1]))))) return 0;
    auto it = dict.spellings.find(folded(s.substr(i,end-i)));
    if (it == dict.spellings.end() || it->second.empty()) return 0;
    if (end - i != it->first.size() &&
        !std::all_of(it->second.begin(), it->second.end(), [](char c) { return c >= 'A' && c <= 'Z'; }))
        return 0;
    out += it->second;
    return end - i;
}

// A single left-to-right pass avoids recursively expanding the user's replacements.
static std::string replace(const std::string &s, const Dictionary &dict) {
    std::string out;
    for (size_t i = 0; i < s.size();) {
        auto match = std::find_if(dict.rules.begin(), dict.rules.end(), [&](const auto &rule) {
            const auto &key = rule.first;
            return boundary(s,i) && s.compare(i,key.size(),key) == 0 && boundary(s,i+key.size());
        });
        if (match != dict.rules.end()) {
            out += match->second;
            i += match->first.size();
        } else if (size_t consumed = restoreSpelling(s, i, dict, out)) {
            i += consumed;
        } else out += s[i++];
        if (out.size() > 65536) throw std::invalid_argument("output size");
    }
    return out;
}

static std::string clean(std::string text) {
    for (const std::string filler : {"嗯，", "呃，", "嗯、", "呃、", "嗯,", "呃,"}) {
        for (auto pos = text.find(filler); pos != std::string::npos; pos = text.find(filler, pos)) {
            text.erase(pos, filler.size());
        }
    }
    std::istringstream stream(text);
    std::string token, previous, out;
    while (stream >> token) {
        std::string lower = token;
        for (char &c : lower) if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
        if (lower == "um" || lower == "uh" || lower == "um," || lower == "uh,") continue;
        if (lower == previous && (lower == "the" || lower == "i" || lower == "we" || lower == "a")) continue;
        if (!out.empty()) out += ' ';
        out += token;
        previous = lower;
    }
    return out;
}

static std::string list(const std::string &text) {
    std::string out, line;
    auto push = [&] {
        auto item = trim(line);
        line.clear();
        if (item.empty()) return;
        if (!out.empty()) out += '\n';
        out += "• " + item;
    };
    for (size_t i = 0; i < text.size();) {
        if (text.compare(i,3,"。") == 0 || text.compare(i,3,"；") == 0) {
            i += 3;
            push();
        } else if (text[i] == ';' || text[i] == '\n' ||
                   (text[i] == '.' && (i + 1 == text.size() || text[i+1] == ' '))) {
            ++i;
            push();
        } else line += text[i++];
    }
    push();
    return out;
}

std::string edit(const std::string &raw, int mode, const Dictionary &words) {
    auto text = trim(raw);
    if (mode == LS_VERBATIM) return text;
    if (mode == LS_CLEAN || mode == LS_LIST) text = clean(text);
    text = replace(text, words);
    return mode == LS_LIST ? list(text) : text;
}
}
