#include "detail.h"
#include <iostream>
#include <limits>
#include <vector>

#define CHECK(test) do { if (!(test)) { std::cerr << "Failure at " << __LINE__ << '\n'; return 1; } } while (0)
int main() {
    ls::Dictionary terms("Git Hub=>GitHub\nGit=>GitHub\n北京=>北京市\nAPI\n");
    CHECK(ls::edit("嗯，今天用 Git Hub。", LS_CLEAN, terms) == "今天用 GitHub。");
    CHECK(ls::edit("嗯，今天用 Git Hub。", LS_VERBATIM, terms) == "嗯，今天用 Git Hub。");
    CHECK(ls::edit("Um, I I use Git and GitLab.", LS_CLEAN, terms) == "I use GitHub and GitLab.");
    CHECK(ls::edit("先去北京。买 2.5 米布；回家。", LS_LIST, terms) == "• 先去北京市\n• 买 2.5 米布\n• 回家");
    CHECK(ls::edit("No, no, cut 5 to 2.5%.", LS_CLEAN, terms) == "No, no, cut 5 to 2.5%.");
    CHECK(ls::edit("a b", LS_CLEAN, ls::Dictionary("a=>b\nb=>a")) == "b a");
    std::vector<float> pcm(16000);
    char sentinel;
    char *result = &sentinel;
    CHECK(ls_transcribe("missing", pcm.data(), 16000, "auto", 1, "", &result) == LS_SILENT);
    CHECK(result == nullptr);
    pcm[0] = std::numeric_limits<float>::quiet_NaN();
    CHECK(ls_transcribe("missing", pcm.data(), 16000, "auto", 0, "", &result) == LS_INVALID);
    CHECK(ls_transcribe("missing", pcm.data(), 1920001, "auto", 0, "", &result) == LS_INVALID);
    CHECK(ls_prepare("missing") == LS_MODEL);
    CHECK(ls_rewrite("", "", "", nullptr) == LS_INVALID);
    for (int id = 1; id <= 7; ++id) {
        CHECK(ls_instruction(id, "Write a heading", &result) == LS_OK);
        CHECK(result && *result);
        ls_free(result);
    }
    CHECK(ls_instruction(7, " ", &result) == LS_INVALID && result == nullptr);
    CHECK(ls_instruction(8, "unused", &result) == LS_INVALID && result == nullptr);
    CHECK(ls_simplify("我們明天下午3點開會，請準備項目資料。API", &result) == LS_OK);
    CHECK(std::string(result) == "我们明天下午3点开会，请准备项目资料。API");
    ls_free(result);
    CHECK(ls_instruction(3, "明天下午开会，讨论 API", &result) == LS_OK);
    CHECK(std::string(result).find("中文") != std::string::npos);
    CHECK(std::string(result).find("API") == std::string::npos);
    ls_free(result);
    CHECK(ls_instruction(3, "明日の会議", &result) == LS_OK);
    CHECK(std::string(result).find("中文") == std::string::npos);
    ls_free(result);
    const char *shortcuts = "Git Hub=>GitHub\n  ::我的签名=>Thanks,\\nAlex\n::CODE=>::我的签名\n::Drive=>C:\\\\notes";
    ls::Dictionary hints(shortcuts);
    CHECK(hints.prompt == "GitHub");
    CHECK(ls::edit("我的签名", LS_CLEAN, hints) == "我的签名");
    CHECK(ls_snippet(shortcuts, " 我的簽名。", &result) == LS_OK && result);
    CHECK(std::string(result) == "Thanks,\nAlex");
    ls_free(result);
    CHECK(ls_snippet(shortcuts, "• Code!", &result) == LS_OK && result);
    CHECK(std::string(result) == "::我的签名");
    ls_free(result);
    CHECK(ls_snippet(shortcuts, "Drive", &result) == LS_OK && result);
    CHECK(std::string(result) == "C:\\notes");
    ls_free(result);
    CHECK(ls_snippet(shortcuts, "不要发我的签名。", &result) == LS_OK && !result);
    CHECK(ls_snippet("::a=>one\n::A=>two","a", &result) == LS_INVALID && !result);
    CHECK(ls_snippet("::a=>\\n", "a", &result) == LS_INVALID && !result);
    CHECK(ls_snippet("", "hey", &result) == LS_OK && !result);
    ls_unload();
    ls_free(nullptr);
}
