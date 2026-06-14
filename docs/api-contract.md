# Speech Tuning API Contract

Android 客户端负责本地录音、本地 Whisper 推理和人工修正。服务器不再承担实时转写，只负责样本收集、训练任务和 Android 本地模型发布。

## POST /api/samples

Multipart form:

- `language`: 目标语言代码，例如 `zh`、`en`、`ja`
- `audio`: 录音文件，当前 App 上传 16kHz 单声道 `.wav`
- `corrected_text`: 用户修正后的最终文本
- `transcription_id`: 本地转写 ID，可用于排查
- `local_model_version`: App 本地推理使用的模型文件名或版本号

Response:

```json
{
  "sample_id": "sample_20260606_000001",
  "status": "accepted"
}
```

## GET /api/models/latest?language=zh

返回当前语言最新发布的 Android 本地推理模型二进制文件。

要求：

- 返回 `.bin` 或 `.gguf`，用于 `whisper.cpp` 手机端推理。
- 不要直接返回 `.pt`，Android App 不会把 PyTorch checkpoint 当作本地 Whisper 模型使用。
- 生产环境建议先提供模型元数据接口，比较版本、大小和校验和后再下载。

## 后端训练闭环

1. App 使用本地模型生成初转写。
2. 用户修正文本。
3. App 上传 `{audio, corrected_text, language, local_model_version}`。
4. 后端将音频和文本落库。
5. 后台任务按语言和质量规则筛选样本，生成训练集。
6. 后端训练或微调 Whisper。
7. 评估 WER/CER、人工抽检，通过后导出 Android 可用的 ggml/GGUF 模型。
8. App 下载最新模型，继续本地验证和采样。
