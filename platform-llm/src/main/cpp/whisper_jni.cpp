#include <jni.h>
#include <android/log.h>
#include <time.h>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>
#include <mutex>
#include <algorithm>

#include "whisper.h"

#define TAG "TrezerWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

std::mutex  g_mutex;
whisper_context* g_ctx = nullptr;
std::string g_model_path;
int g_threads = 0;

static bool g_flash_attn = true;
static int g_min_audio_ctx = 256;
static int g_max_audio_ctx = 1500;
static int g_audio_ctx_pad = 24;
static int g_max_tokens_cap = 384;
static int g_best_of = 1;
static float g_temp_inc = 0.2f;
static float g_last_enc_ms = 0.0f;
static int g_last_audio_ctx = 0;
const int kOverrideThreads = 0;
const int kSampleRate = 16000;


void secureZeroFloatVec(std::vector<float>& v) {
    if (!v.empty()) {
        volatile float* p = v.data();
        for (size_t i = 0; i < v.size(); ++i) p[i] = 0.0f;
    }
    v.clear();
    v.shrink_to_fit();
}

void secureZeroString(std::string& s) {
    if (!s.empty()) {
        volatile char* p = &s[0];
        for (size_t i = 0; i < s.size(); ++i) p[i] = '\0';
    }
    s.clear();
    s.shrink_to_fit();
}

long readFreqMhz() {
    long mx = 0;
    for (int i = 0; i < 8; ++i) {
        char b[96]; std::snprintf(b, sizeof(b), "/sys/devices/system/cpu/cpu%d/cpufreq/scaling_cur_freq", i);
        if (FILE* f = std::fopen(b, "r")) { long v = 0; if (std::fscanf(f, "%ld", &v) == 1 && v > mx) mx = v; std::fclose(f); }
    }
    return mx / 1000;
}

long long nowMs() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long) ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
}

int detectBigCores() {
    const int maxCpu = 8;
    long freq[maxCpu] = {0};
    long fmax = 0;
    for (int i = 0; i < maxCpu; ++i) {
        char path[128];
        std::snprintf(path, sizeof(path),
                      "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
        FILE* f = std::fopen(path, "r");
        if (!f) continue;
        long v = 0;
        if (std::fscanf(f, "%ld", &v) == 1 && v > 0) {
            freq[i] = v;
            if (v > fmax) fmax = v;
        }
        std::fclose(f);
    }
    if (fmax <= 0) return 2;
    int big = 0;
    for (int i = 0; i < maxCpu; ++i) {
        if (freq[i] > 0 && freq[i] * 10 >= fmax * 7) ++big;
    }
    if (big < 1) big = 1;
    if (big > 4) big = 4;
    if (kOverrideThreads > 0) return kOverrideThreads;
    return big;
}

bool trimSpeech(const std::vector<float>& in, std::vector<float>& out, int marginMs) {
    const int frame = kSampleRate / 50;
    const int n = (int) in.size();
    if (n < frame) return false;

    const int frames = n / frame;
    std::vector<float> rms(frames, 0.0f);
    float maxRms = 0.0f;
    float maxPeak = 0.0f;
    for (int f = 0; f < frames; ++f) {
        const int pos = f * frame;
        double sum = 0.0;
        for (int i = 0; i < frame; ++i) {
            const float a = std::fabs(in[pos + i]);
            if (a > maxPeak) maxPeak = a;
            sum += (double) a * (double) a;
        }
        rms[f] = (float) std::sqrt(sum / frame);
        if (rms[f] > maxRms) maxRms = rms[f];
    }
    if (maxRms < 0.007f || maxPeak < 0.025f) {
        return false;
    }

    const float thr = std::max(0.006f, maxRms * 0.14f);
    int firstFrame = -1, lastFrame = -1, activeFrames = 0;
    for (int f = 0; f < frames; ++f) {
        if (rms[f] >= thr) {
            if (firstFrame < 0) firstFrame = f;
            lastFrame = f;
            ++activeFrames;
        }
    }
    if (firstFrame < 0 || activeFrames < 12) return false;

    const int margin = kSampleRate * marginMs / 1000;
    int s = firstFrame * frame - margin;
    int e = (lastFrame + 1) * frame + margin;
    if (s < 0) s = 0;
    if (e > n) e = n;

    out.assign(in.begin() + s, in.begin() + e);
    return !out.empty();
}

bool ensureContextLocked(const std::string& path, int* err) {
    *err = 0;
    if (g_ctx != nullptr && g_model_path == path) return true;
    if (g_ctx != nullptr) {
        whisper_free(g_ctx);
        g_ctx = nullptr;
        g_model_path.clear();
    }

    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    cp.flash_attn = g_flash_attn;

    const long long t0 = nowMs();
    g_ctx = whisper_init_from_file_with_params(path.c_str(), cp);
    const long long dt = nowMs() - t0;
    if (g_ctx == nullptr) {
        LOGE("whisper_init failed (%lld ms)", dt);
        *err = -2;
        return false;
    }
    g_model_path = path;
    if (g_threads <= 0) g_threads = detectBigCores();
    long modelBytes = 0;
    if (FILE* mf = std::fopen(path.c_str(), "rb")) {
        if (std::fseek(mf, 0, SEEK_END) == 0) modelBytes = std::ftell(mf);
        std::fclose(mf);
    }
    LOGI("whisper ready: init %lld ms, threads=%d", dt, g_threads);
    return true;
}

} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeLoad(
        JNIEnv* env, jclass, jstring jpath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (jpath == nullptr) return -1;
    const char* path = env->GetStringUTFChars(jpath, nullptr);
    if (path == nullptr) return -1;
    std::string p(path);
    env->ReleaseStringUTFChars(jpath, path);

    FILE* f = std::fopen(p.c_str(), "rb");
    if (f == nullptr) {
        LOGE("model not readable");
        return -1;
    }
    std::fclose(f);

    int err = 0;
    if (!ensureContextLocked(p, &err)) return err;
    return 0;
}

