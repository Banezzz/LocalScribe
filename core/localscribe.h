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
LS_API int ls_prepare(const char *model);
LS_API void ls_unload(void);
LS_API void ls_free(char *result);

#ifdef __cplusplus
}
#endif
