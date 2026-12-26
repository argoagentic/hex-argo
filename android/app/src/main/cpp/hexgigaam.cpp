#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <new>
#include <string>
#include <vector>

#include "transcribe.h"

// GigaAM v4 Russian dictation through transcribe.cpp, in libhexenglish.so alongside Parakeet.
// Loads only the file ModelStore verified; runs on the CPU only.

static std::atomic<jlong> abandoned{0};
static std::atomic<int> failure{TRANSCRIBE_OK};

extern "C" JNIEXPORT jlong JNICALL
Java_com_argoagentic_hex_speech_Gigaam_load(JNIEnv *env, jobject, jstring file, jint threads) {
    try {
        static const bool quiet = [] { transcribe_log_set([](transcribe_log_level, const char *, void *) {}, nullptr); return true; }();
        (void) quiet;
        const char *path = env->GetStringUTFChars(file, nullptr);
        if (!path) { failure.store(TRANSCRIBE_ERR_OOM); return 0; }
        transcribe_model_load_params load;
        transcribe_model_load_params_init(&load);
        load.backend = TRANSCRIBE_BACKEND_CPU;
        transcribe_session_params options;
        transcribe_session_params_init(&options);
        options.n_threads = std::clamp<int>(threads, 1, 4);
        transcribe_session *session = nullptr;
        transcribe_status status = TRANSCRIBE_ERR_OOM;
        try {
            status = transcribe_open(path, &load, &options, &session);
        } catch (const std::bad_alloc &) {
            env->ReleaseStringUTFChars(file, path);
            failure.store(TRANSCRIBE_ERR_OOM);
            return 0;
        } catch (...) {
            env->ReleaseStringUTFChars(file, path);
            failure.store(-1);
            return 0;
        }
        env->ReleaseStringUTFChars(file, path);
        failure.store(status);
        return status == TRANSCRIBE_OK ? reinterpret_cast<jlong>(session) : 0;
    } catch (const std::bad_alloc &) {
        failure.store(TRANSCRIBE_ERR_OOM);
        return 0;
    } catch (...) {
        failure.store(-1);
        return 0;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_argoagentic_hex_speech_Gigaam_outOfMemory(JNIEnv *, jobject) { return failure.load() == TRANSCRIBE_ERR_OOM; }

extern "C" JNIEXPORT void JNICALL
Java_com_argoagentic_hex_speech_Gigaam_free(JNIEnv *, jobject, jlong handle) {
    try { transcribe_close(reinterpret_cast<transcribe_session *>(handle)); } catch (...) {}
}

extern "C" JNIEXPORT void JNICALL
Java_com_argoagentic_hex_speech_Gigaam_abort(JNIEnv *, jobject, jlong job) { abandoned.store(job); }

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_argoagentic_hex_speech_Gigaam_decode(JNIEnv *env, jobject, jlong handle, jshortArray samples, jint count, jlong job) {
    try {
        auto session = reinterpret_cast<transcribe_session *>(handle);
        if (!session || !samples || count < 1 || count > env->GetArrayLength(samples)) return nullptr;
        std::vector<float> pcm(count);
        jshort page[2048];
        for (int i = 0; i < count; i += 2048) {
            const int n = std::min(2048, count - i);
            env->GetShortArrayRegion(samples, i, n, page);
            if (env->ExceptionCheck()) return nullptr;
            for (int j = 0; j < n; ++j) pcm[i + j] = page[j] / 32768.0f;
        }
        transcribe_run_params params;
        transcribe_run_params_init(&params);
        params.timestamps = TRANSCRIBE_TIMESTAMPS_NONE;
        struct AbortGuard {
            transcribe_session *s;
            ~AbortGuard() { transcribe_set_abort_callback(s, nullptr, nullptr); }
        } clear_abort{session};
        transcribe_set_abort_callback(session, [](void *mine) { return abandoned.load() == *static_cast<const jlong *>(mine); }, &job);
#ifndef NDEBUG
        const auto started = std::chrono::steady_clock::now();
#endif
        const transcribe_status status = transcribe_run(session, pcm.data(), count, &params);
#ifndef NDEBUG
        const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - started).count();
        __android_log_print(ANDROID_LOG_DEBUG, "HexSpeech", "gigaam %s in %lld ms, %d samples",
                            status == TRANSCRIBE_OK ? "complete" : status == TRANSCRIBE_ERR_ABORTED ? "abandoned" : "failed",
                            static_cast<long long>(ms), count);
#endif
        if (status != TRANSCRIBE_OK) return nullptr;
        const char *text = transcribe_full_text(session);
        if (!text) return nullptr;
        std::string bytes(text);
        for (char &ch : bytes) if (ch == '\n' || ch == '\r') ch = ' ';
        auto result = env->NewByteArray(static_cast<jsize>(bytes.size()));
        if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(bytes.size()), reinterpret_cast<const jbyte *>(bytes.data()));
        return result;
    } catch (...) {
        return nullptr;
    }
}
