#include "adapter.hpp"
#include <jni.h>
#include <exception>
#include <stdexcept>

namespace {
void fail(JNIEnv* env, const std::exception& error) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
}
}
extern "C" JNIEXPORT jstring JNICALL
Java_net_vash_ft8cbdroid_hamlib_NativeHamlib_version(JNIEnv* env, jobject) {
    try { return env->NewStringUTF(cbcat::version().c_str()); }
    catch (const std::exception& e) { fail(env, e); return nullptr; }
}
extern "C" JNIEXPORT jobjectArray JNICALL
Java_net_vash_ft8cbdroid_hamlib_NativeHamlib_models(JNIEnv* env, jobject) {
    try {
        const auto models = cbcat::catalog();
        jclass cls = env->FindClass("net/vash/ft8cbdroid/core/radio/RadioModel");
        if (!cls) return nullptr;
        jmethodID ctor = env->GetMethodID(cls, "<init>", "(ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;IIIZZZZ)V");
        if (!ctor) return nullptr;
        jobjectArray array = env->NewObjectArray(static_cast<jsize>(models.size()), cls, nullptr);
        if (!array) return nullptr;
        for (size_t i = 0; i < models.size(); ++i) {
            const auto& m = models[i];
            if (env->PushLocalFrame(4) != JNI_OK) return nullptr;
            jstring manufacturer = env->NewStringUTF(m.manufacturer.c_str());
            jstring name = env->NewStringUTF(m.name.c_str());
            jstring status = env->NewStringUTF(m.status.c_str());
            if (env->ExceptionCheck()) { env->PopLocalFrame(nullptr); return nullptr; }
            jobject row = env->NewObject(cls, ctor, m.id, manufacturer, name, status,
                m.port, m.baud_min, m.baud_max, static_cast<jboolean>(m.read_frequency),
                static_cast<jboolean>(m.read_mode), static_cast<jboolean>(m.read_ptt),
                static_cast<jboolean>(cbcat::supports_snapshot(m.id)));
            if (!env->ExceptionCheck()) env->SetObjectArrayElement(array, static_cast<jsize>(i), row);
            env->PopLocalFrame(nullptr);
            if (env->ExceptionCheck()) return nullptr;
        }
        return array;
    } catch (const std::exception& e) { fail(env, e); return nullptr; }
}
extern "C" JNIEXPORT jlongArray JNICALL
Java_net_vash_ft8cbdroid_hamlib_NativeHamlib_dummy(JNIEnv* env, jobject) {
    try {
        const auto result = cbcat::check_dummy();
        const jlong values[] = {result.frequency, result.usb ? 1 : 0, result.ptt_off ? 0 : 1};
        jlongArray array = env->NewLongArray(3);
        if (array) env->SetLongArrayRegion(array, 0, 3, values);
        return array;
    } catch (const std::exception& e) { fail(env, e); return nullptr; }
}

namespace {
// The JVM owns the port. No JNIEnv, reference, or pointer survives this call.
struct JavaWire final : cbcat::Exchange {
    JNIEnv* env;
    jobject wire;
    jmethodID method;
    JavaWire(JNIEnv* e, jobject w) : env(e), wire(w) {
        auto cls = env->GetObjectClass(wire);
        method = cls ? env->GetMethodID(cls, "query", "([B)[B") : nullptr;
        if (!method) throw std::runtime_error("Missing serial callback");
    }
    std::string query(const std::string& command) override {
        auto input = env->NewByteArray(command.size());
        if (!input) throw std::runtime_error("Serial buffer unavailable");
        env->SetByteArrayRegion(input, 0, command.size(), reinterpret_cast<const jbyte*>(command.data()));
        if (env->ExceptionCheck()) throw std::runtime_error("Serial buffer unavailable");
        auto reply = static_cast<jbyteArray>(env->CallObjectMethod(wire, method, input));
        if (env->ExceptionCheck() || !reply) throw std::runtime_error("Read failed");
        auto size = env->GetArrayLength(reply);
        if (size < 1 || size > 128) throw std::runtime_error("Invalid response size");
        std::string data(size, '\0');
        env->GetByteArrayRegion(reply, 0, size, reinterpret_cast<jbyte*>(data.data()));
        if (env->ExceptionCheck()) throw std::runtime_error("Response unavailable");
        env->DeleteLocalRef(input);
        env->DeleteLocalRef(reply);
        return data;
    }
};
}
extern "C" JNIEXPORT jobject JNICALL
Java_net_vash_ft8cbdroid_hamlib_NativeHamlib_snapshot(JNIEnv* env, jobject, jint model, jobject callback) {
    try {
        JavaWire wire(env, callback);
        const auto result = cbcat::read_radio(model, wire);
        if (env->ExceptionCheck()) return nullptr;
        auto cls = env->FindClass("net/vash/ft8cbdroid/core/radio/RadioSnapshot");
        if (!cls) return nullptr;
        auto ctor = env->GetMethodID(cls, "<init>", "(JLjava/lang/String;Z)V");
        if (!ctor) return nullptr;
        auto mode = env->NewStringUTF(result.mode.c_str());
        if (!mode) return nullptr;
        return env->NewObject(cls, ctor, static_cast<jlong>(result.hz), mode,
            static_cast<jboolean>(result.transmitting));
    } catch (const std::exception& e) { fail(env, e); return nullptr; }
}
