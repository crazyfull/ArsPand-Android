// JNI bridge between the Kotlin app (io.github.crazyfull.arspand.ArsPandNative) and ArsPandCore's C API.
//
// Every string crosses the boundary as UTF-8 byte[]: JNI's own string functions use "modified UTF-8", which cannot carry emoji
// (the notices and the server names may contain them) or a NUL, so they are not used.

#include "ArsPandCore.h"

#include <android/log.h>
#include <jni.h>
#include <sys/time.h>

#include <cstdio>
#include <cstring>
#include <ctime>
#include <deque>
#include <mutex>
#include <string>

namespace {

JavaVM* g_vm = nullptr;

// ---- the log of the library, kept so the app can show / copy it (long-press the app name on Home -> copy the diagnostic log) ----
std::mutex g_logMutex;
std::deque<std::string> g_logLines;
const size_t MaxLogLines = 600;

void logHandler(int level, const char* message)
{
    static const char letters[] = { 'E', 'W', 'I', 'D' };
    static const int priorities[] = { ANDROID_LOG_ERROR, ANDROID_LOG_WARN, ANDROID_LOG_INFO, ANDROID_LOG_DEBUG };
    const int index = level < 0 ? 0 : (level > 3 ? 3 : level);
    __android_log_write(priorities[index], "ArsPandCore", message);

    timeval now;
    gettimeofday(&now, nullptr);
    time_t seconds = now.tv_sec;
    tm local;
    localtime_r(&seconds, &local);
    char stamp[40];
    snprintf(stamp, sizeof(stamp), "%02d:%02d:%02d.%03d %c ", local.tm_hour, local.tm_min, local.tm_sec,
             static_cast<int>(now.tv_usec / 1000), letters[index]);

    std::string line(stamp);
    line += message;

    std::lock_guard<std::mutex> lock(g_logMutex);
    g_logLines.push_back(line);
    if (g_logLines.size() > MaxLogLines)
        g_logLines.pop_front();
}

// ---- strings ----
std::string fromBytes(JNIEnv* env, jbyteArray array)
{
    std::string result;
    if (!array)
        return result;
    const jsize length = env->GetArrayLength(array);
    if (length <= 0)
        return result;
    result.resize(static_cast<size_t>(length));
    env->GetByteArrayRegion(array, 0, length, reinterpret_cast<jbyte*>(&result[0]));
    return result;
}

jbyteArray toBytes(JNIEnv* env, const char* text, size_t length)
{
    if (!text)
        return nullptr;
    jbyteArray array = env->NewByteArray(static_cast<jsize>(length));
    if (array && length > 0)
        env->SetByteArrayRegion(array, 0, static_cast<jsize>(length), reinterpret_cast<const jbyte*>(text));
    return array;
}

jbyteArray toBytes(JNIEnv* env, const char* text)
{
    return text ? toBytes(env, text, std::strlen(text)) : nullptr;
}

// A char* the library allocated: converted, then released.
jbyteArray takeBytes(JNIEnv* env, char* text)
{
    jbyteArray array = toBytes(env, text);
    arspand_free(text);
    return array;
}

// ---- the sync callback of an account handle ----
struct AuthBinding {
    jobject listener = nullptr;     // global reference to an io.github.crazyfull.arspand.ArsPandNative.AuthListener
    jmethodID method = nullptr;     // onSync(int, int, boolean, boolean, byte[])
};

void authCallback(void* context, int status, int httpStatus, int dataChanged, int dataCleared, const char* message)
{
    AuthBinding* binding = static_cast<AuthBinding*>(context);
    if (!binding || !binding->listener || !g_vm)
        return;

    JNIEnv* env = nullptr;
    bool attached = false;
    if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK)
            return;
        attached = true;
    }

    jbyteArray text = toBytes(env, message ? message : "");
    env->CallVoidMethod(binding->listener, binding->method, static_cast<jint>(status), static_cast<jint>(httpStatus),
                        static_cast<jboolean>(dataChanged != 0), static_cast<jboolean>(dataCleared != 0), text);
    if (env->ExceptionCheck())
        env->ExceptionClear();
    if (text)
        env->DeleteLocalRef(text);

    if (attached)
        g_vm->DetachCurrentThread();
}

