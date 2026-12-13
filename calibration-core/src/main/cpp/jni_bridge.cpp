#include <jni.h>

#include "detector.hpp"
#include "solver.hpp"
#include <algorithm>
#include <array>
#include <cstdint>
#include <vector>

namespace {

using namespace patchy;

CardLayout toCardLayout(jint code) {
    switch (code) {
        case 1: return CardLayout::STANDARD;
        case 2: return CardLayout::FLIPPED_1_3;
        default: return CardLayout::AUTO;
    }
}

jint fromCardLayout(CardLayout layout) {
    switch (layout) {
        case CardLayout::STANDARD: return 1;
        case CardLayout::FLIPPED_1_3: return 2;
        default: return 0;
    }
}

jobject buildKotlinResult(JNIEnv* env, const DetectAndSolveOutput& res) {
    jclass resultCls = env->FindClass("ca/bralten/swatchy/calibration/DetectionAndSolveResult");
    jclass profileCls = env->FindClass("ca/bralten/swatchy/calibration/CalibrationProfile");

    jfloatArray cornersArr = env->NewFloatArray(8);
    jfloat cornersBuf[8];
    for (int i = 0; i < 4; ++i) {
        cornersBuf[i * 2 + 0] = static_cast<jfloat>(res.corners[i].x);
        cornersBuf[i * 2 + 1] = static_cast<jfloat>(res.corners[i].y);
    }
    env->SetFloatArrayRegion(cornersArr, 0, 8, cornersBuf);

    jfloatArray sampledArr = env->NewFloatArray(72);
    jfloat sampledBuf[72];
    for (int i = 0; i < 24; ++i) {
        sampledBuf[i * 3 + 0] = static_cast<jfloat>(res.sampledSrgb[i].x);
        sampledBuf[i * 3 + 1] = static_cast<jfloat>(res.sampledSrgb[i].y);
        sampledBuf[i * 3 + 2] = static_cast<jfloat>(res.sampledSrgb[i].z);
    }
    env->SetFloatArrayRegion(sampledArr, 0, 72, sampledBuf);

    jobject profileObj = nullptr;
    if (res.hasProfile) {
        jfloatArray wbArr = env->NewFloatArray(3);
        env->SetFloatArrayRegion(wbArr, 0, 3, res.profile.whiteBalance.data());

        jfloatArray lutArr = env->NewFloatArray(256);
        env->SetFloatArrayRegion(lutArr, 0, 256, res.profile.toneLut.data());

        jfloatArray ccmArr = env->NewFloatArray(9);
        env->SetFloatArrayRegion(ccmArr, 0, 9, res.profile.ccm.data());

        jmethodID profileCtor = env->GetMethodID(
            profileCls,
            "<init>",
            "([F[F[FIFFFF)V"
        );
        profileObj = env->NewObject(
            profileCls,
            profileCtor,
            wbArr,
            lutArr,
            ccmArr,
            fromCardLayout(res.profile.layout),
            static_cast<jfloat>(res.profile.meanDeltaEBefore),
            static_cast<jfloat>(res.profile.meanDeltaEAfter),
            static_cast<jfloat>(res.profile.maxDeltaEAfter),
            static_cast<jfloat>(res.profile.meanDeltaEMatrixOnly)
        );
    }

    jmethodID resultCtor = env->GetMethodID(
        resultCls,
        "<init>",
        "(ZFI[F[FLca/bralten/swatchy/calibration/CalibrationProfile;)V"
    );
    return env->NewObject(
        resultCls,
        resultCtor,
        static_cast<jboolean>(res.detected ? JNI_TRUE : JNI_FALSE),
        static_cast<jfloat>(res.confidence),
        fromCardLayout(res.layout),
        cornersArr,
        sampledArr,
        profileObj
    );
}

CalibrationProfile unpackProfile(
    JNIEnv* env,
    jfloatArray wbArr,
    jfloatArray lutArr,
    jfloatArray ccmArr
) {
    CalibrationProfile p;
    env->GetFloatArrayRegion(wbArr, 0, 3, p.whiteBalance.data());
    env->GetFloatArrayRegion(lutArr, 0, 256, p.toneLut.data());
    env->GetFloatArrayRegion(ccmArr, 0, 9, p.ccm.data());
    return p;
}

} // namespace

