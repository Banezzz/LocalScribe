#pragma once

#include <string_view>

namespace ls::typing {
// Keep ambiguous abbreviations available without replacing valid Pinyin.
// Only exact, complete spellings may appear inside a mixed phrase.
struct Term { std::string_view key, display; };
inline constexpr Term terms[] = {
    {"ai","AI"}, {"api","API"}, {"app","App"}, {"android","Android"},
    {"asr","ASR"}, {"aws","AWS"}, {"btc","BTC"}, {"bug","bug"},
    {"chatgpt","ChatGPT"}, {"ci","CI"}, {"cli","CLI"}, {"cloudflare","Cloudflare"},
    {"code","code"}, {"codex","Codex"}, {"coinglass","CoinGlass"}, {"commit","commit"},
    {"cpu","CPU"}, {"css","CSS"}, {"csv","CSV"}, {"cursor","Cursor"},
    {"datalake","DataLake"}, {"debug","debug"}, {"deploy","deploy"}, {"docker","Docker"},
    {"email","email"}, {"eth","ETH"}, {"excel","Excel"}, {"git","Git"},
    {"github","GitHub"}, {"gitlab","GitLab"}, {"gpu","GPU"}, {"html","HTML"},
    {"http","HTTP"}, {"https","HTTPS"}, {"icloud","iCloud"}, {"id","ID"},
    {"ios","iOS"}, {"ipad","iPad"}, {"iphone","iPhone"}, {"java","Java"},
    {"javascript","JavaScript"}, {"json","JSON"}, {"llm","LLM"}, {"localscribe","LocalScribe"},
    {"mac","Mac"}, {"macos","macOS"}, {"markdown","Markdown"}, {"merge","merge"},
    {"mysql","MySQL"}, {"openai","OpenAI"}, {"parquet","Parquet"}, {"pdf","PDF"},
    {"postgresql","PostgreSQL"}, {"pr","PR"}, {"python","Python"}, {"qwen","Qwen"},
    {"react","React"}, {"redis","Redis"}, {"review","review"}, {"rust","Rust"},
    {"sdk","SDK"}, {"slack","Slack"}, {"sql","SQL"}, {"swift","Swift"},
    {"telegram","Telegram"}, {"test","test"}, {"token","token"}, {"typescript","TypeScript"},
    {"ui","UI"}, {"url","URL"}, {"usdt","USDT"}, {"ux","UX"},
    {"vscode","VS Code"}, {"websocket","WebSocket"}, {"wifi","Wi-Fi"}, {"windows","Windows"}
};
}
