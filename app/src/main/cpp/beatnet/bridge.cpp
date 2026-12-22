// SPDX-License-Identifier: AGPL-3.0-or-later
#include "beatnet.h"
#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <mutex>
#include <stdexcept>

namespace {
std::mutex gModelMutex;
std::vector<uint16_t> gPackedWeights;
std::shared_ptr<const beatnet::Model> gCachedModel;

struct WindowScratch {
    std::vector<float> featuresIn;
    std::vector<float> signals;
    std::vector<float> mono;
    std::vector<uint16_t> packed;

    WindowScratch()
        : featuresIn(beatnet::frames * beatnet::features),
          signals(beatnet::frames * beatnet::planes),
          mono(beatnet::samples) {}
};

std::shared_ptr<const beatnet::Model> loadOrCacheModel(const std::vector<uint16_t>& nextPacked) {
    {
        std::lock_guard<std::mutex> lock(gModelMutex);
        if (gCachedModel && gPackedWeights == nextPacked) return gCachedModel;
    }
    auto built = beatnet::unpack(nextPacked.data());
    std::lock_guard<std::mutex> lock(gModelMutex);
    if (!gCachedModel || gPackedWeights != nextPacked) {
        gPackedWeights = nextPacked;
        gCachedModel = built;
    }
    return gCachedModel;
}
} // namespace

// No GetPrimitiveArrayCritical across inference. No persistent native handles,
// background threads, or player references. Cancellation is checked between windows.
extern "C" JNIEXPORT void JNICALL
Java_org_feoearth_coda_BeatNetNative_prepare(JNIEnv* env, jobject, jbyteArray packed) {
    using namespace beatnet;
    try {
        if (!packed || env->GetArrayLength(packed) != 2 * weights) {
            throw std::invalid_argument("BeatNet weights shape mismatch");
        }
        std::vector<uint16_t> raw(weights);
        env->GetByteArrayRegion(packed, 0, 2 * weights, reinterpret_cast<jbyte*>(raw.data()));
        if (env->ExceptionCheck()) return;
        loadOrCacheModel(raw);
    } catch (const std::exception& e) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.what());
    }
}

extern "C" JNIEXPORT void JNICALL
Java_org_feoearth_coda_BeatNetNative_window(JNIEnv* env, jobject, jbyteArray packed,
                                            jfloatArray pcm, jfloatArray result) {
    using namespace beatnet;
    try {
        if (!pcm || !result || env->GetArrayLength(pcm) != samples ||
            env->GetArrayLength(result) != planes * frames + 5)
            throw std::invalid_argument("BeatNet shape mismatch");
        const jsize packedLen = packed ? env->GetArrayLength(packed) : 0;
        if (packedLen != 0 && packedLen != 2 * weights) {
            throw std::invalid_argument("BeatNet shape mismatch");
        }

        thread_local WindowScratch scratch;
        std::shared_ptr<const Model> model;
        if (packedLen == 0) {
            std::lock_guard<std::mutex> lock(gModelMutex);
            model = gCachedModel;
            if (!model) throw std::invalid_argument("BeatNet weights not prepared");
        } else {
            if (scratch.packed.size() != weights) scratch.packed.resize(weights);
            env->GetByteArrayRegion(packed, 0, 2 * weights, reinterpret_cast<jbyte*>(scratch.packed.data()));
            if (env->ExceptionCheck()) return;
            model = loadOrCacheModel(scratch.packed);
        }

        env->GetFloatArrayRegion(pcm, 0, samples, scratch.mono.data());
        if (env->ExceptionCheck()) return;
        extract(scratch.mono.data(), scratch.featuresIn.data(), scratch.signals.data());
        predict(*model, scratch.featuresIn.data(),
                scratch.signals.data() + 6 * frames, scratch.signals.data() + 7 * frames);

        // MeloX BeatNetFeatureStatistics. Return five scalars instead of copying
        // 435,200 features into the managed heap just to compute these diagnostics.
        double sum = 0;
        int finite = 0, nonzero = 0;
        float maximum = 0;
        for (float value : scratch.featuresIn) {
            if (!std::isfinite(value)) continue;
            maximum = std::max(maximum, value);
            sum += value;
            ++finite;
            if (std::abs(value) > .000001f) ++nonzero;
        }
        const float stats[] = { maximum, finite ? float(sum / finite) : 0,
                                float(nonzero), float(finite), float(scratch.featuresIn.size()) };
        env->SetFloatArrayRegion(result, 0, frames * planes, scratch.signals.data());
        if (!env->ExceptionCheck()) env->SetFloatArrayRegion(result, frames * planes, 5, stats);
    } catch (const std::exception& e) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.what());
    }
}
