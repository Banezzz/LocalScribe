#pragma once
#include "localscribe.h"
#include <mutex>
#include <string>
#include <vector>
#include <utility>

namespace ls {
struct Dictionary {
    std::string prompt;
    std::vector<std::pair<std::string,std::string>> rules;
    explicit Dictionary(const std::string &lines);
};
std::string simplified(const std::string &text);
std::string edit(const std::string &raw, int mode, const Dictionary &words);
int output(const std::string &value, char **result);
std::mutex &engineLock();
void dropSpeech();
}
