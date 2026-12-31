#include "detail.h"
#include <algorithm>
#include <cctype>
#include <string_view>

namespace {
using View = std::string_view;
using Items = std::vector<std::string>;

bool digit(char c) { return c >= '0' && c <= '9'; }
bool letter(char c) {
    return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
}
bool starts(View text, View prefix) { return text.substr(0, prefix.size()) == prefix; }

View prefixOf(View s, std::initializer_list<View> choices) {
    for (auto item : choices) {
        if (!starts(s, item)) continue;
        if (letter(item.back()) && s.size() > item.size() && letter(s[item.size()])) continue;
        return item;
    }
    return {};
}

// Fold full-width ASCII and Unicode minus without discarding minus signs, currency,
// decimal points, leading zeroes, or case-sensitive link paths.
std::string normalize(View text) {
    std::string out;
    while (!text.empty()) {
        auto p = reinterpret_cast<const unsigned char *>(text.data());
        if (text.size() >= 3 && p[0] == 0xef && (p[1] == 0xbc || p[1] == 0xbd)) {
            int ascii = ((p[1] - 0xbc) << 6) + (p[2] & 63) + 32;
            if (ascii >= 33 && ascii <= 126) {
                out += static_cast<char>(ascii);
                text.remove_prefix(3);
                continue;
            }
        }
        if (starts(text, "−") || starts(text, "’") || starts(text, "　")) {
            out += starts(text, "−") ? '-' : starts(text, "’") ? '\'' : ' ';
            text.remove_prefix(3);
        } else {
            out += text.front();
            text.remove_prefix(1);
        }
    }
    return out;
}

void links(std::string &text, Items &items) {
    for (size_t i = 0; i < text.size();) {
        auto c = static_cast<unsigned char>(text[i]);
        if (c <= 32 || c >= 127 || text[i] == '<' || text[i] == '>') { ++i; continue; }
        auto begin = i;
        while (i < text.size() && text[i] > 32 && static_cast<unsigned char>(text[i]) < 127 &&
               text[i] != '<' && text[i] != '>') ++i;
        View word(text.data()+begin, i-begin);
        auto at = word.find('@');
        size_t url = std::min({word.find("https://"), word.find("http://"), word.find("www.")});
        if (url != View::npos) word.remove_prefix(url);
        else if (at == View::npos || !at || at+1 == word.size()) continue;
        else {
            auto start = word.find_last_of("([\"':", at);
            if (start != View::npos) word.remove_prefix(start+1);
        }
        while (!word.empty() && View(".,;:!?)]\"'").find(word.back()) != View::npos) word.remove_suffix(1);
        items.emplace_back(word);
        std::fill(text.begin()+begin, text.begin()+i, ' ');
    }
}

View unit(View s) {
    return prefixOf(s, {"%", "‰", "美元", "万元", "人民币", "美金", "欧元", "日元", "韩元", "元",
                        "万", "亿", "千", "十", "百", "倍", "成", "点半", "点", "时", "年", "月", "日", "号",
                        "天", "周", "分钟", "小时", "秒", "分", "公里", "公斤", "克", "米", "股", "个",
                        "份", "件", "次", "名", "人", "张", "条", "套", "笔", "台", "页", "家", "岁",
                        "usdt", "usdc", "btc", "eth", "usd", "eur", "cny", "jpy", "krw", "gbp",
                        "million", "billion", "thousand", "percent", "am", "pm", "bps", "kg", "km",
                        "mb", "gb", "ms", "hours", "minutes", "seconds", "days", "k", "m", "b"});
}

View skipSpaces(View s) {
    while (!s.empty() && (s.front() == ' ' || s.front() == '\t')) s.remove_prefix(1);
    return s;
}

size_t number(View text, Items &items) {
    View s = text;
    auto sign = prefixOf(s, {"-", "+", "负", "正"});
    s = skipSpaces(s.substr(sign.size()));
    auto currency = prefixOf(s, {"$", "£", "¥", "€", "₩", "usd", "eur", "cny", "jpy", "krw", "gbp"});
    s = skipSpaces(s.substr(currency.size()));
    if (s.empty()) return 0;
    std::string value;
    static constexpr View figures[] = {"零","一","二","三","四","五","六","七","八","九","〇","两"};
    bool explicitNumber = false;
    while (!s.empty()) {
        if (digit(s.front())) {
            explicitNumber = true;
            value += s.front();
            s.remove_prefix(1);
            continue;
        }
        if (!value.empty() && s.size() > 1 && digit(s[1]) &&
            (s.front() == '.' || s.front() == ',' || s.front() == ':')) {
            value += s.front();
            s.remove_prefix(1);
            continue;
        }
        auto scale = prefixOf(s, {"十", "百", "千", "万", "亿"});
        if (!scale.empty()) {
            explicitNumber = true;
            value += scale;
            s.remove_prefix(scale.size());
            continue;
        }
        size_t index = 0;
        while (index < std::size(figures) && !starts(s, figures[index])) ++index;
        if (index == std::size(figures)) break;
        s.remove_prefix(figures[index].size());
        value += static_cast<char>('0' + (index == 11 ? 2 : index % 10));
    }
    if (value.empty()) return 0;
    if (!explicitNumber && value.size() == 1 && unit(skipSpaces(s)).empty() &&
        sign.empty() && currency.empty()) return 0;
    auto suffix = unit(skipSpaces(s));
    if (!suffix.empty()) s = skipSpaces(s).substr(suffix.size());
    std::string token(sign == "负" ? "-" : sign == "正" ? "+" : sign);
    token += currency;
    token += value;
    token += suffix == "percent" ? "%" : suffix;
    items.push_back(std::move(token));
    return text.size() - s.size();
}

struct Facts {
    Items numbers, negatives, addresses;
    explicit Facts(std::string text) {
        links(text, addresses);
        text = ls::simplified(text);
        for (auto &ch : text) if (ch >= 'A' && ch <= 'Z') ch += 'a' - 'A';
        View s(text);
        while (!s.empty()) {
            if (std::isspace(static_cast<unsigned char>(s.front()))) {
                s.remove_prefix(1);
                continue;
            }
            if (auto week = prefixOf(s, {"星期", "周", "礼拜"}); !week.empty()) {
                auto day = prefixOf(s.substr(week.size()), {"一","二","三","四","五","六","日","天"});
                if (!day.empty()) {
                    numbers.emplace_back("weekday-" + std::string(day == "天" ? "日" : day));
                    s.remove_prefix(week.size() + day.size());
                    continue;
                }
            }
            if (auto period = prefixOf(s, {"今天","昨天","明天","后天","上午","下午","晚上","凌晨","中午",
                                           "today","yesterday","tomorrow","noon","midnight"}); !period.empty()) {
                numbers.emplace_back(period);
                s.remove_prefix(period.size());
                continue;
            }
            if (auto length = number(s, numbers)) {
                s.remove_prefix(length);
                continue;
            }
            if (letter(s.front())) {
                size_t len = 1;
                while (len < s.size() && (letter(s[len]) || s[len] == '\'')) ++len;
                auto word = s.substr(0, len);
                auto neg = prefixOf(word, {"not","no","never","none","nothing","cannot","without","neither","nor",
                                          "non","pas","aucun","jamais","nicht","kein","keine","nie","nunca","sin"});
                auto direction = prefixOf(word, {"buy","sell","approve","reject","allow","deny","increase","decrease",
                                                 "enable","disable","stop","start","cancel"});
                if (direction == word || neg == word || (len >= 3 && word.substr(len-3) == "n't")) negatives.emplace_back(word);
                auto count = prefixOf(word, {"zero","one","two","three","four","five","six","seven","eight","nine",
                                             "ten","eleven","twelve","hundred","thousand","million","billion"});
                if (count == word) numbers.emplace_back(word);
                if (word == "minus" || word == "negative" || word == "plus") numbers.emplace_back(word);
                s.remove_prefix(len);
                continue;
            }
            auto neg = prefixOf(s, {"没有","并非","不能","不要","不用","不是","禁止","拒绝","取消","不","未","没","无","别",
                                    "加仓","减仓","买入","卖出","做多","做空","停止","开始","启用","停用",
                                    "增加","减少","同意","允许","关闭","开启","删除","保留",
                                    "ない","ません","않","없","안 "});
            if (!neg.empty()) {
                negatives.emplace_back(neg);
                s.remove_prefix(neg.size());
            } else s.remove_prefix(1);
        }
    }
};
}

extern "C" int ls_review(const char *source, const char *candidate) try {
    if (!source || !candidate) return LS_EMPTY;
    if (View(source).size() > 131072 || View(candidate).size() > 131072) return LS_EMPTY;
    auto before = normalize(source), after = normalize(candidate);
    if (before.find_first_not_of(" \r\n\t") == std::string::npos ||
        after.find_first_not_of(" \r\n\t") == std::string::npos) return LS_EMPTY;
    if (before == after) return 0;
    Facts raw(std::move(before)), edited(std::move(after));
    int reasons = 0;
    if (raw.numbers != edited.numbers) reasons |= LS_NUMBER;
    if (raw.negatives != edited.negatives) reasons |= LS_NEGATION;
    if (raw.addresses != edited.addresses) reasons |= LS_LINK;
    return reasons;
} catch (...) { return LS_EMPTY; }
