#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// The file is mapped read-only. Use one handle per serial client.
void* ls_keys_open(const char* path);
// Map a bounded asset slice. The caller retains the file descriptor and may
// close it immediately after this call, regardless of success.
void* ls_keys_open_region(int fd, long long start, long long length);
void ls_keys_close(void* handle);

// 0: pinyin, 1: keypad, 2: English, 3: Chinese continuations.
// 4: Wubi 86, 1-4 lowercase letters. Reading is the matched code.
// 5: English glide, 3-64 lowercase QWERTY visits after collapsing repeats.
// 6: ordered handwriting, 1-40 nonempty strokes separated by '/', each a
// sequence of xy pairs (a-z, left to right and top to bottom), <=1024 bytes.
// Modes 4-6 consume all input. For 5 and 6 reading equals the candidate.
// Gestures return choices only. Never commit a trace on fallback or reset.
// Rows are "consumed ASCII bytes<TAB>text<TAB>reading", separated by LF.
// The handle owns the result until the next call or close. Empty on no match.
const char* ls_keys_lookup(void* handle, const char* input, int mode, int limit);

#ifdef __cplusplus
}
#endif
