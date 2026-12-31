#pragma once
#include "detail.h"
#include <filesystem>
#include <memory>

namespace ls {
// No path from the archive is trusted. The schema fixes every output name.
struct DualAssets {
    std::filesystem::path root;
    explicit DualAssets(const std::filesystem::path &parent);
    ~DualAssets();
    DualAssets(const DualAssets &) = delete;
    DualAssets &operator=(const DualAssets &) = delete;
    bool unpack(const char *file, int expected);
    std::string path(const char *name) const { return (root/name).u8string(); }
};

struct Dual {
    virtual ~Dual() = default;
    virtual int feed(const float *pcm, int count, bool final, char **result) = 0;
    virtual int review(char **original) const = 0;
};

int startDual(const char *preview, const char *verifier, const char *language, int mode,
              const char *dictionary, std::unique_ptr<Dual> &session);
std::filesystem::path speechCache();
void dropDual();
}
