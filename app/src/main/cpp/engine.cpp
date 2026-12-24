#include <jni.h>
#include "krita/KoIntegerMaths.h"

extern "C" JNIEXPORT jint JNICALL
Java_app_painter_engine_NativeEngine_maskAlpha(JNIEnv *, jobject, jint mask, jint opacity) {
    if (mask < 0 || mask > 255 || opacity < 0 || opacity > 255) return -1;
    return UINT8_MULT(mask, opacity);
}