// The binding of each handle lives until the handle is destroyed (the library may call back until then).
std::mutex g_bindingMutex;

AuthBinding*& bindingOf(ArsPandAuth* auth)
{
    // one binding per handle, stored in a small intrusive table
    static std::deque<std::pair<ArsPandAuth*, AuthBinding*>> table;
    for (auto& entry : table)
        if (entry.first == auth)
            return entry.second;
    table.emplace_back(auth, nullptr);
    return table.back().second;
}

void dropBinding(JNIEnv* env, ArsPandAuth* auth)
{
    std::lock_guard<std::mutex> lock(g_bindingMutex);
    AuthBinding*& binding = bindingOf(auth);
    if (binding) {
        if (binding->listener)
            env->DeleteGlobalRef(binding->listener);
        delete binding;
        binding = nullptr;
    }
}

inline ArsPandAuth* asAuth(jlong handle) { return reinterpret_cast<ArsPandAuth*>(handle); }
inline ArsPandCore* asCore(jlong handle) { return reinterpret_cast<ArsPandCore*>(handle); }

} // namespace

extern "C" {

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*)
{
    g_vm = vm;
    return JNI_VERSION_1_6;
}

#define NATIVE(returnType, name) JNIEXPORT returnType JNICALL Java_io_github_crazyfull_arspand_ArsPandNative_##name

NATIVE(void, initLibrary)(JNIEnv*, jclass)
{
    arspand_set_log_handler(logHandler);
}

NATIVE(jint, apiVersion)(JNIEnv*, jclass)
{
    return arspand_api_version();
}

NATIVE(jbyteArray, lastError)(JNIEnv* env, jclass)
{
    return toBytes(env, arspand_last_error());
}

NATIVE(jbyteArray, logSnapshot)(JNIEnv* env, jclass)
{
    std::string all;
    {
        std::lock_guard<std::mutex> lock(g_logMutex);
        for (const std::string& line : g_logLines) {
            all += line;
            all += '\n';
        }
    }
    return toBytes(env, all.data(), all.size());
}

// ------------------------------------------------------------------------------------------------ account

NATIVE(jboolean, checkServer)(JNIEnv* env, jclass, jbyteArray server)
{
    return arspand_auth_check_server(fromBytes(env, server).c_str()) ? JNI_TRUE : JNI_FALSE;
}

NATIVE(jlong, authCreate)(JNIEnv* env, jclass, jbyteArray server, jbyteArray user, jbyteArray password)
{
    ArsPandAuth* auth = arspand_auth_create(fromBytes(env, server).c_str(), fromBytes(env, user).c_str(), fromBytes(env, password).c_str());
    return reinterpret_cast<jlong>(auth);
}

NATIVE(void, authDestroy)(JNIEnv* env, jclass, jlong handle)
{
    ArsPandAuth* auth = asAuth(handle);
    if (!auth)
        return;
    arspand_auth_destroy(auth);      // stops the timer first: no callback after this returns
    dropBinding(env, auth);
}

NATIVE(void, authSetListener)(JNIEnv* env, jclass, jlong handle, jobject listener)
{
    ArsPandAuth* auth = asAuth(handle);
    if (!auth)
        return;

    AuthBinding* binding = nullptr;
    if (listener) {
        jclass type = env->GetObjectClass(listener);
        jmethodID method = env->GetMethodID(type, "onSync", "(IIZZ[B)V");
        env->DeleteLocalRef(type);
        if (!method) {
            env->ExceptionClear();
            return;
        }
        binding = new AuthBinding();
        binding->listener = env->NewGlobalRef(listener);
        binding->method = method;
    }

    {
        std::lock_guard<std::mutex> lock(g_bindingMutex);
        AuthBinding*& slot = bindingOf(auth);
        arspand_auth_set_callback(auth, binding ? authCallback : nullptr, binding);
        if (slot) {
            if (slot->listener)
                env->DeleteGlobalRef(slot->listener);
            delete slot;
        }
        slot = binding;
    }
}

NATIVE(void, authSetCredentials)(JNIEnv* env, jclass, jlong handle, jbyteArray user, jbyteArray password)
{
    if (handle)
        arspand_auth_set_credentials(asAuth(handle), fromBytes(env, user).c_str(), fromBytes(env, password).c_str());
}

