#pragma once
#include "localscribe.h"
#include <mutex>
#include <map>
#include <string>
#include <vector>
#include <utility>

namespace ls {
bool changedTerms(const std::string &a, const std::string &b);
struct Dictionary {
    std::string prompt;
    std::vector<std::pair<std::string,std::string>> rules, hints;
    std::map<std::string, std::string> spellings;
    explicit Dictionary(const std::string &lines);
    std::string segmentHints(const std::string &initial) const;
};
std::string simplified(const std::string &text);
std::string edit(const std::string &raw, int mode, const Dictionary &words);
int output(const std::string &value, char **result);
std::mutex &engineLock();
void dropSpeech();
int engineKind(const char *path);
void dropOnnx();
int prepareOnnx(const char *path, int engine, const std::string &language);
int recognizeOnnx(const float *pcm, int n, int mode, const Dictionary &words, char **result);
bool accelerated();
void releaseBeforeBackendShutdown();
}
