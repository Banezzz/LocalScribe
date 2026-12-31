#include "localscribe.h"
#include <iostream>
#include <string>

#define CHECK(test) do { if (!(test)) { std::cerr << "Profile failure at " << __LINE__ << '\n'; return 1; } } while (0)
int main() {
    const std::string phrase(40,'x');
    const char *words = "Git Hub=>GitHub\n::meeting=>第一行\\n第二行";
    const char *tone = "保留术语，用简短的句子。";
    char *blob = nullptr, *again = nullptr, *entries = nullptr, *style = nullptr;
    CHECK(ls_seal(phrase.c_str(), words, tone, &blob) == 0 && blob);
    CHECK(std::string(blob).find(words) == std::string::npos);
    CHECK(ls_seal(phrase.c_str(), words, tone, &again) == 0 && again && std::string(blob) != again);
    ls_free(again);
    CHECK(ls_unseal(phrase.c_str(), blob, &entries, &style) == 0);
    CHECK(entries && style && std::string(entries)==words && std::string(style)==tone);
    ls_free(entries);
    ls_free(style);
    CHECK(ls_unseal(std::string(40,'y').c_str(), blob, &entries, &style) != 0 && !entries && !style);
    blob[90] = blob[90] == '0' ? '1' : '0';
    CHECK(ls_unseal(phrase.c_str(), blob, &entries, &style) != 0 && !entries && !style);
    ls_free(blob);
    CHECK(ls_seal(phrase.c_str(), "", "", &blob) == 0);
    CHECK(ls_unseal(phrase.c_str(), blob, &entries, &style) == 0);
    CHECK(entries && style && *entries==0 && *style==0);
    ls_free(blob);
    ls_free(entries);
    ls_free(style);
    CHECK(ls_seal("bad", words, tone, &blob) == LS_INVALID && !blob);
}
