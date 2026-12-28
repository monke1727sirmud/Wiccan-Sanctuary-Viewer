#include <jni.h>

#include <cstdint>
#include <string>
#include <vector>

#include "wiccan_core.h"

namespace {

jstring toJavaString(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}

std::string fromJavaString(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return "";
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return "";
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

std::vector<std::uint8_t> fromJavaBytes(JNIEnv* env, jbyteArray value) {
    std::vector<std::uint8_t> result;
    if (value == nullptr) {
        return result;
    }
    const jsize length = env->GetArrayLength(value);
    if (length <= 0) {
        return result;
    }
    result.resize(static_cast<std::size_t>(length));
    env->GetByteArrayRegion(value, 0, length,
                            reinterpret_cast<jbyte*>(result.data()));
    return result;
}

jbyteArray toJavaBytes(JNIEnv* env, const std::vector<std::uint8_t>& value) {
    const jsize length = static_cast<jsize>(value.size());
    jbyteArray result = env->NewByteArray(length);
    if (result != nullptr && length > 0) {
        env->SetByteArrayRegion(result, 0, length,
                                reinterpret_cast<const jbyte*>(value.data()));
    }
    return result;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_wiccansanctuary_viewer_core_NativeCore_nativeVersion(JNIEnv* env, jobject /* thiz */) {
    return toJavaString(env, wiccan::coreVersion());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_wiccansanctuary_viewer_core_NativeCore_nativeCheckShader(JNIEnv* env, jobject /* thiz */,
                                                                  jstring source) {
    return toJavaString(env, wiccan::checkShaderSource(fromJavaString(env, source)));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_wiccansanctuary_viewer_core_NativeCore_nativeZerocodeEncode(JNIEnv* env,
                                                                     jobject /* thiz */,
                                                                     jbyteArray data) {
    return toJavaBytes(env, wiccan::zerocodeEncode(fromJavaBytes(env, data)));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_wiccansanctuary_viewer_core_NativeCore_nativeZerocodeDecode(JNIEnv* env,
                                                                     jobject /* thiz */,
                                                                     jbyteArray data) {
    const auto decoded = wiccan::zerocodeDecode(fromJavaBytes(env, data));
    if (!decoded.has_value()) {
        return nullptr;
    }
    return toJavaBytes(env, *decoded);
}
