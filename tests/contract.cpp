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
    CHECK(ls_review("明天下午3點開會。", "明天下午三点开会！") == 0);
    CHECK(ls_review("明天下午3点开会", "明天上午三点开会") & LS_NUMBER);
    CHECK(ls_review("１２：３０", "12:30") == 0);
    CHECK(ls_review("明天 12:30", "明天 12:03") & LS_NUMBER);
    CHECK(ls_review("应付三万元", "应付三元") & LS_NUMBER);
    CHECK(ls_review("Hold 2 BTC", "Hold 2 ETH") & LS_NUMBER);
    CHECK(ls_review("−2.5%", "2.5%") & LS_NUMBER);
    CHECK(ls_review("ROI 5%", "ROI 5") & LS_NUMBER);
    CHECK(ls_review("05 to 08", "08 to 05") & LS_NUMBER);
    CHECK(ls_review("See you at three", "See you at four") & LS_NUMBER);
    CHECK(ls_review("别提交", "提交") & LS_NEGATION);
    CHECK(ls_review("不要买 500 股", "买 50 股") == (LS_NEGATION | LS_NUMBER));
    CHECK(ls_review("Don't send.", "Send.") & LS_NEGATION);
    CHECK(ls_review("Do NOT send.", "Do not send!") == 0);
    CHECK(ls_review("nothing", "something") & LS_NEGATION);
    CHECK(ls_review("Mail hi@example.org.", "Mail hi@example.com.") & LS_LINK);
    CHECK(ls_review("打开 https://example.com/A", "打开 https://example.com/a") & LS_LINK);
    CHECK(ls_review("See https://example.net/a.", "Visit https://example.net/a!") == 0);
    CHECK(ls_review("Please call.", "  \n") == LS_EMPTY);
    CHECK(ls_review("请一起讨论", "我们一起讨论。") == 0);
    CHECK(ls_review("今天先做 A 再做 B", "今天先做 A，然后再做 B。") == 0);
    CHECK(ls_review("明天上午十点半开会", "明天上午十点开会") & LS_NUMBER);
    CHECK(ls_review("今天需要三份", "今天需要五份") & LS_NUMBER);
    CHECK(ls_review("停止自动交易", "开始自动交易") & LS_NEGATION);
    CHECK(ls_review("加仓2 BTC", "减仓2 BTC") & LS_NEGATION);
    CHECK(ls_review("SELL 10 shares", "BUY 10 shares") & LS_NEGATION);
    CHECK(ls_review("明天下午三点半", "明天下午3点半") == 0);
    CHECK(ls_review("周三交付", "周五交付") & LS_NUMBER);
    CHECK(ls_review("预算三万五", "预算三万六") & LS_NUMBER);
    CHECK(ls_correction("请检查 Git Hub 日志", "请检查 GitHub 日志", &result) == LS_OK && result);
    CHECK(std::string(result) == "Git Hub=>GitHub");
    ls_free(result);
    CHECK(ls_correction("现在查看比特必行情", "现在查看比特币行情", &result) == LS_OK && result);
    CHECK(std::string(result) == "比特必=>比特币");
    ls_free(result);
    CHECK(ls_correction("下午3点", "下午4点", &result) == LS_OK && !result);
    CHECK(ls_correction("foo@example.com", "bar@example.com", &result) == LS_OK && !result);
    CHECK(ls_correction("hello", "world", &result) == LS_OK && !result);
    CHECK(ls_style("Edit", "简短直接", &result) == LS_OK && std::string(result).find("简短直接") != std::string::npos);
    ls_free(result);
    CHECK(ls_style("Edit", std::string(513,'a').c_str(), &result) == LS_INVALID && !result);
    ls::Dictionary hintsForSpeech("PostgreSQL\nDocker\nGitHub\n资金费率\n::地址=>private\nBTC");
    CHECK(hintsForSpeech.segmentHints("请用 Docker 运行 PostgreSQL") == "PostgreSQL,Docker");
    CHECK(hintsForSpeech.segmentHints("推送到 Git Hub") == "GitHub");
    CHECK(hintsForSpeech.segmentHints("我今天不写代码").empty());
    CHECK(hintsForSpeech.segmentHints("地址 private").empty());
    ls_unload();
    ls_free(nullptr);
}
