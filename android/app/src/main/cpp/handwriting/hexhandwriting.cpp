// JNI runtime for the offline Chinese handwriting recognizer (Labs › Keyboard › Handwriting input).
// Model: Ismantic/Handwritten (Apache-2.0), NCNN INT8, single-character GB2312 level-1 (3755 classes).
// Preprocessing: src/cpp/preprocess.c from the same project, shared with its Python demo so the
// model sees the same 64x64 normalized image. Adapted from Handwritten's hccr_jni.cc.
#include <jni.h>
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <sys/auxv.h>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <memory>
#include <numeric>
#include <vector>

#include "datareader.h"
#include "net.h"
#include "preprocess.h"

// ncnn's cpu.cpp reads getauxval through dlopen("libc.so") + dlsym. A keyboard process's native
// libraries must not import dlopen (check-imports.cmake), and getauxval is already a libc call:
// resolve it directly here instead of loading libc again.
extern "C" {
void* dlopen(const char*, int) { return reinterpret_cast<void*>(1); }
void* dlsym(void*, const char* symbol) {
    if (symbol && std::strcmp(symbol, "getauxval") == 0) return reinterpret_cast<void*>(&getauxval);
    return nullptr;
}
int dlclose(void*) { return 0; }
char* dlerror() { return nullptr; }
}

namespace {
struct Session {
    ncnn::Net net;
    std::vector<unsigned char> model_bytes;
};

std::vector<unsigned char> read_asset(AAssetManager* manager, const char* name) {
    if (!manager || !name) return {};
    AAsset* asset = AAssetManager_open(manager, name, AASSET_MODE_BUFFER);
    if (!asset) return {};
    const auto length = static_cast<size_t>(AAsset_getLength64(asset));
    if (length == 0) {
        AAsset_close(asset);
        return {};
    }
    std::vector<unsigned char> bytes(length);
    const int got = AAsset_read(asset, bytes.data(), length);
    AAsset_close(asset);
    return got == static_cast<int>(length) ? bytes : std::vector<unsigned char>();
}
}  // namespace

extern "C" {
JNIEXPORT jlong JNICALL
Java_ly_anoma_hex_handwriting_HandwritingNative_nativeLoad(
        JNIEnv* env, jclass, jobject assets, jstring param, jstring bin) {
    AAssetManager* manager = AAssetManager_fromJava(env, assets);
    if (!manager || !param || !bin) return 0;
    auto session = std::make_unique<Session>();
    session->net.opt.use_vulkan_compute = false;
    session->net.opt.num_threads = 4;
    const char* p = env->GetStringUTFChars(param, nullptr);
    if (!p) return 0;
    std::vector<unsigned char> param_bytes = read_asset(manager, p);
    env->ReleaseStringUTFChars(param, p);
    if (param_bytes.empty()) return 0;
    const unsigned char* param_memory = param_bytes.data();
    ncnn::DataReaderFromMemory param_reader(param_memory);
    if (session->net.load_param(param_reader) != 0) return 0;
    const char* b = env->GetStringUTFChars(bin, nullptr);
    if (!b) return 0;
    session->model_bytes = read_asset(manager, b);
    env->ReleaseStringUTFChars(bin, b);
    if (session->model_bytes.empty()) return 0;
    const unsigned char* bin_memory = session->model_bytes.data();
    ncnn::DataReaderFromMemory bin_reader(bin_memory);
    if (session->net.load_model(bin_reader) != 0) return 0;
    return reinterpret_cast<jlong>(session.release());
}

JNIEXPORT jint JNICALL
Java_ly_anoma_hex_handwriting_HandwritingNative_nativeRecognize(
        JNIEnv* env, jclass, jlong handle, jbyteArray gray, jint width, jint height, jint requested,
        jintArray out_indices, jfloatArray out_probabilities) {
    auto* session = reinterpret_cast<Session*>(handle);
    if (!session || width <= 0 || height <= 0 || requested <= 0) return 0;
    if (!gray || !out_indices || !out_probabilities) return 0;
    const jsize pixels = env->GetArrayLength(gray);
    if (pixels != static_cast<jsize>(static_cast<long long>(width) * height)) return 0;
    if (env->GetArrayLength(out_indices) < requested || env->GetArrayLength(out_probabilities) < requested) return 0;

    std::vector<unsigned char> pixels_bytes(static_cast<size_t>(pixels));
    env->GetByteArrayRegion(gray, 0, pixels, reinterpret_cast<jbyte*>(pixels_bytes.data()));
    float input[HCCR_CANVAS_SIZE * HCCR_CANVAS_SIZE];
    if (!hccr_preprocess(pixels_bytes.data(), width, height, input)) return 0;

    ncnn::Mat in(HCCR_CANVAS_SIZE, HCCR_CANVAS_SIZE, 1);
    std::memcpy(in.channel(0).data, input, sizeof(input));
    ncnn::Extractor extractor = session->net.create_extractor();
    if (extractor.input("in0", in) != 0) return 0;
    ncnn::Mat out;
    if (extractor.extract("out0", out) != 0 || out.w <= 0) return 0;
    const int count = out.w;
    const float* logits = out;
    float maximum = logits[0];
    for (int i = 1; i < count; ++i) maximum = std::max(maximum, logits[i]);
    std::vector<float> probabilities(static_cast<size_t>(count));
    float total = 0;
    for (int i = 0; i < count; ++i) {
        probabilities[static_cast<size_t>(i)] = std::exp(logits[i] - maximum);
        total += probabilities[static_cast<size_t>(i)];
    }
    if (total <= 0) return 0;
    for (float& value : probabilities) value /= total;
    const int k = std::min(static_cast<int>(requested), count);
    std::vector<int> indices(static_cast<size_t>(count));
    std::iota(indices.begin(), indices.end(), 0);
    std::partial_sort(indices.begin(), indices.begin() + k, indices.end(),
        [&probabilities](int a, int b) {
            return probabilities[static_cast<size_t>(a)] > probabilities[static_cast<size_t>(b)];
        });
    std::vector<jint> result_indices(static_cast<size_t>(k));
    std::vector<jfloat> result_probabilities(static_cast<size_t>(k));
    for (int i = 0; i < k; ++i) {
        result_indices[static_cast<size_t>(i)] = indices[static_cast<size_t>(i)];
        result_probabilities[static_cast<size_t>(i)] = probabilities[static_cast<size_t>(indices[static_cast<size_t>(i)])];
    }
    env->SetIntArrayRegion(out_indices, 0, k, result_indices.data());
    env->SetFloatArrayRegion(out_probabilities, 0, k, result_probabilities.data());
    return k;
}

JNIEXPORT void JNICALL
Java_ly_anoma_hex_handwriting_HandwritingNative_nativeRelease(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<Session*>(handle);
}
}  // extern "C"
