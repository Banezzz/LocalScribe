#include "detail.h"
#include <algorithm>
#include <string_view>
#include <unordered_map>

namespace {
struct Conversion {
    std::unordered_map<std::string_view, std::string_view> entries;
    size_t maxBytes = 0;
    Conversion() {
        static constexpr std::pair<const char *, const char *> table[] = {
#include "chinese.inc"
        };
        for (auto entry : table) {
            std::string_view key = entry.first;
            entries.emplace(key, entry.second);
            maxBytes = std::max(maxBytes, key.size());
        }
    }

    std::string apply(std::string_view remaining) const {
        std::string out;
        while (!remaining.empty()) {
            size_t n = std::min(maxBytes, remaining.size());
            for (; n >= 3; --n) {
                auto it = entries.find(remaining.substr(0, n));
                if (it != entries.end()) {
                    out += it->second;
                    remaining.remove_prefix(n);
                    break;
                }
            }
            if (n < 3) {
                out += remaining.front();
                remaining.remove_prefix(1);
            }
        }
        return out;
    }
};
}

std::string ls::simplified(const std::string &text) {
    static const Conversion mapping;
    return mapping.apply(text);
}

extern "C" int ls_simplify(const char *text, char **result) try {
    if (!result) return LS_INVALID;
    *result = nullptr;
    if (!text || !*text) return LS_INVALID;
    return ls::output(ls::simplified(text), result);
} catch (...) { return LS_INFERENCE; }
