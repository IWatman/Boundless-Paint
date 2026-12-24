#include <jni.h>
#include <cmath>
#include "krita/KoIntegerMaths.h"

extern "C" JNIEXPORT jint JNICALL
Java_app_painter_engine_NativeEngine_maskAlpha(JNIEnv *, jobject, jint mask, jint opacity) {
    if (mask < 0 || mask > 255 || opacity < 0 || opacity > 255) return -1;
    return UINT8_MULT(mask, opacity);
}

// Tile storage is premultiplied RGBA, matching MaskKernel's analytic OVER path.
extern "C" JNIEXPORT jboolean JNICALL
Java_app_painter_engine_NativeEngine_stamp(
    JNIEnv *env, jobject, jfloatArray pixels,
    jint x0, jint y0, jint x1, jint y1,
    jfloat centerX, jfloat centerY, jfloat radius, jfloat inner,
    jfloat peak, jfloat opacity, jfloat red, jfloat green, jfloat blue,
    jbyteArray texture, jint mix) {
    constexpr int size = 256;
    if (!pixels || env->GetArrayLength(pixels) != size * size * 4 ||
        x0 < 0 || y0 < 0 || x1 >= size || y1 >= size || x0 > x1 || y0 > y1 ||
        !std::isfinite(centerX) || !std::isfinite(centerY) ||
        !std::isfinite(radius) || radius < 0.5f ||
        !std::isfinite(inner) || inner < 0.f || inner > radius - 0.5f ||
        !std::isfinite(peak) || peak < 0.f || peak > 1.f ||
        !std::isfinite(opacity) || opacity < 0.f || opacity > 1.f ||
        !std::isfinite(red) || red < 0.f || red > 1.f ||
        !std::isfinite(green) || green < 0.f || green > 1.f ||
        !std::isfinite(blue) || blue < 0.f || blue > 1.f || mix < 0 || mix > 255 ||
        (texture && env->GetArrayLength(texture) != size * size)) return JNI_FALSE;
    const float outer = radius + 0.5f;
    const float outer2 = outer * outer;
    const float inner2 = inner * inner;
    const float band = outer - inner;
    if (!std::isfinite(outer2) || !std::isfinite(inner2) || band <= 0.f) return JNI_FALSE;

    jbyte *grain = texture ? env->GetByteArrayElements(texture, nullptr) : nullptr;
    if (texture && !grain) return JNI_FALSE;
    jfloat *data = env->GetFloatArrayElements(pixels, nullptr);
    if (!data) {
        if (grain) env->ReleaseByteArrayElements(texture, grain, JNI_ABORT);
        return JNI_FALSE;
    }
    if (mix > 0) {
        const int center = (128 * size + 128) * 4;
        if (data[center + 3] != 1.f ||
            !std::isfinite(data[center]) || data[center] < 0.f || data[center] > 1.f ||
            !std::isfinite(data[center + 1]) || data[center + 1] < 0.f || data[center + 1] > 1.f ||
            !std::isfinite(data[center + 2]) || data[center + 2] < 0.f || data[center + 2] > 1.f) {
            env->ReleaseFloatArrayElements(pixels, data, JNI_ABORT);
            if (grain) env->ReleaseByteArrayElements(texture, grain, JNI_ABORT);
            return JNI_FALSE;
        }
        // Alpha is one, so premultiplied and unpremultiplied center RGB coincide.
        const auto byte = [](float value) { return static_cast<uint>(value * 255.f + 0.5f); };
        red = static_cast<float>(UINT8_BLEND(byte(data[center]), byte(red), mix)) / 255.f;
        green = static_cast<float>(UINT8_BLEND(byte(data[center + 1]), byte(green), mix)) / 255.f;
        blue = static_cast<float>(UINT8_BLEND(byte(data[center + 2]), byte(blue), mix)) / 255.f;
    }
    for (int y = y0; y <= y1; ++y) {
        const float dy = static_cast<float>(y) + 0.5f - centerY;
        const float dy2 = dy * dy;
        if (dy2 >= outer2) continue;
        for (int x = x0; x <= x1; ++x) {
            const float dx = static_cast<float>(x) + 0.5f - centerX;
            const float d2 = dx * dx + dy2;
            if (d2 >= outer2) continue;
            float coverage = 1.f;
            if (d2 > inner2) {
                const float t = (std::sqrt(d2) - inner) / band;
                coverage = 1.f - t * t * (3.f - 2.f * t);
            }
            if (coverage <= 0.f) continue;
            float k = coverage * peak;
            if (grain) k *= static_cast<float>(UINT8_MULT(255u,
                static_cast<unsigned char>(grain[y * size + x]))) / 255.f;
            const int i = (y * size + x) * 4;
            if (opacity >= 1.f) {
                const float inv = 1.f - k;
                data[i] = red * k + data[i] * inv;
                data[i + 1] = green * k + data[i + 1] * inv;
                data[i + 2] = blue * k + data[i + 2] * inv;
                data[i + 3] = k + data[i + 3] * inv;
            } else {
                const float a = data[i + 3];
                if (a >= opacity) continue;
                data[i] = data[i] + (red * opacity - data[i]) * k;
                data[i + 1] = data[i + 1] + (green * opacity - data[i + 1]) * k;
                data[i + 2] = data[i + 2] + (blue * opacity - data[i + 2]) * k;
                data[i + 3] = a + (opacity - a) * k;
            }
        }
    }
    env->ReleaseFloatArrayElements(pixels, data, 0);
    if (grain) env->ReleaseByteArrayElements(texture, grain, JNI_ABORT);
    return JNI_TRUE;
}

// KRA merged images carry straight ARGB at the Bitmap boundary. Keep 16-bit precision
// when converting to the editor's premultiplied tiles, including very low alpha.
extern "C" JNIEXPORT jboolean JNICALL
Java_app_painter_engine_NativeEngine_premultiplyRow(
    JNIEnv *env, jobject, jintArray argb, jfloatArray rgba) {
    if (!argb || !rgba) return JNI_FALSE;
    const int width = env->GetArrayLength(argb);
    if (width <= 0 || width > 16384 || env->GetArrayLength(rgba) != width * 4) return JNI_FALSE;
    jint *src = env->GetIntArrayElements(argb, nullptr);
    if (!src) return JNI_FALSE;
    jfloat *dst = env->GetFloatArrayElements(rgba, nullptr);
    if (!dst) {
        env->ReleaseIntArrayElements(argb, src, JNI_ABORT);
        return JNI_FALSE;
    }
    for (int x = 0; x < width; ++x) {
        const unsigned int c = static_cast<unsigned int>(src[x]);
        const unsigned int alpha = UINT8_TO_UINT16(c >> 24);
        for (int i = 0; i < 3; ++i) {
            const unsigned int channel = UINT8_TO_UINT16((c >> (16 - 8 * i)) & 255u);
            dst[4 * x + i] = UINT16_MULT(channel, alpha) / 65535.f;
        }
        dst[4 * x + 3] = alpha / 65535.f;
    }
    env->ReleaseFloatArrayElements(rgba, dst, 0);
    env->ReleaseIntArrayElements(argb, src, JNI_ABORT);
    return JNI_TRUE;
}
