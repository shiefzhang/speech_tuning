# Android 本地 Whisper 推理接入说明

## 推荐实现

手机端使用 `whisper.cpp`，通过 Android NDK 编译 native 库，再由 Java 调用 JNI。

当前 App 已经准备好三件事：

1. 录音格式改成 16kHz、单声道、16-bit PCM WAV。
2. `LocalWhisperEngine` 只接受 `.bin` 或 `.gguf` 模型。
3. 点击“本地模型转写”时，不再调用服务器 `/api/transcriptions`。

## 不能直接使用 `.pt`

仓库中的：

```text
models/base.pt
models/small.pt
models/large-v3-turbo.pt
```

是 PyTorch checkpoint。它们适合服务器训练或 Python 推理，不适合直接放到 Android App 里做端侧推理。

Android 本地推理需要发布类似下面的模型：

```text
models/android/ggml-base.bin
models/android/ggml-small.bin
models/android/whisper-small.gguf
```

## Java 接入点

文件：

```text
app/src/main/java/com/example/speechtuning/LocalWhisperEngine.java
```

需要 native 层实现 `LocalWhisperEngine` 的本地转写入口，参数为模型路径、音频路径和语言代码。

native 库名：

```text
libspeech_tuning_whisper.so
```

## Native 源码状态

JNI 和 CMake 接入文件已经创建：

```text
app/src/main/cpp/CMakeLists.txt
app/src/main/cpp/speech_tuning_whisper.cpp
```

Gradle 会检测：

```text
third_party/whisper.cpp/CMakeLists.txt
```

如果存在，就自动启用 NDK 构建；如果不存在，Android 工程仍可构建，但点击“本地模型转写”会提示 native 库尚未接入。

## Native 层职责

JNI 实现应完成：

1. 加载 `modelPath` 指向的 ggml/GGUF 模型。
2. 读取 `audioPath` 指向的 16kHz 单声道 WAV。
3. 按 `language` 设置 Whisper 参数。
4. 执行本地推理。
5. 返回完整文本给 Java 层。

## 训练与发布

后端仍然保留训练职责。训练完成后，需要导出一个 Android 可用模型，并通过：

```text
GET /api/models/latest?language=zh
```

下发给 App。
