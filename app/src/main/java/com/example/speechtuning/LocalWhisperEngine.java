package com.example.speechtuning;

import java.io.File;
import java.util.Locale;

public class LocalWhisperEngine {
    private static final String NATIVE_LIBRARY = "speech_tuning_whisper";
    private static boolean nativeLoadAttempted;
    private static boolean nativeLibraryLoaded;

    public TranscriptionResult transcribe(File modelFile, File audioFile, String language, int threadCount) {
        if (modelFile == null || !modelFile.exists()) {
            throw new IllegalStateException("未选择本地模型，请先到设置页选择 .bin 或 .gguf 文件。");
        }
        if (audioFile == null || !audioFile.exists()) {
            throw new IllegalStateException("未找到录音文件。");
        }
        if (!isWhisperCppModel(modelFile)) {
            throw new IllegalStateException("当前文件不是 whisper.cpp 可用模型：" + modelFile.getName());
        }
        if (!loadNativeLibrary()) {
            throw new IllegalStateException("本地推理 native 库尚未接入。请先放入 whisper.cpp 源码并重新构建 APK。");
        }
        String text = nativeTranscribe(modelFile.getAbsolutePath(), audioFile.getAbsolutePath(), language, threadCount);
        return new TranscriptionResult(text, nativeGetLastDetectedLanguage());
    }

    public void releaseModel() {
        if (loadNativeLibrary()) {
            nativeReleaseModel();
        }
    }

    private boolean isWhisperCppModel(File modelFile) {
        String name = modelFile.getName().toLowerCase(Locale.US);
        return name.endsWith(".bin") || name.endsWith(".gguf");
    }

    private static synchronized boolean loadNativeLibrary() {
        if (nativeLoadAttempted) {
            return nativeLibraryLoaded;
        }
        nativeLoadAttempted = true;
        try {
            System.loadLibrary(NATIVE_LIBRARY);
            nativeLibraryLoaded = true;
        } catch (UnsatisfiedLinkError ignored) {
            nativeLibraryLoaded = false;
        }
        return nativeLibraryLoaded;
    }

    private native String nativeTranscribe(String modelPath, String audioPath, String language, int threadCount);

    private native String nativeGetLastDetectedLanguage();

    private native void nativeReleaseModel();

    public static final class TranscriptionResult {
        public final String text;
        public final String detectedLanguage;

        TranscriptionResult(String text, String detectedLanguage) {
            this.text = text == null ? "" : text;
            this.detectedLanguage = detectedLanguage == null ? "" : detectedLanguage;
        }
    }
}
