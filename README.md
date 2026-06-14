# Speech Tuning

Speech Tuning 是一个 Android 语音标注 MVP，用于完成“录音 -> 语音转文字 -> 人工修正 -> 样本上传 -> 后台训练”的闭环。

App 支持两种转写方式：

- **本地 Whisper**：使用 `whisper.cpp` native 库在手机端推理。
- **Groq 在线转写**：把录音上传到 Groq Speech-to-Text API，使用 `whisper-large-v3-turbo` 或 `whisper-large-v3` 转写。

## 功能

- 底部 3 个 tab：录音、列表、设置。
- 录音页：录制 16kHz 单声道 WAV，停止录音后自动转写，显示转写进度，用户可修正文本并保存样本。
- 列表页：查看本地样本，支持全选、批量上传、批量删除、录音回放、显示录音时长和 AI 判断语言。
- 设置页：选择本地模型文件、配置转写线程数、选择本地/Groq 转写模式、填写 Groq API Key。
- 样本上传：把音频、修正文本、语言、模型信息上传到后端。

## Android 构建

```powershell
$env:JAVA_HOME='D:\android-studio\jbr'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat assembleDebug
```

构建产物：

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Groq 在线转写

### 申请 Groq API Key

1. 打开 [Groq Console](https://console.groq.com/)。
2. 注册或登录 Groq 账号。
3. 进入 **API Keys** 页面。
4. 点击 **Create API Key**。
5. 复制生成的 API Key。请妥善保存，页面关闭后通常不能再次完整查看。

### 在 App 中配置

1. 打开 App 的 **设置** tab。
2. 在 **转写模式** 中选择 **Groq 在线**。
3. 在 **Groq API Key** 输入框中粘贴 API Key。
4. 选择 Groq 模型：
   - `whisper-large-v3-turbo`：速度优先，推荐默认使用。
   - `whisper-large-v3`：质量优先，速度相对慢一些。
5. 点击 **保存 Groq 设置**。

配置完成后，录音停止会自动上传 WAV 到 Groq 转写，并把返回文本显示在修正文本框中。

注意：Groq 在线模式会把录音上传到 Groq 服务，请确认样本数据允许使用外部 API。

## 本地 Whisper

本地模式依赖 `whisper.cpp` 和 ggml/GGUF 模型。

仓库 `models` 目录下的 `.bin` / `.gguf` 文件会在构建时复制进 APK assets。App 首次启动时会把内置模型复制到私有目录，并作为默认本地模型使用。

当前默认模型示例：

```text
models/ggml-base-q5_1.bin
```

设置页也可以从本机选择其他 `.bin` 或 `.gguf` 模型文件。选择后，App 会复制到私有目录，后续本地转写使用该文件。

本地转写性能建议：

- 手机端优先使用 `tiny`、`base` 或量化模型。
- 设置页可调整线程数：`2 / 4 / 6 / 8`。
- 每条标注音频建议控制在 5 到 15 秒。

## Mock 后端

mock server 用于接收标注样本：

```powershell
python .\server\mock_server.py
```

App 中服务器地址：

- Android 模拟器：`http://10.0.2.2:8000`
- 真机：填写电脑局域网 IP，例如 `http://192.168.1.10:8000`

样本保存位置：

```text
server_data/samples
```

## 样本字段

本地保存和上传样本时包含：

```json
{
  "id": "sample_yyyyMMddHHmmssSSS",
  "language": "auto",
  "detected_language": "zh",
  "duration_ms": 12000,
  "audio_path": ".../recording.wav",
  "corrected_text": "人工修正后的文本",
  "transcription_id": "local_xxx",
  "local_model_version": "groq:whisper-large-v3-turbo",
  "created_at": "2026-06-14 18:00:00",
  "uploaded": false
}
```

`local_model_version` 在本地模式下记录本地模型名，在 Groq 模式下记录 `groq:<model>`。

## 项目结构

```text
app/src/main/java/com/example/speechtuning
  MainActivity.java          # 主界面、录音、转写、列表、设置
  WavRecorder.java           # 16kHz mono WAV 录音
  LocalWhisperEngine.java    # 本地 Whisper JNI 封装

app/src/main/cpp
  CMakeLists.txt
  speech_tuning_whisper.cpp  # whisper.cpp JNI 实现

models
  *.bin / *.gguf             # Android 可用本地模型

server
  mock_server.py             # 样本上传 mock 后端

docs
  architecture.html
  api-contract.md
  local-whisper.md
```

## 文档

- `docs/architecture.html`：闭环架构说明
- `docs/api-contract.md`：App 与后端接口契约
- `docs/local-whisper.md`：手机本地 Whisper 推理接入说明
