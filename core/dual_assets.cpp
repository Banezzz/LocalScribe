#include "dual.h"
#include "monocypher.h"
#include <algorithm>
#include <array>
#include <cstring>
#include <fstream>
#include <random>
#include <stdexcept>

namespace fs = std::filesystem;
namespace {
struct Profile {
    int kind;
    uint64_t size;
    const char *digest;
    std::vector<std::string> files;
};
const Profile catalog[] = {
#include "dual_data.inc"
};

const Profile *inspect(std::ifstream &input, const fs::path &file, uint8_t *header) {
    if (!input.read(reinterpret_cast<char *>(header), 5) || std::memcmp(header, "LSA2", 4)) return nullptr;
    for (const auto &profile : catalog) {
        if (header[4] == profile.kind && fs::file_size(file) == profile.size) return &profile;
    }
    return nullptr;
}

int validate(const char *file, bool full, const fs::path *target, int expected) {
    if (!file || !*file) return -1;
    auto path = fs::u8path(file);
    std::ifstream input(path, std::ios::binary);
    uint8_t header[5]{};
    auto profile = inspect(input, path, header);
    if (!profile) {
        if (target || !std::memcmp(header, "LSA2", 4)) return -1;
        return ls::engineKind(file);
    }
    if (!full) return profile->kind;
    if (expected && profile->kind != expected) return -1;
    uint64_t remaining = profile->size - 5;
    crypto_blake2b_ctx digest;
    crypto_blake2b_init(&digest, 32);
    crypto_blake2b_update(&digest, header, 5);
    std::vector<uint8_t> buffer(1024 * 1024);
    for (const auto &member : profile->files) {
        std::array<uint8_t, 8> bytes{};
        if (remaining < bytes.size() || !input.read(reinterpret_cast<char *>(bytes.data()), bytes.size())) return -1;
        crypto_blake2b_update(&digest, bytes.data(), bytes.size());
        remaining -= bytes.size();
        uint64_t size = 0;
        for (auto it = bytes.rbegin(); it != bytes.rend(); ++it) size = (size << 8) | *it;
        if (!size || size > remaining) return -1;
        remaining -= size;
        std::ofstream out;
        if (target) {
            out.open(*target/member, std::ios::binary);
            if (!out) return -1;
        }
        while (size) {
            size_t n = static_cast<size_t>(std::min<uint64_t>(size, buffer.size()));
            if (!input.read(reinterpret_cast<char *>(buffer.data()), n)) return -1;
            crypto_blake2b_update(&digest, buffer.data(), n);
            if (target && !out.write(reinterpret_cast<const char *>(buffer.data()), n)) return -1;
            size -= n;
        }
        if (target) {
            out.close();
            if (!out) return -1;
        }
    }
    if (remaining || input.peek() != EOF) return -1;
    uint8_t raw[32];
    crypto_blake2b_final(&digest, raw);
    std::string hex;
    constexpr char alphabet[] = "0123456789abcdef";
    for (auto n : raw) {
        hex += alphabet[n >> 4];
        hex += alphabet[n & 15];
    }
    return hex == profile->digest ? profile->kind : -1;
}
}

extern "C" int ls_package_kind(const char *file, int verify) try {
    return validate(file, verify != 0, nullptr, 0);
} catch (...) { return -1; }

namespace ls {
DualAssets::DualAssets(const fs::path &parent) {
    std::random_device rnd;
    root = parent/("ls-weights-" + std::to_string(rnd()) + "-" + std::to_string(rnd()));
    if (!fs::create_directory(root)) throw std::runtime_error("model staging");
}
DualAssets::~DualAssets() {
    std::error_code error;
    for (const auto &p : catalog)
        for (const auto &member : p.files) fs::remove(root/member, error);
    fs::remove(root/"tokenizer",error);
    fs::remove(root,error);
}
bool DualAssets::unpack(const char *file, int expected) {
    if (expected == LS_Q06 || expected == LS_Q17) fs::create_directory(root/"tokenizer");
    return validate(file, true, &root, expected) == expected;
}
}