extern "C" {

JNIEXPORT jobject JNICALL
Java_ca_bralten_swatchy_calibration_PatchyNative_nativeDetectAndSolve(
    JNIEnv* env,
    jobject /* thiz */,
    jobject rgbaBuffer,
    jint width,
    jint height,
    jint rotationDegrees,
    jint preferredLayoutCode
) {
    const auto* srcPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(rgbaBuffer));
    if (srcPtr == nullptr || width <= 0 || height <= 0) {
        return buildKotlinResult(env, DetectAndSolveOutput{});
    }

    const int rot = ((rotationDegrees % 360) + 360) % 360;
    DetectAndSolveOutput res;
    if (rot == 0) {
        res = detectAndSolveUpright(srcPtr, width, height, toCardLayout(preferredLayoutCode));
    } else {
        std::vector<uint8_t> rotated;
        int rw = 0, rh = 0;
        rotateRgbaClockwise(srcPtr, width, height, rot, rotated, rw, rh);
        res = detectAndSolveUpright(rotated.data(), rw, rh, toCardLayout(preferredLayoutCode));
    }
    return buildKotlinResult(env, res);
}

JNIEXPORT jobject JNICALL
Java_ca_bralten_swatchy_calibration_PatchyNative_nativeSolveWithManualCorners(
    JNIEnv* env,
    jobject /* thiz */,
    jobject rgbaBuffer,
    jint width,
    jint height,
    jint rotationDegrees,
    jfloatArray cornersArr,
    jint preferredLayoutCode
) {
    const auto* srcPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(rgbaBuffer));
    if (srcPtr == nullptr || width <= 0 || height <= 0) {
        return buildKotlinResult(env, DetectAndSolveOutput{});
    }

    jfloat cBuf[8];
    env->GetFloatArrayRegion(cornersArr, 0, 8, cBuf);
    const std::array<Point2d, 4> corners = {{
        {cBuf[0], cBuf[1]},
        {cBuf[2], cBuf[3]},
        {cBuf[4], cBuf[5]},
        {cBuf[6], cBuf[7]}
    }};

    const int rot = ((rotationDegrees % 360) + 360) % 360;
    DetectAndSolveOutput res;
    if (rot == 0) {
        res = solveWithManualCornersUpright(srcPtr, width, height, corners, toCardLayout(preferredLayoutCode));
    } else {
        std::vector<uint8_t> rotated;
        int rw = 0, rh = 0;
        rotateRgbaClockwise(srcPtr, width, height, rot, rotated, rw, rh);
        res = solveWithManualCornersUpright(rotated.data(), rw, rh, corners, toCardLayout(preferredLayoutCode));
    }
    return buildKotlinResult(env, res);
}

JNIEXPORT void JNICALL
Java_ca_bralten_swatchy_calibration_PatchyNative_nativeCorrectRgbaBuffer(
    JNIEnv* env,
    jobject /* thiz */,
    jobject srcRgbaBuffer,
    jobject dstRgbaBuffer,
    jint pixelCount,
    jfloatArray wbArr,
    jfloatArray lutArr,
    jfloatArray ccmArr,
    jboolean applyToneCurve,
    jfloat strength
) {
    const auto* srcPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(srcRgbaBuffer));
    auto* dstPtr = static_cast<uint8_t*>(env->GetDirectBufferAddress(dstRgbaBuffer));
    if (srcPtr == nullptr || dstPtr == nullptr || pixelCount <= 0) return;

    const CalibrationProfile profile = unpackProfile(env, wbArr, lutArr, ccmArr);
    correctRgbaBuffer(srcPtr, dstPtr, pixelCount, profile, applyToneCurve == JNI_TRUE, strength);
}

JNIEXPORT jfloatArray JNICALL
Java_ca_bralten_swatchy_calibration_PatchyNative_nativeAggregateReticleRgba(
    JNIEnv* env,
    jobject /* thiz */,
    jobject rgbaBuffer,
    jint pixelCount
) {
    const auto* ptr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(rgbaBuffer));
    const ReticleAggregate agg = aggregateReticleRgba(ptr, pixelCount);
    jfloatArray out = env->NewFloatArray(4);
    const jfloat buf[4] = {agg.r, agg.g, agg.b, agg.stdDev};
    env->SetFloatArrayRegion(out, 0, 4, buf);
    return out;
}

} // extern "C"
