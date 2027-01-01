#include "engine.h"
#include <climits>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iterator>
#include <iostream>
#include <set>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>
#include <unistd.h>

namespace {
void require(bool condition, const std::string& message) {
    if (!condition) throw std::runtime_error(message);
}

struct Choice { int consumed; std::string word, reading; };

std::vector<Choice> query(void* db, std::string raw, int mode, int limit = 96) {
    std::istringstream input(ls_keys_lookup(db, raw.c_str(), mode, limit));
    std::vector<Choice> choices;
    std::set<std::string> seen;
    std::string line;
    while (std::getline(input, line)) {
        auto tab = line.find('\t'), next = line.find('\t', tab + 1);
        require(tab != std::string::npos && next != std::string::npos, "row syntax");
        Choice c{std::stoi(line.substr(0, tab)), line.substr(tab + 1, next - tab - 1), line.substr(next + 1)};
        require(!c.reading.empty() && !c.word.empty() && seen.insert(c.word).second, "duplicate or empty candidate");
        require(mode == 3 ? c.consumed == 0 : (c.consumed > 0 && static_cast<size_t>(c.consumed) <= raw.size()),
                "incorrect consumption");
        if (mode == 2 || mode == 5) require(c.reading == c.word && c.consumed == static_cast<int>(raw.size()), "English contract");
        if (mode >= 4) require(c.consumed == static_cast<int>(raw.size()), "partial gesture or code");
        if (mode == 6) require(c.word.size() == 3 && c.reading == c.word, "one character per trace");
        if (mode == 4) require(c.reading.size() <= 4 && c.reading.find(raw) == 0, "wrong Wubi code");
        choices.push_back(std::move(c));
    }
    require(static_cast<int>(choices.size()) <= limit, "limit exceeded");
    return choices;
}

void first(void* db, const std::string& raw, int mode, const std::string& expected) {
    auto results = query(db, raw, mode);
    require(!results.empty() && results.front().word == expected,
            raw + " expected " + expected + ", got " + (results.empty() ? "<empty>" : results.front().word));
    auto once = query(db, raw, mode, 1);
    require(once.size() == 1 && once.front().word == expected, "best result changed with limit");
    if (mode != 3) require(results.front().consumed == int(raw.size()), raw + " not fully consumed");
}

void fixture() {
    std::cout << "ni\t你\t1000000\nni\t泥\t200\nni\t你\t1\n"
                 "hao\t好\t600000\nni hao\t你好\t490000\nni hao ma\t你好吗\t79000\n"
                 "zhong guo\t中国\t930000\nzhong\t中\t470000\nguo\t国\t380000\n"
                 "jin tian\t今天\t830000\nming tian\t明天\t750000\n"
                 "xia wu\t下午\t430000\nsan dian\t三点\t113000\n"
                 "wo\t我\t950000\nai\t爱\t700000\n"
                 "xian\t先\t840000\nxi an\t西安\t150000\n"
                 "xing\t行\t92000\nhang\t行\t61000\nen\t嗯\t8000\n"
                 "en\ttehran\t120\nen\tthe\t980000\nen\thello\t540000\nen\thelp\t90000\nen\thel\t1800\n"
                 "en\tcan't\t71000\nen\tLocalScribe\t90000\n";
    for (int i = 1; i <= 105; ++i) std::cout << "shi\t示" << i << "\t" << i << '\n';
}

void region(const char* path, bool real = false) {
    std::ifstream in(path, std::ios::binary);
    const std::string data{std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>()};
    const char* tmp = std::getenv("TMPDIR");
    std::string name = (tmp ? std::string(tmp) : ".") + "/typing.asset.XXXXXX";
    int asset = mkstemp(name.data());
    require(asset >= 0 && !unlink(name.c_str()), "temporary asset");
    FILE* container = fdopen(asset, "wb+");
    require(container && !data.empty(), "create asset fixture");
    const long long offset = sysconf(_SC_PAGESIZE) + 37;
    const auto length = static_cast<long long>(data.size());
    require(!std::fseek(container, offset, SEEK_SET) &&
            std::fwrite(data.data(), 1, data.size(), container) == data.size() &&
            std::fputc(0, container) == 0 && !std::fflush(container), "write asset fixture");
    int fd = fileno(container);
    require(!ls_keys_open_region(-1, offset, length) && !ls_keys_open_region(fd, -1, length) &&
            !ls_keys_open_region(fd, offset, -1) && !ls_keys_open_region(fd, offset, 0) &&
            !ls_keys_open_region(fd, LLONG_MAX, length) && !ls_keys_open_region(fd, offset, LLONG_MAX) &&
            !ls_keys_open_region(fd, offset, length + 2) && !ls_keys_open_region(fd, offset, length - 1) &&
            !ls_keys_open_region(fd, offset - 1, length), "reject invalid slice");
    if (real) {
        // Corrupt the section offsets and the final stroke group end in turn.
        for (auto tail : {4, 8, 12}) {
            long long pos = offset + length - tail;
            require(pwrite(fd, "\xff\xff\xff\xff", 4, pos) == 4 &&
                    !ls_keys_open_region(fd, offset, length), "out-of-range section");
            require(pwrite(fd, data.data() + length - tail, 4, pos) == 4, "restore asset");
        }
    }
    auto* mapped = ls_keys_open_region(fd, offset, length);
    require(mapped && !std::fclose(container), "caller retains file descriptor");
    if (real) {
        first(mapped, "khlg", 4, "中国");
        first(mapped, "amzm/mamz", 6, "十");
    } else {
        require(query(mapped, "khlg", 4).empty() && query(mapped, "amzm", 6).empty(),
                "no extra sections in legacy data");
    }
    first(mapped, "nihao", 0, "你好");
    first(mapped, "hgfedfgjklo", 5, "hello");
    ls_keys_close(mapped);
}

void handwriting(void* db) {
    // Hand-drawn, independent of the template builder. Same endpoints,
    // distinct interior shapes. Include a tap and repeated touch samples.
    first(db, "mm", 6, "丶");
    first(db, "afuf", 6, "一");
    first(db, "afufaxtxuxuf", 6, "乙");
    first(db, "mamz", 6, "丨");
    first(db, "amzm/mamz", 6, "十");
    first(db, "bhbhmqxl/nbndndmw", 6, "十");
    first(db, "maaz/mkzz", 6, "人");
    first(db, "eivh/byyy", 6, "二");
    first(db, "edeu/eduduu/euuu", 6, "口");
    first(db, "clwl/mamkaz/mlzx", 6, "大");
    first(db, "clwl/mamz/mlax/mlzx", 6, "木");
    first(db, "mamzjx/cilifrby/wilo/mnzx", 6, "水");
    first(db, "dbwb/emum/mdmy/byyy", 6, "王");
    first(db, "od/bkwl/lobw/rnxw", 6, "六");
    first(db, "dady/davavy/dmvm/dyvy", 6, "日");
    first(db, "cbcy/cbwbwy/cmwm/mbmy/cywy", 6, "田");
    first(db, "ehfr/ehvhvr/frvr/mamz", 6, "中");
    first(db, "eieu/eiwixu/euxu/nanw", 6, "中");
    first(db, "hbam/ekez/obhl/nfyfwl/rfrzox/mohv/voyv", 6, "你");
    first(db, "gacqqw/nbklfyaz/bmoo/rbzbuk/ukulvyrw/pmyk", 6, "好");
    first(db, "bbby/bbyyyy/fhuh/mhmv/goup/esvs/poru/byyy", 6, "国");
    for (auto q : {"", "/", "a", "a/aa", "/aa", "aa/", "aa//zz", "aa/zzz",
                   "ab/cD", "01", "am zm", "aa/aa", "一", "aa\tzz", "AA"})
        require(query(db, q, 6).empty(), "malformed handwriting");
    std::string dense;
    for (int i = 0; i < 511; ++i) dense += "am";
    dense += "zm";
    first(db, dense, 6, "一");
    require(query(db, dense + "zm", 6).empty(), "handwriting byte bound");
    std::string many = "aa";
    for (int i = 0; i < 40; ++i) many += "/zz";
    require(query(db, many, 6).empty(), "handwriting stroke bound");
    require(!*ls_keys_lookup(db, nullptr, 6, 1) && !*ls_keys_lookup(db, "afuf", 6, 0) &&
            !*ls_keys_lookup(db, "afuf", 6, 97) && !*ls_keys_lookup(db, "afuf", 7, 1),
            "invalid lookup should clear prior candidates");
}

void bilingual(void* db) {
    auto contains = [&](const std::string& raw, const std::string& expected) {
        const auto rows = query(db,raw,0,4);
        for (const auto& item : rows)
            if (item.word == expected && item.consumed == static_cast<int>(raw.size())) return;
        throw std::runtime_error("Missing full candidate " + expected + " for " + raw);
    };
    first(db, "github", 0, "GitHub");
    first(db, "python", 0, "Python");
    first(db, "bangworeviewyixiazhegepr", 0, "帮我 review 一下这个 PR");
    first(db, "zaiiosshang", 0, "在 iOS 上");
    first(db, "ci", 0, "此");
    contains("ci","CI");
    contains("btc","BTC");
    contains("hello","hello");
    contains("nihoa","你好");
    contains("nihhao","你好");
    for (const auto& item : query(db, "git'hub", 0))
        require(item.word != "GitHub", "mixed word must respect an explicit boundary");
    for (const auto& item : query(db, "ni'hoa", 0))
        require(item.word != "你好" || item.consumed != 6, "correction crossed a boundary");
    for (const auto& item : query(db, "github", 1))
        require(item.word != "GitHub", "Pinyin mixed candidate leaked into nine-key mode");
}

void production(void* db) {
    bilingual(db);
    for (const char* q : {"nihao", "nh", "niha", "ni'hao"}) first(db, q, 0, "你好");
    for (const char* q : {"mingtianxiawusandian", "mingtianxwsd", "mtxwsd"})
        first(db, q, 0, "明天下午三点");
    first(db, "mingtianxiawusandiankaihui", 0, "明天下午三点开会");
    first(db, "zwsrf", 0, "中文输入法");
    first(db, "xi'an", 0, "西安");
    first(db, "xian", 0, "先");
    first(db, "64426", 1, "你好");
    first(db, "962464", 1, "我爱你");
    for (auto q : {"wq", "wqi", "wqiy"}) first(db, q, 4, "你");
    first(db, "g", 4, "一");
    first(db, "q", 4, "我");
    first(db, "trnt", 4, "我");
    first(db, "gggg", 4, "王");
    first(db, "vbg", 4, "好");
    first(db, "khk", 4, "中");
    first(db, "wqvb", 4, "你好");
    first(db, "khlg", 4, "中国");
    first(db, "ltif", 4, "输入法");
    first(db, "kwwl", 4, "中华人民共和国");
    auto shortCode = query(db, "wq", 4, 2);
    require(shortCode.size() == 2 && shortCode[1].word == "你好" &&
            shortCode[1].reading == "wqvb", "Wubi prefix completion");
    for (auto q : {"", "wqiyy", "WQ", "w q", "w1", "a'", "z", "你"})
        require(query(db, q, 4).empty(), "invalid or unrelated Wubi code");
    handwriting(db);
    first(db, "helo", 2, "hello");
    for (auto q : {"helo", "heeelllo", "hgtfrertyhjklo", "hgfedfgjklo"})
        first(db, q, 5, "hello");
    first(db, "wertyuioiuytrtyhujklkjhgfd", 5, "world");
    first(db, "swertyuiopoiuytre", 5, "swipe");
    first(db, "tyuiopoijnbhg", 5, "typing");
    first(db, "asdfgyuioplkjhytre", 5, "apple");
    first(db, "cxsasdfcvbnbhgt", 5, "can't");
    first(db, "github", 5, "GitHub");
    first(db, "keyboard", 5, "keyboard");
    first(db, "three", 5, "three");
    first(db, "art", 5, "art");
    first(db, "tyuio", 5, "to");
    first(db, "sdfghjklo", 5, "so");
    for (auto q : {"", "he", "hhee", "Hello", "h e", "he/o", "h'l", "qzq"})
        require(query(db, q, 5).empty(), "invalid or unrelated glide");
    require(query(db, std::string(61, 'h') + "elo", 5, 1).size() == 1 &&
            query(db, std::string(62, 'h') + "elo", 5).empty(), "glide bounds");
    first(db, "teh", 2, "the");
    first(db, "你", 3, "好");
}

void test(void* db) {
    for (const char* q : {"nihao", "NI HAO", "nh", "nhao", "nih", "ni'hao"}) first(db, q, 0, "你好");
    for (const char* q : {"zhongguo", "zhongg", "zguo", "zg"}) first(db, q, 0, "中国");
    first(db, "jintian", 0, "今天");
    first(db, "niha", 0, "你好");
    for (const auto& c : query(db, "niha", 0))
        require(c.word != "你好爱", "partial syllables should favor real completions");
    first(db, "woaini", 0, "我爱你");
    first(db, "mingtianxiawusandian", 0, "明天下午三点");
    first(db, "mtxwsd", 0, "明天下午三点");
    first(db, "mingtianxwsd", 0, "明天下午三点");
    first(db, "64426", 1, "你好");
    first(db, "962464", 1, "我爱你");
    first(db, "xian", 0, "先");
    first(db, "xi'an", 0, "西安");
    first(db, "94'26", 1, "西安");
    for (auto& item : query(db, "xi'an", 0)) require(item.word != "先", "explicit boundary ignored");
    first(db, "xing", 0, "行");
    first(db, "hang", 0, "行");
    first(db, "en", 0, "嗯");
    first(db, "你", 3, "好");
    first(db, "你好", 3, "吗");
    auto prefix = query(db, "ni'hao", 0);
    auto quick = query(db, "nihao", 0, 3);
    require(quick.size() == 3 && quick[1].word == "你" && quick[2].word == "你好吗",
            "known prefixes should precede arbitrary sentence variants");
    bool part = false;
    for (const auto& c : prefix)
        if (c.word == "你") part = c.consumed == 3 && c.reading == "ni";
    require(part, "selecting 你 should leave hao");
    auto many = query(db, "shi", 0);
    require(many.size() == 96 && many.front().word == "示105", "homophone pagination");
    first(db, "hel", 2, "hello");
    first(db, "Hel", 2, "Hello");
    first(db, "HE", 2, "HELLO");
    first(db, "LOC", 2, "LOCALSCRIBE");
    first(db, "local", 2, "LocalScribe");
    first(db, "teh", 2, "the");
    first(db, "hellp", 2, "hello");
    first(db, "can'", 2, "can't");
    require(query(db, "a1b", 2).empty() && query(db, "100", 0).empty() &&
            query(db, "603", 1).empty() && query(db, "无", 3).empty(), "unrelated suggestions");
    require(query(db, std::string(65, 'n'), 0).empty() && query(db, "", 2).empty(), "input bounds");
}
}

int main(int argc, char** argv) try {
    if (argc == 2 && std::string(argv[1]) == "--fixture") { fixture(); return 0; }
    require(argc >= 2, "usage: test --fixture | test PATH.lex [MODE QUERY ...]");
    auto* db = ls_keys_open(argv[1]);
    require(db, "cannot open lexicon");
    if (argc == 3 && std::string(argv[2]) == "--real") {
        region(argv[1], true);
        production(db);
        std::cout << "Bundled mobile dictionary checks passed\n";
    } else if (argc > 3) {
        for (int i = 3; i < argc; ++i) std::cout << argv[i] << "\n" << ls_keys_lookup(db, argv[i], std::stoi(argv[2]), 10) << "\n";
    } else {
        region(argv[1]);
        test(db);
        std::cout << "Pinyin, keypad, phrase boundaries, English and continuation checks passed\n";
    }
    ls_keys_close(db);
    return 0;
} catch (const std::exception& e) { std::cerr << e.what() << '\n'; return 1; }
