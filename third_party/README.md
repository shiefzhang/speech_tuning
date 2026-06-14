# Third Party Dependencies

Place `whisper.cpp` here when network access is available:

```powershell
git clone --depth 1 https://github.com/ggml-org/whisper.cpp.git third_party\whisper.cpp
```

The Android Gradle build detects `third_party/whisper.cpp/CMakeLists.txt`.
When it exists, the app compiles `libspeech_tuning_whisper.so` and enables real local Whisper inference through JNI.
