#include "detail.h"
#include "monocypher.h"
#include <algorithm>
#include <array>
#include <cstring>
#include <cstdlib>
#include <cstdio>
#include <memory>
#include <string_view>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <bcrypt.h>
#endif

namespace {
using Bytes = std::vector<uint8_t>;
constexpr size_t saltSize = 16, nonceSize = 24, tagSize = 16;
constexpr size_t overhead = saltSize + nonceSize + tagSize;
constexpr size_t maxWords = 32768, maxStyle = 512;
constexpr char prefix[] = "LS1.";
constexpr uint8_t context[] = "LocalScribe/1/dictionary-and-style";

bool randomBytes(uint8_t *out, size_t count) {
#ifdef _WIN32
    return BCryptGenRandom(nullptr, out, static_cast<ULONG>(count),
                           BCRYPT_USE_SYSTEM_PREFERRED_RNG) == 0;
#elif defined(__APPLE__)
    arc4random_buf(out, count);
    return true;
#else
    std::unique_ptr<FILE, decltype(&fclose)> f(std::fopen("/dev/urandom", "rb"), fclose);
    return f && std::fread(out, 1, count, f.get()) == count;
#endif
}

struct Secret {
    std::array<uint8_t,32> key{};
    Bytes clear;
    ~Secret() {
        crypto_wipe(key.data(), key.size());
        if (!clear.empty()) crypto_wipe(clear.data(), clear.size());
    }

    bool derive(std::string_view phrase, const uint8_t *salt) {
        if (phrase.size() > 1024 || std::count_if(phrase.begin(), phrase.end(), [](unsigned char ch) {
            return (ch & 0xc0) != 0x80;
        }) < 12) return false;
        constexpr crypto_argon2_config params{CRYPTO_ARGON2_ID, 65536, 3, 4};
        crypto_argon2_inputs input{reinterpret_cast<const uint8_t *>(phrase.data()), salt,
                                   static_cast<uint32_t>(phrase.size()), saltSize};
        std::vector<uint64_t> workspace(params.nb_blocks * 128);
        crypto_argon2(key.data(), static_cast<uint32_t>(key.size()), workspace.data(),
                      params, input, crypto_argon2_no_extras);
        crypto_wipe(workspace.data(), workspace.size()*sizeof(uint64_t));
        return true;
    }
};

int hex(char c) {
    if (c >= '0' && c <= '9') return c-'0';
    if (c >= 'a' && c <= 'f') return c-'a'+10;
    return -1;
}

char *copyString(const uint8_t *p, size_t n) {
    char *text = static_cast<char *>(std::malloc(n+1));
    if (text) {
        if (n) std::memcpy(text, p, n);
        text[n] = 0;
    }
    return text;
}
}

extern "C" int ls_seal(const char *phrase, const char *dictionary, const char *style, char **sealed) try {
    if (!sealed) return LS_INVALID;
    *sealed = nullptr;
    if (!phrase || !dictionary || !style) return LS_INVALID;
    size_t n = std::strlen(dictionary), m = std::strlen(style);
    if (n > maxWords || m > maxStyle) return LS_INVALID;
    Secret s;
    Bytes blob(overhead+n+1+m);
    if (!randomBytes(blob.data(), saltSize+nonceSize)) return LS_INFERENCE;
    if (!s.derive(phrase, blob.data())) return LS_INVALID;
    s.clear.reserve(n+1+m);
    s.clear.insert(s.clear.end(), dictionary, dictionary+n+1);
    s.clear.insert(s.clear.end(), style, style+m);
    crypto_aead_lock(blob.data()+overhead, blob.data()+saltSize+nonceSize,
                     s.key.data(), blob.data()+saltSize, context, sizeof(context)-1,
                     s.clear.data(), s.clear.size());
    std::string encoded(prefix);
    encoded.reserve(4+blob.size()*2);
    for (auto v : blob) {
        constexpr char digits[] = "0123456789abcdef";
        encoded += digits[v >> 4];
        encoded += digits[v & 15];
    }
    return ls::output(encoded, sealed);
} catch (...) { return LS_INFERENCE; }

extern "C" int ls_unseal(const char *phrase, const char *sealed, char **dictionary, char **style) try {
    if (!dictionary || !style || style == dictionary) return LS_INVALID;
    *dictionary = nullptr;
    *style = nullptr;
    if (!phrase || !sealed) return LS_INVALID;
    std::string_view text(sealed);
    if (text.substr(0,4) != prefix) return LS_INVALID;
    text.remove_prefix(4);
    if (text.size()%2 || text.size()/2 <= overhead ||
        text.size()/2 > overhead+maxWords+1+maxStyle) return LS_INVALID;
    Bytes blob(text.size()/2);
    for (size_t i = 0; i < blob.size(); ++i) {
        int a = hex(text[i*2]), b = hex(text[i*2+1]);
        if (a < 0 || b < 0) return LS_INVALID;
        blob[i] = static_cast<uint8_t>(a*16+b);
    }
    Secret s;
    if (!s.derive(phrase,blob.data())) return LS_INVALID;
    s.clear.resize(blob.size()-overhead);
    if (crypto_aead_unlock(s.clear.data(), blob.data()+saltSize+nonceSize, s.key.data(),
                           blob.data()+saltSize, context, sizeof(context)-1,
                           blob.data()+overhead, s.clear.size()) != 0) return LS_INVALID;
    auto separator = std::find(s.clear.begin(), s.clear.end(), 0);
    if (separator == s.clear.end() || std::find(separator+1,s.clear.end(),0) != s.clear.end())
        return LS_INVALID;
    size_t words = separator-s.clear.begin(), prefs = s.clear.size()-words-1;
    if (words > maxWords || prefs > maxStyle) return LS_INVALID;
    char *d = copyString(s.clear.data(),words);
    char *p = copyString(s.clear.data()+words+1,prefs);
    if (!d || !p) { ls_free(d); ls_free(p); return LS_INFERENCE; }
    *dictionary = d;
    *style = p;
    return LS_OK;
} catch (...) { return LS_INFERENCE; }
