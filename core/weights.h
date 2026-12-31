#pragma once
#include <cstdint>
#include <filesystem>
#include <memory>
#include <utility>
#ifndef _WIN32
#include <sys/stat.h>
#endif

namespace ls {
// Access only while holding engineLock(). Model objects own immutable weights;
// each request constructs its decoder, sampler and prompt separately.
struct FileIdentity {
    std::filesystem::path path;
    std::filesystem::file_time_type modified;
    std::uintmax_t bytes = 0;
    std::uintmax_t device = 0, inode = 0;

    bool read(const char *file) {
        path = std::filesystem::u8path(file);
        std::error_code error;
        modified = std::filesystem::last_write_time(path, error);
        if (error) return false;
        bytes = std::filesystem::file_size(path, error);
        if (error || !bytes) return false;
#ifndef _WIN32
        struct stat info{};
        if (::stat(file, &info) != 0) return false;
        device = info.st_dev;
        inode = info.st_ino;
#endif
        return true;
    }

    bool operator==(const FileIdentity &other) const {
        return path == other.path && modified == other.modified && bytes == other.bytes &&
               device == other.device && inode == other.inode;
    }
};

template <typename Model, void (*Release)(Model *)>
class Weights {
    std::unique_ptr<Model, decltype(Release)> data{nullptr, Release};
    FileIdentity source;

public:
    void clear() {
        data.reset();
        source = {};
    }

    template <typename Load>
    Model *acquire(const char *file, Load load) {
        FileIdentity next;
        if (!next.read(file)) {
            clear();
            return nullptr;
        }
        if (data && next == source) return data.get();
        clear();
        data.reset(load(file));
        if (data) source = std::move(next);
        return data.get();
    }
    Model *get() const { return data.get(); }
};

bool keepWarm();
void dropWriter();
void dropClassic();
}
