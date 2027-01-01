#include "file_inference.h"
#include "tinyasr.h"

#include <jni.h>
#include <array>
#include <memory>
#include <string_view>
#include <string>
#include <vector>

namespace {
std::string utf_chars(JNIEnv* env, jstring value) {
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string copy(chars);
    env->ReleaseStringUTFChars(value, chars);
    return copy;
}

jbyteArray utf8_bytes(JNIEnv* env, std::string_view text) {
    auto result = env->NewByteArray(static_cast<jsize>(text.size()));
    if (result && !text.empty()) {
        env->SetByteArrayRegion(result, 0, static_cast<jsize>(text.size()),
                                reinterpret_cast<const jbyte*>(text.data()));
    }
    return result;
}

struct LiveSession {
    std::unique_ptr<tinyasr_models, decltype(&tinyasr_free)> model{nullptr, tinyasr_free};
    std::unique_ptr<tinyasr_session, decltype(&tinyasr_session_free)> session{nullptr, tinyasr_session_free};
    uint32_t beam = 4;

    bool reset() {
        session.reset();
        std::array<char, 512> detail{};
        session.reset(tinyasr_session_new(model.get(), "en", nullptr, beam, 0,
                                          detail.data(), detail.size()));
        return session != nullptr;
    }
};

constexpr jsize kMaxLiveChunk = 4096;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_pocketflow_dictation_TinyAsr_transcribeNative(JNIEnv* env, jobject,
                                                      jstring model, jstring vad,
                                                      jfloatArray audio) {
    const auto model_path = utf_chars(env, model);
    if (env->ExceptionCheck()) return nullptr;
    const auto vad_path = utf_chars(env, vad);
    if (env->ExceptionCheck()) return nullptr;

    const auto count = env->GetArrayLength(audio);
    if (count <= 0 || count > kMaxAudioSamples) {
        env->ThrowNew(env->FindClass("java/io/IOException"), "Invalid audio length.");
        return nullptr;
    }
    std::vector<float> pcm(count);
    env->GetFloatArrayRegion(audio, 0, count, pcm.data());
    if (env->ExceptionCheck()) return nullptr;

    std::string batches;
    std::string detail;
    if (!transcribe_file(model_path.c_str(), vad_path.c_str(), pcm.data(), pcm.size(), batches, detail)) {
        // Use an ASCII message at the Java boundary. The host tool can report upstream details.
        env->ThrowNew(env->FindClass("java/io/IOException"),
                      "TinyASR could not load the model files. Re-import the official files and try again.");
        return nullptr;
    }
    return utf8_bytes(env, batches);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_pocketflow_dictation_TinyAsr_openLiveNative(JNIEnv* env, jobject, jstring model, jstring vad, jint threads, jint beam) {
    if ((threads != 1 && threads != 2) || (beam != 1 && beam != 4)) {
        env->ThrowNew(env->FindClass("java/io/IOException"), "Unsupported TinyASR settings.");
        return 0;
    }
    const auto model_path = utf_chars(env, model);
    if (env->ExceptionCheck()) return 0;
    const auto vad_path = utf_chars(env, vad);
    if (env->ExceptionCheck()) return 0;
    if (tinyasr_version() != kTinyAsrApi) {
        env->ThrowNew(env->FindClass("java/io/IOException"), "Incompatible TinyASR runtime.");
        return 0;
    }
    auto live = std::make_unique<LiveSession>();
    std::array<char, 512> detail{};
    live->model.reset(tinyasr_load_file(model_path.c_str(), vad_path.c_str(), detail.data(), detail.size()));
    live->beam = static_cast<uint32_t>(beam);
    if (live->model) tinyasr_set_threads(live->model.get(), static_cast<uint32_t>(threads));
    if (!live->model || !live->reset()) {
        env->ThrowNew(env->FindClass("java/io/IOException"),
                      "TinyASR could not start. Re-import the official model files and try again.");
        return 0;
    }
    return reinterpret_cast<jlong>(live.release());
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_pocketflow_dictation_TinyAsr_pushLiveNative(JNIEnv* env, jobject, jlong handle, jshortArray audio) {
    const auto count = env->GetArrayLength(audio);
    if (count <= 0 || count > kMaxLiveChunk) {
        env->ThrowNew(env->FindClass("java/io/IOException"), "Invalid microphone audio chunk.");
        return nullptr;
    }
    std::array<jshort, kMaxLiveChunk> pcm;
    env->GetShortArrayRegion(audio, 0, count, pcm.data());
    if (env->ExceptionCheck()) return nullptr;
    std::array<float, kMaxLiveChunk> samples;
    for (jsize i = 0; i < count; ++i) samples[i] = pcm[i] / 32768.0f;
    auto* live = reinterpret_cast<LiveSession*>(handle);
    const char* events = tinyasr_session_push(live->session.get(), samples.data(), count);
    return utf8_bytes(env, events ? events : "[]");
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_pocketflow_dictation_TinyAsr_finishLiveNative(JNIEnv* env, jobject, jlong handle) {
    auto* live = reinterpret_cast<LiveSession*>(handle);
    const char* events = tinyasr_session_finish(live->session.get());
    return utf8_bytes(env, events ? events : "[]");
}

extern "C" JNIEXPORT void JNICALL
Java_com_pocketflow_dictation_TinyAsr_resetLiveNative(JNIEnv* env, jobject, jlong handle) {
    auto* live = reinterpret_cast<LiveSession*>(handle);
    if (!live->reset()) {
        env->ThrowNew(env->FindClass("java/io/IOException"), "Could not reset the TinyASR session.");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_pocketflow_dictation_TinyAsr_closeLiveNative(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<LiveSession*>(handle);
}
