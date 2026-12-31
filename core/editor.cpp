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

Dictionary::Dictionary(const std::string &lines) {
    if (lines.size() > 32768) throw std::invalid_argument("dictionary size");
    std::istringstream input(lines);
    std::string line;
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
    }
    std::stable_sort(rules.begin(), rules.end(), [](const auto &a, const auto &b) {
        return a.first.size() > b.first.size();
    });
}

// Supplying the entire glossary can cause an ASR decoder to recite unrelated
// terms. Narrow it to a few words that actually occurred in this segment.
std::string Dictionary::segmentHints(const std::string &initial) const {
    auto fold = [](std::string value) {
        for (auto &c : value) if (c >= 'A' && c <= 'Z') c += 'a'-'A';
        value.erase(std::remove(value.begin(), value.end(), ' '), value.end());
        return value;
    };
    const auto spoken = fold(initial);
    std::istringstream input(prompt);
    std::string term, hints;
    std::vector<std::string> seen;
    while (seen.size() < 3 && std::getline(input,term,',')) {
        auto word = trim(term);
        auto key = fold(word);
        if (key.size() < 3 || word.size() > 40 || word.find_first_of("@:/<>\t\r\n") != word.npos ||
            std::find(seen.begin(),seen.end(),key) != seen.end()) continue;
        if (spoken.find(key) == spoken.npos) continue;
        if (!hints.empty()) hints += ',';
        hints += word;
        seen.push_back(key);
    }
    return hints;
}

static bool word(unsigned char c) {
    return c < 128 && (std::isalnum(c) || c == '_');
}
static bool boundary(const std::string &s, size_t i) {
    return !i || i == s.size() || !word(s[i-1]) || !word(s[i]);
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
