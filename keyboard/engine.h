#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// The file is mapped read-only. Use one handle per serial client.
void* ls_keys_open(const char* path);
void ls_keys_close(void* handle);

// 0: pinyin, 1: keypad, 2: English, 3: Chinese continuations.
// Rows are "consumed ASCII bytes<TAB>text<TAB>reading", separated by LF.
// The handle owns the result until the next call or close. Empty on no match.
const char* ls_keys_lookup(void* handle, const char* input, int mode, int limit);

#ifdef __cplusplus
}
#endif