NATIVE(void, authSetSeller)(JNIEnv* env, jclass, jlong handle, jbyteArray seller)
{
    if (handle)
        arspand_auth_set_seller(asAuth(handle), fromBytes(env, seller).c_str());
}

// What the app tells the server about itself (platform, system, app version; the core adds its own version). It needs an
// ArsPandCore that has arspand_auth_set_client_info; the symbol is weak, so a core without it still links and simply does not send it.
extern "C" void arspand_auth_set_client_info(ArsPandAuth* auth, const char* platform, const char* os_version, const char* app_version) __attribute__((weak));
extern "C" const char* arspand_core_version(void) __attribute__((weak));
extern "C" int arspand_core_next_retry_ms(ArsPandCore* core) __attribute__((weak));
extern "C" unsigned arspand_core_server_disconnects(ArsPandCore* core) __attribute__((weak));

NATIVE(void, authSetClientInfo)(JNIEnv* env, jclass, jlong handle, jbyteArray platform, jbyteArray osVersion, jbyteArray appVersion)
{
    if (handle && arspand_auth_set_client_info)
        arspand_auth_set_client_info(asAuth(handle), fromBytes(env, platform).c_str(), fromBytes(env, osVersion).c_str(),
                                     fromBytes(env, appVersion).c_str());
}

NATIVE(jbyteArray, coreVersionBytes)(JNIEnv* env, jclass)
{
    if (!arspand_core_version)
        return nullptr;
    const char* version = arspand_core_version();
    const jsize length = static_cast<jsize>(strlen(version));
    jbyteArray result = env->NewByteArray(length);
    env->SetByteArrayRegion(result, 0, length, reinterpret_cast<const jbyte*>(version));
    return result;
}

// The connection history and the password change (ArsPandCore PR "Sessions and password endpoints"). Weak, like the functions
// above: with a core that does not have them the answer is ARSPAND_UNSUPPORTED (99) and the screens say it is not available.
extern "C" int arspand_auth_sessions(ArsPandAuth* auth, unsigned limit, long long before, char** answer_json) __attribute__((weak));
extern "C" int arspand_auth_change_password(ArsPandAuth* auth, const char* new_password, char** answer_json) __attribute__((weak));
const int ARSPAND_UNSUPPORTED = 99;

// |status| is an int[1]: the status of the call; the result is the body of the answer as received (or null)
NATIVE(jbyteArray, authSessions)(JNIEnv* env, jclass, jlong handle, jint limit, jlong before, jintArray status)
{
    char* answer = nullptr;
    jint code = ARSPAND_UNSUPPORTED;
    if (handle && arspand_auth_sessions)
        code = arspand_auth_sessions(asAuth(handle), static_cast<unsigned>(limit), before, &answer);
    env->SetIntArrayRegion(status, 0, 1, &code);
    return takeBytes(env, answer);
}

NATIVE(jbyteArray, authChangePassword)(JNIEnv* env, jclass, jlong handle, jbyteArray newPassword, jintArray status)
{
    char* answer = nullptr;
    jint code = ARSPAND_UNSUPPORTED;
    if (handle && arspand_auth_change_password)
        code = arspand_auth_change_password(asAuth(handle), fromBytes(env, newPassword).c_str(), &answer);
    env->SetIntArrayRegion(status, 0, 1, &code);
    return takeBytes(env, answer);
}

NATIVE(jint, coreNextRetryMs)(JNIEnv*, jclass, jlong handle)
{
    return (handle && arspand_core_next_retry_ms) ? arspand_core_next_retry_ms(asCore(handle)) : -1;
}

NATIVE(jint, authSync)(JNIEnv*, jclass, jlong handle)
{
    return handle ? arspand_auth_sync(asAuth(handle)) : ARSPAND_BAD_REQUEST;
}

NATIVE(void, authStart)(JNIEnv*, jclass, jlong handle)
{
    if (handle)
        arspand_auth_start(asAuth(handle));
}

NATIVE(void, authStop)(JNIEnv*, jclass, jlong handle)
{
    if (handle)
        arspand_auth_stop(asAuth(handle));
}