extern "C" JNIEXPORT void JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeSetThreads(
        JNIEnv*, jclass, jint threads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (threads >= 1 && threads <= 8) g_threads = threads;
}

extern "C" JNIEXPORT jint JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeThreads(
        JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_threads <= 0) g_threads = detectBigCores();
    return g_threads;
}

extern "C" JNIEXPORT void JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeFree(
        JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx != nullptr) {
        whisper_free(g_ctx);
        g_ctx = nullptr;
        g_model_path.clear();
        LOGI("whisper context freed");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeSetDeviceProfile(
        JNIEnv*, jclass, jint maxCtx, jint threads, jboolean flashAttn, jint bestOf) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_max_audio_ctx = std::max(256, std::min((int) maxCtx, 1500));
    if (threads >= 1 && threads <= 8) g_threads = (int) threads;
    g_flash_attn = (flashAttn == JNI_TRUE);
    g_best_of = std::max(1, std::min((int) bestOf, 4));
}

extern "C" JNIEXPORT void JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeConfigure(
        JNIEnv*, jclass, jint minCtx, jint pad, jint maxTokensCap, jfloat tempInc) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_min_audio_ctx = std::max(64, std::min((int) minCtx, 1500));
    g_audio_ctx_pad = std::max(0, (int) pad);
    g_max_tokens_cap = std::max(16, (int) maxTokensCap);
    g_temp_inc = tempInc;
    LOGI("configure: min_ctx=%d pad=%d max_tokens=%d temp_inc=%.2f",
         g_min_audio_ctx, g_audio_ctx_pad, g_max_tokens_cap, g_temp_inc);
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeLastEncMs(JNIEnv*, jclass) {
    return (jlong) std::llround(g_last_enc_ms);
}

