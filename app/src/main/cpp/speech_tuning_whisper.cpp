#include <jni.h>
#include <android/log.h>

#include <cstdint>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "whisper.h"

namespace {

constexpr const char *LOG_TAG = "SpeechTuningWhisper";

std::mutex g_whisper_mutex;
whisper_context *g_ctx = nullptr;
std::string g_model_path;
std::string g_last_detected_language;

struct WavData {
    int sample_rate = 0;
    int channels = 0;
    int bits_per_sample = 0;
    std::vector<float> pcm;
};

uint16_t read_u16_le(const uint8_t *data) {
    return static_cast<uint16_t>(data[0]) |
           static_cast<uint16_t>(data[1] << 8);
}

uint32_t read_u32_le(const uint8_t *data) {
    return static_cast<uint32_t>(data[0]) |
           (static_cast<uint32_t>(data[1]) << 8) |
           (static_cast<uint32_t>(data[2]) << 16) |
           (static_cast<uint32_t>(data[3]) << 24);
}

bool read_wav_16k_mono(const std::string &path, WavData &out, std::string &error) {
    std::ifstream file(path, std::ios::binary);
    if (!file) {
        error = "无法打开 WAV 文件";
        return false;
    }

    std::vector<uint8_t> bytes((std::istreambuf_iterator<char>(file)),
                               std::istreambuf_iterator<char>());
    if (bytes.size() < 44 || std::memcmp(bytes.data(), "RIFF", 4) != 0 ||
        std::memcmp(bytes.data() + 8, "WAVE", 4) != 0) {
        error = "录音文件不是有效 WAV";
        return false;
    }

    size_t offset = 12;
    const uint8_t *data_ptr = nullptr;
    uint32_t data_size = 0;
    bool found_fmt = false;

    while (offset + 8 <= bytes.size()) {
        const uint8_t *chunk = bytes.data() + offset;
        uint32_t chunk_size = read_u32_le(chunk + 4);
        size_t chunk_data_offset = offset + 8;
        if (chunk_data_offset + chunk_size > bytes.size()) {
            break;
        }

        if (std::memcmp(chunk, "fmt ", 4) == 0) {
            if (chunk_size < 16) {
                error = "WAV fmt chunk 无效";
                return false;
            }
            uint16_t audio_format = read_u16_le(bytes.data() + chunk_data_offset);
            out.channels = read_u16_le(bytes.data() + chunk_data_offset + 2);
            out.sample_rate = static_cast<int>(read_u32_le(bytes.data() + chunk_data_offset + 4));
            out.bits_per_sample = read_u16_le(bytes.data() + chunk_data_offset + 14);
            if (audio_format != 1) {
                error = "只支持 PCM WAV";
                return false;
            }
            found_fmt = true;
        } else if (std::memcmp(chunk, "data", 4) == 0) {
            data_ptr = bytes.data() + chunk_data_offset;
            data_size = chunk_size;
        }

        offset = chunk_data_offset + chunk_size + (chunk_size % 2);
    }

    if (!found_fmt || data_ptr == nullptr || data_size == 0) {
        error = "WAV 缺少 fmt 或 data chunk";
        return false;
    }
    if (out.sample_rate != 16000 || out.channels != 1 || out.bits_per_sample != 16) {
        error = "WAV 必须是 16kHz 单声道 16-bit PCM";
        return false;
    }

    size_t sample_count = data_size / 2;
    out.pcm.resize(sample_count);
    for (size_t i = 0; i < sample_count; ++i) {
        int16_t sample = static_cast<int16_t>(read_u16_le(data_ptr + i * 2));
        out.pcm[i] = static_cast<float>(sample) / 32768.0f;
    }
    return true;
}

jstring throw_illegal_state(JNIEnv *env, const std::string &message) {
    jclass clazz = env->FindClass("java/lang/IllegalStateException");
    if (clazz != nullptr) {
        env->ThrowNew(clazz, message.c_str());
    }
    return nullptr;
}

std::string jstring_to_string(JNIEnv *env, jstring value) {
    if (value == nullptr) {
        return "";
    }
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return "";
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

void release_cached_context_locked() {
    if (g_ctx != nullptr) {
        whisper_free(g_ctx);
        g_ctx = nullptr;
        g_model_path.clear();
        __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "cached model released");
    }
}

whisper_context *get_cached_context_locked(const std::string &model, std::string &error) {
    if (g_ctx != nullptr && g_model_path == model) {
        __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "reuse cached model: %s", model.c_str());
        return g_ctx;
    }

