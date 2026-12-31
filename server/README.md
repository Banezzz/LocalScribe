# 自部署文字改写与离线转录

客户端在本机识别语音。只有主动选择自部署改写时，才需要把文字和指令传给自己的服务。服务不接收音频，不保存请求或生成访问日志。推理进程每次重新加载模型，结束后退出。

## 启动

从仓库根目录执行。首次构建需要联网下载编译依赖。以下命令下载并校验 Qwen 1.5B，使用当前非 root 用户读取本地密钥文件。已准备好自己的权重时，跳过下载并将 LS_GGUF 设为该文件在 server/models 中的文件名。

```bash
python3 models/download.py qwen-1.5b
export LS_GGUF=qwen2.5-1.5b-instruct-q4_k_m.gguf
umask 077
key=server/api.token
test -e "$key" || openssl rand -hex 32 > "$key"
export LS_UID=$(id -u)
export LS_GID=$(id -g)
docker compose -f server/compose.yaml up --build -d
```

桌面客户端填写完整地址 `http://127.0.0.1:8787/v1/chat/completions`，模型 ID 默认 `localscribe`。所有端点使用 Bearer 认证，密钥取自本地 api.token。跨设备使用时在宿主机前置 HTTPS 反代，限制访问来源，禁用请求正文缓存和敏感日志。手机上的回环地址指向手机自身。

- `GET /health` 检查进程可用性，模型实际可用性需发送一次请求验证。
- `GET /v1/models` 返回唯一模型。通过 `LS_GGUF` 设置文件名，`LS_MODEL_ID` 设置客户端显示名。
- `POST /v1/chat/completions` 仅兼容下列 JSON 子集，结果取 `choices[0].message.content`。

```json
{"model":"localscribe","messages":[{"role":"system","content":"整理为列表"},{"role":"user","content":"买苹果和牛奶"}],"temperature":0,"stream":false}
```

请求须有 Content-Length，上限 64 KiB，最多 8 个连接，同时只执行一次推理。忙时返回 429。默认 90 秒超时返回 504，可设置 `LS_TIMEOUT` 为 1 到 600 秒。

不用容器时使用 Python 3.11+ 运行 `server/localscribe.py serve`。指定 `LS_LIBRARY` 原生库路径、`LS_MODEL_DIR` 模型目录和 `LS_TOKEN_FILE` 密钥文件路径（或仅设 `LS_TOKEN`，16 至 4096 个可见 ASCII 字符）。监听地址 `LS_BIND` 和端口 `LS_PORT` 默认为 127.0.0.1 与 8787。

## 离线命令

沿用上文设置的 LS_GGUF，在构建过镜像的机器上执行，输入须为 16 kHz 单声道 16 位 PCM WAV，最长 30 分钟。结果输出到标准输出。去掉最后一项 GGUF 参数可仅转录。

```bash
python3 models/download.py tiny
cmd=(docker run --rm -i --network none --read-only)
cmd+=(-v "$PWD/server/models:/models:ro")
cmd+=(localscribe-server transcribe - --language zh)
cmd+=(--asr ggml-tiny.bin --gguf "$LS_GGUF")
"${cmd[@]}" < sample.wav
```

长录音按块读取。如内容超过文字模型的处理上限，请先去掉 GGUF 参数保留完整转录，再分段改写。若在只读容器中使用 SenseVoice 或 Paraformer，需额外提供临时空间。下例使用已经构建好的镜像。

```bash
python3 models/download.py paraformer-int8
cmd=(docker run --rm -i --network none --read-only)
cmd+=(--tmpfs /tmp:size=384m)
cmd+=(-v "$PWD/server/models:/models:ro")
cmd+=(localscribe-server transcribe - --language zh)
cmd+=(--asr paraformer-int8.lsasr)
"${cmd[@]}" < sample.wav
```

## 断网双模型转录

先查[模型内存与存储要求](../docs/hardware.md)。以下均衡示例与上文使用相同的 WAV 和镜像。

```bash
python3 models/download.py x-asr-160 qwen3-asr-0.6b
cmd=(docker run --rm -i --network none --read-only)
cmd+=(--tmpfs /tmp:size=1536m)
cmd+=(-v "$PWD/server/models:/models:ro")
cmd+=(localscribe-server transcribe - --asr x-asr-160.lsasr)
cmd+=(--verifier qwen3-asr-0.6b.lsasr)
"${cmd[@]}" < sample.wav
```

去掉 `--verifier` 一行可运行极速。精准需改用 1.7B 包并把 tmpfs 上限提高到例如 `3072m`。临时展开的权重计入 tmpfs 内存，容器总额度还要覆盖进程和其他运行开销。只有 CLI 读取音频。HTTP 服务仍只接受文字。

退出码 0 表示正常输出。若返回 3，标准输出是待核对的 JSON，含 `review`、`initial` 和 `candidate`。校对失败时 `candidate` 为空。此时跳过 GGUF，调用方应先让用户核对，不要直接使用或自动转发。其他非零退出码按错误处理。

独立的[加密设置同步服务](../docs/sync.md)不加载模型，也不与文字改写共用凭据或端口。