extern "C" JNIEXPORT jint JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeLastAudioCtx(JNIEnv*, jclass) {
    return (jint) g_last_audio_ctx;
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_aegis_vault_whisper_TrezerWhisper_nativeTranscribe(
        JNIEnv* env, jclass, jbyteArray jpcm, jint sampleRate) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx == nullptr) {
        LOGE("nativeTranscribe: context not loaded");
        return env->NewStringUTF("");
    }
    if (sampleRate != kSampleRate) {
        LOGE("nativeTranscribe: expected %d Hz, got %d", kSampleRate, sampleRate);
        return env->NewStringUTF("");
    }

    const jsize nBytes = env->GetArrayLength(jpcm);
    if (nBytes < 2) return env->NewStringUTF("");

    std::vector<float> pcm(nBytes / 2);
    {
        jbyte* b = env->GetByteArrayElements(jpcm, nullptr);
        if (b == nullptr) return env->NewStringUTF("");
        const unsigned char* u = reinterpret_cast<const unsigned char*>(b);
        for (int i = 0; i < nBytes / 2; ++i) {
            const int16_t s = (int16_t) (u[2 * i] | (u[2 * i + 1] << 8));
            pcm[i] = s / 32768.0f;
        }
        env->ReleaseByteArrayElements(jpcm, b, JNI_ABORT);
    }

    const long long t0 = nowMs();

    std::vector<float> speech;
    const bool hasSpeech = trimSpeech(pcm, speech, 150);
    secureZeroFloatVec(pcm);
    if (!hasSpeech) {
        secureZeroFloatVec(speech);
        LOGI("transcribe: no speech (%lld ms)", nowMs() - t0);
        return env->NewStringUTF("");
    }
    const long long tTrim = nowMs();

    const float sec = (float) speech.size() / (float) kSampleRate;
    int audioCtx = std::min(g_max_audio_ctx, std::max(g_min_audio_ctx, (int) std::ceil(sec * 50.0f) + g_audio_ctx_pad));
    const int threads = g_threads > 0 ? g_threads : detectBigCores();

    auto countCp = [](const std::string& u) {
        int c = 0; for (unsigned char ch : u) if ((ch & 0xC0) != 0x80) ++c; return c;
    };
    auto hasRepeat = [](const std::string& u) {
        std::vector<size_t> off;
        for (size_t i = 0; i < u.size(); ++i) if (((unsigned char)u[i] & 0xC0) != 0x80) off.push_back(i);
        const int n = (int) off.size();
        if (n < 72) return false;
        for (int len = 24; len <= n / 3; ++len) {
            for (int i = 0; i + len * 3 <= n; ++i) {
                std::string pat = u.substr(off[i], off[i + len] - off[i]);
                int j = i + len;
                while (j < n && (u[off[j]] == ' ' || u[off[j]] == ',' || u[off[j]] == '.')) ++j;
                bool rep = false;
                if (j + len <= n && u.compare(off[j], off[j + len] - off[j], pat) == 0) {
                    int k = j + len;
                    while (k < n && (u[off[k]] == ' ' || u[off[k]] == ',' || u[off[k]] == '.')) ++k;
                    if (k + len <= n && u.compare(off[k], off[k + len] - off[k], pat) == 0) rep = true;
                }
                secureZeroString(pat);
                if (rep) return true;
            }
        }
        return false;
    };
    auto runOnce = [&](int ctx, std::string& outText, int& nSeg, int& nTok, long long& ms, float& enc, float& dec, float& smp) -> int {
        whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        p.n_threads = threads; p.language = "en"; p.translate = false;
        p.no_context = true; p.no_timestamps = true; p.single_segment = false;
        p.suppress_blank = true; p.suppress_nst = true;
        p.initial_prompt = "English dictation. Text with punctuation: periods, commas, and capital letters.";
        p.temperature = 0.0f; p.temperature_inc = g_temp_inc; p.entropy_thold = 2.2f; p.logprob_thold = -0.85f;
        p.greedy.best_of = g_best_of; p.max_tokens = std::min(g_max_tokens_cap, std::max(16, (int) std::ceil(sec * 8.0f) + 16)); p.no_speech_thold = 0.68f; p.audio_ctx = ctx;
        whisper_reset_timings(g_ctx);
        const long long t1 = nowMs();
        const int rc = whisper_full(g_ctx, p, speech.data(), (int) speech.size());
        ms = nowMs() - t1;
        const whisper_timings* tm = whisper_get_timings(g_ctx);
        enc = tm ? tm->encode_ms : -1.0f; dec = tm ? tm->decode_ms : -1.0f; smp = tm ? tm->sample_ms : -1.0f;
        outText.clear(); nSeg = 0; nTok = 0;
        if (rc == 0) {
            nSeg = whisper_full_n_segments(g_ctx);
            for (int i = 0; i < nSeg; ++i) {
                nTok += whisper_full_n_tokens(g_ctx, i);
                if (const char* s = whisper_full_get_segment_text(g_ctx, i)) outText += s;
            }
            size_t a = outText.find_first_not_of(" \t\n\r");
            outText = (a == std::string::npos) ? "" : outText.substr(a, outText.find_last_not_of(" \t\n\r") - a + 1);
        }
        return rc;
    };

    std::string text; int nSeg = 0, nTok = 0; long long ms = 0; float enc = 0, dec = 0, smp = 0;
    int rc = runOnce(audioCtx, text, nSeg, nTok, ms, enc, dec, smp);
    int cp = countCp(text);
    auto isPhantomHallucination = [](const std::string& t) {
        if (t.empty()) return false;
        return t.find("Thanks for watching") != std::string::npos ||
               t.find("Thank you for watching") != std::string::npos ||
               t.find("Please subscribe") != std::string::npos ||
               t.find("Subtitles by") != std::string::npos ||
               t.find("To be continued") != std::string::npos;
    };
    bool loop = (rc == 0) && ((cp > sec * 32.0f + 48.0f) || hasRepeat(text) || isPhantomHallucination(text));
    LOGI("transcribe: ctx=%d full=%lldms loop=%d rc=%d", audioCtx, ms, loop ? 1 : 0, rc);
    if (loop && audioCtx < 256) {
        rc = runOnce(256, text, nSeg, nTok, ms, enc, dec, smp);
        cp = countCp(text);
        loop = (rc == 0) && ((cp > sec * 24.0f + 32.0f) || hasRepeat(text));
        LOGI("retry_256: full=%lldms loop=%d rc=%d", ms, loop ? 1 : 0, rc);
    }
    secureZeroFloatVec(speech);
    g_last_enc_ms = enc; g_last_audio_ctx = (loop && audioCtx < 256) ? 256 : audioCtx;
    if (loop) { LOGI("loop rejected -> empty"); secureZeroString(text); }
    jstring jres = env->NewStringUTF(text.c_str());
    secureZeroString(text);
    return jres;
}