    release_cached_context_locked();

    auto load_start = std::chrono::steady_clock::now();
    whisper_context_params cparams = whisper_context_default_params();
    g_ctx = whisper_init_from_file_with_params(model.c_str(), cparams);
    if (g_ctx == nullptr) {
        error = "Whisper 模型加载失败";
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "model load failed");
        return nullptr;
    }
    g_model_path = model;
    auto load_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - load_start).count();
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "model loaded and cached in %lld ms",
                        static_cast<long long>(load_ms));
    return g_ctx;
}

}  // namespace

extern "C"
JNIEXPORT jstring JNICALL
Java_com_example_speechtuning_LocalWhisperEngine_nativeTranscribe(
        JNIEnv *env,
        jobject,
        jstring model_path,
        jstring audio_path,
        jstring language,
        jint thread_count) {
    std::string model = jstring_to_string(env, model_path);
    std::string audio = jstring_to_string(env, audio_path);
    std::string lang = jstring_to_string(env, language);
    bool auto_language = lang.empty() || lang == "auto";
    int threads = static_cast<int>(thread_count);
    if (threads < 1) {
        threads = 4;
    } else if (threads > 8) {
        threads = 8;
    }
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "nativeTranscribe start model=%s audio=%s language=%s threads=%d",
                        model.c_str(), audio.c_str(), auto_language ? "auto" : lang.c_str(), threads);

    WavData wav;
    std::string error;
    if (!read_wav_16k_mono(audio, wav, error)) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "wav read failed: %s", error.c_str());
        return throw_illegal_state(env, error);
    }
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "wav loaded sample_rate=%d channels=%d bits=%d samples=%zu",
                        wav.sample_rate, wav.channels, wav.bits_per_sample, wav.pcm.size());

    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    std::string load_error;
    whisper_context *ctx = get_cached_context_locked(model, load_error);
    if (ctx == nullptr) {
        return throw_illegal_state(env, load_error);
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.language = auto_language ? nullptr : lang.c_str();
    params.detect_language = false;
    const char *simplified_prompt = "以下是普通话语音的简体中文转写。请使用简体中文，不要使用繁体中文。";
    if (!auto_language && (lang == "zh" || lang == "cn" || lang == "chinese")) {
        params.initial_prompt = simplified_prompt;
    }
    params.n_threads = threads;

    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "whisper_full begin samples=%zu threads=%d prompt=%s",
                        wav.pcm.size(), params.n_threads, params.initial_prompt == nullptr ? "<none>" : params.initial_prompt);
    auto infer_start = std::chrono::steady_clock::now();
    int rc = whisper_full(ctx, params, wav.pcm.data(), static_cast<int>(wav.pcm.size()));
    auto infer_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - infer_start).count();
    if (rc != 0) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "whisper_full failed: %d after %lld ms",
                            rc, static_cast<long long>(infer_ms));
        return throw_illegal_state(env, "Whisper 本地推理失败");
    }
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "whisper_full finished in %lld ms",
                        static_cast<long long>(infer_ms));
    int detected_lang_id = whisper_full_lang_id(ctx);
    const char *detected_lang = whisper_lang_str(detected_lang_id);
    g_last_detected_language = detected_lang == nullptr ? "" : detected_lang;
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "detected language id=%d code=%s",
                        detected_lang_id, detected_lang == nullptr ? "<unknown>" : detected_lang);

    std::ostringstream text;
    int segments = whisper_full_n_segments(ctx);
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "segments=%d", segments);
    for (int i = 0; i < segments; ++i) {
        const char *segment = whisper_full_get_segment_text(ctx, i);
        if (segment != nullptr) {
            text << segment;
        }
    }

    std::string result = text.str();
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "nativeTranscribe done chars=%zu", result.size());
    return env->NewStringUTF(result.c_str());
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_example_speechtuning_LocalWhisperEngine_nativeGetLastDetectedLanguage(
        JNIEnv *env,
        jobject) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    return env->NewStringUTF(g_last_detected_language.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_speechtuning_LocalWhisperEngine_nativeReleaseModel(
        JNIEnv *,
        jobject) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    release_cached_context_locked();
}
