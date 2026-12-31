#include "detail.h"
#include <algorithm>
#include <string_view>

namespace {
bool continuation(unsigned char c) { return (c & 0xc0) == 0x80; }
bool latin(unsigned char c) { return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'); }

size_t previous(const std::string &text, size_t index) {
    if (!index) return 0;
    --index;
    while (index && continuation(text[index])) --index;
    return index;
}

bool han(std::string_view s) {
    if (s.size() < 3 || (s[0] & 0xf0) != 0xe0) return false;
    int cp = ((s[0]&15)<<12) | ((s[1]&63)<<6) | (s[2]&63);
    return cp >= 0x4e00 && cp <= 0x9fff;
}

// A conservative single lexical edit. Reject URLs, identifiers containing digits,
// multiline changes and entire paragraphs instead of saving the original draft.
bool term(std::string_view text) {
    if (text.empty() || text.size() > 40 || text.front() == ' ' || text.back() == ' ') return false;
    int spaces = 0, letters = 0;
    while (!text.empty()) {
        if (latin(text.front())) { text.remove_prefix(1); ++letters; }
        else if (han(text)) { text.remove_prefix(3); ++letters; }
        else if (text.front() == ' ' && ++spaces <= 1) text.remove_prefix(1);
        else return false;
    }
    return letters >= 2 && letters <= 22;
}
}

extern "C" int ls_correction(const char *before, const char *after, char **result) try {
    if (!result) return LS_INVALID;
    *result = nullptr;
    if (!before || !after) return LS_INVALID;
    std::string a(before), b(after);
    if (a == b || a.empty() || b.empty() || a.size() > 16384 || b.size() > 16384) return LS_OK;
    size_t left = 0, right = 0;
    while (left < std::min(a.size(), b.size()) && a[left] == b[left]) ++left;
    while (left && (continuation(a[left]) || continuation(b[left]))) --left;
    while (right < std::min(a.size(), b.size())-left &&
           a[a.size()-right-1] == b[b.size()-right-1]) ++right;
    while (right && (continuation(a[a.size()-right]) || continuation(b[b.size()-right]))) --right;
    // Do not infer a rule from replacing the entire message.
    if (!left && !right) return LS_OK;
    while (left && latin(a[left-1])) --left;
    while (right && latin(a[a.size()-right])) --right;
    if (a.size()-left-right <= 3 && left && han(std::string_view(a).substr(left))) {
        for (int count = 0; count < 2 && left; ++count) {
            size_t start = previous(a,left);
            if (!han(std::string_view(a).substr(start))) break;
            left = start;
        }
    }
    std::string src = a.substr(left,a.size()-left-right);
    std::string dst = b.substr(left,b.size()-left-right);
    if (!term(src) || !term(dst) || ls_review(before, after)) return LS_OK;
    if (a.find(src) != left || a.find(src, left+src.size()) != a.npos) return LS_OK;
    if ((left && std::string_view("@/._").find(a[left-1]) != std::string_view::npos) ||
        (right && std::string_view("@/_").find(a[a.size()-right]) != std::string_view::npos)) return LS_OK;
    return ls::output(src + "=>" + dst, result);
} catch (...) { return LS_INFERENCE; }

extern "C" int ls_style(const char *instruction, const char *style, char **result) try {
    if (!result) return LS_INVALID;
    *result = nullptr;
    if (!instruction || !*instruction || !style) return LS_INVALID;
    std::string base(instruction), preference(style);
    if (preference.size() > 512) return LS_INVALID;
    if (!preference.empty()) {
        base += "\nWriting style (keep facts unchanged): ";
        base += preference;
    }
    if (base.size() > 2048) return LS_INVALID;
    return ls::output(base,result);
} catch (...) { return LS_INFERENCE; }
