#include "detail.h"
#include <sstream>
#include <string_view>

namespace {
std::string trim(std::string_view text) {
    constexpr auto space = " \t\r\n";
    auto start = text.find_first_not_of(space);
    if (start == text.npos) return {};
    return std::string(text.substr(start, text.find_last_not_of(space) - start + 1));
}

// Whisper may supply terminal punctuation and Traditional characters. Do not
// fold internal punctuation or use substring/fuzzy matching for private macros.
std::string key(std::string_view raw) {
    auto text = trim(raw);
    if (text.compare(0, 4, "• ") == 0) text = trim(text.substr(4));
    while (!text.empty()) {
        auto size = text.size();
        for (std::string_view mark : {".", ",", "!", "?", "。", "，", "！", "？"}) {
            if (size >= mark.size() && text.compare(size - mark.size(), mark.size(), mark) == 0) {
                text.resize(size - mark.size());
                break;
            }
        }
        if (size == text.size()) break;
    }
    text = trim(text);
    for (char &c : text) if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
    return ls::simplified(text);
}

std::string expand(std::string_view raw) {
    std::string value;
    for (size_t i = 0; i < raw.size(); ++i) {
        if (raw[i] == '\\' && i + 1 < raw.size()) {
            if (raw[i+1] == 'n') { value += '\n'; ++i; continue; }
            if (raw[i+1] == '\\') { value += '\\'; ++i; continue; }
        }
        value += raw[i];
    }
    return value;
}
}

extern "C" int ls_snippet(const char *dictionary, const char *transcript, char **result) try {
    if (!result) return LS_INVALID;
    *result = nullptr;
    if (!transcript) return LS_INVALID;
    std::string_view lines = dictionary ? dictionary : "";
    if (lines.size() > 32768) return LS_INVALID;
    if (lines.find("::") == lines.npos) return LS_OK;
    const auto spoken = key(transcript);
    if (spoken.empty()) return LS_OK;
    std::string match;
    while (!lines.empty()) {
        auto next = lines.find('\n');
        auto line = trim(lines.substr(0, next));
        lines.remove_prefix(next == lines.npos ? lines.size() : next + 1);
        if (line.compare(0, 2, "::") != 0) continue;
        auto separator = line.find("=>", 2);
        if (separator == line.npos) return LS_INVALID;
        auto trigger = key(std::string_view(line).substr(2, separator-2));
        if (trigger.empty() || trigger.size() > 256) return LS_INVALID;
        if (spoken != trigger) continue;
        auto replacement = expand(trim(std::string_view(line).substr(separator + 2)));
        if (trim(replacement).empty() || (!match.empty() && match != replacement)) return LS_INVALID;
        match = std::move(replacement);
    }
    return match.empty() ? LS_OK : ls::output(match, result);
} catch (...) { return LS_INFERENCE; }