NATIVE(jboolean, authRequestNow)(JNIEnv*, jclass, jlong handle)
{
    return handle && arspand_auth_request_now(asAuth(handle)) ? JNI_TRUE : JNI_FALSE;
}

NATIVE(jbyteArray, authDataJson)(JNIEnv* env, jclass, jlong handle)
{
    return handle ? takeBytes(env, arspand_auth_data_json(asAuth(handle))) : nullptr;
}

NATIVE(jboolean, authRestoreData)(JNIEnv* env, jclass, jlong handle, jbyteArray json)
{
    return handle && arspand_auth_restore_data(asAuth(handle), fromBytes(env, json).c_str()) ? JNI_TRUE : JNI_FALSE;
}

NATIVE(void, authClearData)(JNIEnv*, jclass, jlong handle)
{
    if (handle)
        arspand_auth_clear_data(asAuth(handle));
}

NATIVE(jbyteArray, authNoticesJson)(JNIEnv* env, jclass, jlong handle)
{
    return handle ? takeBytes(env, arspand_auth_notices_json(asAuth(handle))) : nullptr;
}

NATIVE(void, authMarkNoticesShown)(JNIEnv* env, jclass, jlong handle, jlongArray ids)
{
    if (!handle || !ids)
        return;
    const jsize count = env->GetArrayLength(ids);
    if (count <= 0)
        return;
    jlong* values = env->GetLongArrayElements(ids, nullptr);
    if (!values)
        return;
    long long* copy = new long long[static_cast<size_t>(count)];
    for (jsize i = 0; i < count; i++)
        copy[i] = static_cast<long long>(values[i]);
    env->ReleaseLongArrayElements(ids, values, JNI_ABORT);
    arspand_auth_mark_notices_shown(asAuth(handle), copy, static_cast<int>(count));
    delete[] copy;
}

// ------------------------------------------------------------------------------------------------ tunnel

NATIVE(jlong, coreCreate)(JNIEnv* env, jclass, jlong auth, jlong configId, jbyteArray options)
{
    const std::string json = fromBytes(env, options);
    ArsPandCore* core = arspand_core_create(asAuth(auth), static_cast<long long>(configId), json.empty() ? nullptr : json.c_str());
    return reinterpret_cast<jlong>(core);
}

// Blocks until coreStop().
NATIVE(jint, coreRun)(JNIEnv*, jclass, jlong handle)
{
    return handle ? arspand_core_run(asCore(handle)) : 1;
}

NATIVE(void, coreStop)(JNIEnv*, jclass, jlong handle)
{
    if (handle)
        arspand_core_stop(asCore(handle));
}

NATIVE(void, coreDestroy)(JNIEnv*, jclass, jlong handle)
{
    if (handle)
        arspand_core_destroy(asCore(handle));
}

NATIVE(jint, coreConnectedTunnels)(JNIEnv*, jclass, jlong handle)
{
    return handle ? arspand_core_connected_tunnels(asCore(handle)) : 0;
}

NATIVE(jint, coreServerDisconnects)(JNIEnv*, jclass, jlong handle)
{
    return (handle && arspand_core_server_disconnects) ? static_cast<jint>(arspand_core_server_disconnects(asCore(handle))) : 0;
}

NATIVE(jint, coreAuthRefused)(JNIEnv*, jclass, jlong handle)
{
    return handle ? static_cast<jint>(arspand_core_auth_refused(asCore(handle))) : 0;
}

NATIVE(void, coreSetScreenOff)(JNIEnv*, jclass, jlong handle, jboolean screenOff)
{
    if (handle)
        arspand_core_set_screen_off(asCore(handle), screenOff ? 1 : 0);
}

// The payload of the connection so far (needs an ArsPandCore with the traffic counters, see docs/ROADMAP.md).
NATIVE(jlong, coreUploadedBytes)(JNIEnv*, jclass, jlong handle)
{
    return handle ? static_cast<jlong>(arspand_core_uploaded_bytes(asCore(handle))) : 0;
}

NATIVE(jlong, coreDownloadedBytes)(JNIEnv*, jclass, jlong handle)
{
    return handle ? static_cast<jlong>(arspand_core_downloaded_bytes(asCore(handle))) : 0;
}

} // extern "C"
