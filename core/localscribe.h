#pragma once
#ifdef _WIN32
# ifdef LS_BUILDING
#  define LS_API __declspec(dllexport)
# else
#  define LS_API __declspec(dllimport)
# endif
#else
# define LS_API __attribute__((visibility("default")))
#endif

#ifdef __cplusplus
extern "C" {
#endif

enum LSStatus {
    LS_OK, LS_INVALID, LS_MODEL, LS_SILENT, LS_LANGUAGE, LS_INFERENCE, LS_DISABLED
};
enum LSMode { LS_VERBATIM, LS_CLEAN, LS_LIST, LS_ENGLISH };

// All strings are UTF-8. Successful calls return an owned string to release with ls_free.
// Audio is mono at 16000 Hz, normalized to [-1, 1], up to 120 seconds.
LS_API int ls_transcribe(const char *model, const float *samples, int count,
                         const char *language, int mode, const char *dictionary, char **result);
LS_API int ls_rewrite(const char *gguf, const char *text, const char *instruction, char **result);
// Presets 1..7: natural, concise, email, actions, English, Simplified Chinese, custom.
// Pass the source for language hints (1..6), or the user's instruction (7).
LS_API int ls_instruction(int preset, const char *context, char **result);
LS_API int ls_simplify(const char *text, char **result);
// Only a whole-utterance match for a ::trigger=>expansion entry returns text.
// A miss is LS_OK with *result == NULL. A nonzero status must not trigger a network fallback.
LS_API int ls_snippet(const char *dictionary, const char *transcript, char **result);

// Bitwise reasons to withhold automatic delivery. No transcript is retained.
enum LSChange { LS_NUMBER = 1, LS_NEGATION = 2, LS_LINK = 4, LS_EMPTY = 8 };
LS_API int ls_review(const char *source, const char *candidate);

// A stream belongs to one recording and one serial worker. Pass new samples only,
// at most 30 s at once, and finish once (a zero-length final feed is allowed).
// Each non-null result replaces the entire preview. Only final text is for delivery.
LS_API int ls_stream_open(const char *model, const char *language, int mode,
                          const char *dictionary, void **state);
// LSX packages contain only one engine each. Checking a digest streams the
// complete file and must run off the UI thread. A negative kind means invalid.
enum LSPackage { LS_X160 = 3, LS_X480 = 4, LS_Q06 = 5, LS_Q17 = 6 };
LS_API int ls_package_kind(const char *file, int verify);

// Pass an X-ASR model and either an empty string (fast) or a Qwen3-ASR path.
// Feed every 80-160 ms. Use the same feed/close calls as a standard stream.
LS_API int ls_stream_open_dual(const char *preview, const char *verifier, const char *language,
                              int mode, const char *dictionary, void **state);
// Call after a successful final feed and before close. On risk, skip the LLM
// and automatic insertion; let the user choose the initial or revised text.
// Returns LSChange flags, plus 16 on verifier error or 32 for changed acronyms, 64 for unusual length changes. Free a non-null
// original using ls_free. On failure the final feed keeps the X-ASR result.
enum { LS_REFINEMENT_FAILED = 16, LS_ACRONYM = 32, LS_DIVERGED = 64 };
LS_API int ls_stream_review(void *state, char **original);
LS_API int ls_stream_feed(void *state, const float *samples, int count, int final, char **result);
LS_API void ls_stream_close(void *state);
LS_API void ls_set_acceleration(int enabled);
LS_API int ls_cache_directory(const char *path);

// Generate a single conservative dictionary correction from a user-edited draft.
// LS_OK and a null result indicate there is no suitable replacement.
LS_API int ls_correction(const char *before, const char *after, char **result);
LS_API int ls_style(const char *instruction, const char *style, char **result);

// Encrypt only dictionary and style. Unlock returns two individually owned strings.
// The passphrase stays on device. Never serialize it or reuse it for transport auth.
LS_API int ls_seal(const char *passphrase, const char *dictionary, const char *style, char **sealed);
LS_API int ls_unseal(const char *passphrase, const char *sealed, char **dictionary, char **style);

// Desktop defaults to retaining weights, mobile to memory-saving mode. No decoder state is reused.
LS_API void ls_set_warm(int enabled);
LS_API int ls_prepare(const char *model);
LS_API void ls_unload(void);
LS_API void ls_free(char *result);

#ifdef __cplusplus
}
#endif
