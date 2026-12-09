#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stddef.h>
#include <android/log.h>

#define LOG_TAG "TramaJNI"

typedef char* (*DuanjuRequestFn)(const char*);
typedef void (*DuanjuFreeFn)(char*);

static pthread_once_t g_init_once = PTHREAD_ONCE_INIT;
static void* g_core_handle = NULL;
static DuanjuRequestFn g_request_fn = NULL;
static DuanjuFreeFn g_free_fn = NULL;

static void init_core_symbols(void) {
    g_core_handle = dlopen("libtrama_core.so", RTLD_NOW | RTLD_LOCAL);
    if (!g_core_handle) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "dlopen failed: %s", dlerror());
        return;
    }
    g_request_fn = (DuanjuRequestFn)dlsym(g_core_handle, "DuanjuRequest");
    g_free_fn = (DuanjuFreeFn)dlsym(g_core_handle, "DuanjuFree");
    if (!g_request_fn || !g_free_fn) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "dlsym failed for DuanjuRequest/DuanjuFree");
    }
}

JNIEXPORT jstring JNICALL
Java_com_poixtig_trama_data_nativebridge_JniNativeGateway_nativeRequest(
        JNIEnv* env,
        jobject thiz,
        jstring json_payload) {
    (void)thiz;
    pthread_once(&g_init_once, init_core_symbols);

    if (!g_request_fn || !g_free_fn) {
        return (*env)->NewStringUTF(
                env,
                "{\"ok\":false,\"error\":\"原生红果内核 libtrama_core.so 未加载\"}"
        );
    }

    if (json_payload == NULL) {
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"error\":\"请求为空\"}");
    }

    const char* input = (*env)->GetStringUTFChars(env, json_payload, NULL);
    if (!input) {
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"error\":\"JNI 字符串分配失败\"}");
    }

    char* response = g_request_fn(input);
    (*env)->ReleaseStringUTFChars(env, json_payload, input);

    if (!response) {
        return (*env)->NewStringUTF(env, "{\"ok\":false,\"error\":\"原生核心返回为空\"}");
    }

    jstring result = (*env)->NewStringUTF(env, response);
    g_free_fn(response);
    return result;
}
