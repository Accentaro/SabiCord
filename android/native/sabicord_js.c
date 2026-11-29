// JNI bridge between Sabicord (app.sabicord.plugins.JsEngine) and QuickJS-ng.
//
// Deliberately small: create/destroy an engine, evaluate code and get the result as JSON, and one global JS function,
// __host(name, json), that calls back into Java. Strings cross as UTF-8 byte arrays: JNI's own string conversion uses
// modified UTF-8, which mangles emoji. Each evaluation runs under a deadline and the runtime under a memory limit, so a
// broken plugin cannot hang or exhaust Discord.
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "quickjs.h"

#define MEMORY_LIMIT (64 * 1024 * 1024)

typedef struct {
    JSRuntime *runtime;
    int64_t deadline_ms;
} Engine;

static JavaVM *vm;
static jclass engine_class;
static jmethodID on_host;

static int64_t now_ms(void) {
    struct timespec time;
    clock_gettime(CLOCK_MONOTONIC, &time);
    return (int64_t) time.tv_sec * 1000 + time.tv_nsec / 1000000;
}

static int interrupt(JSContext *context, void *opaque) {
    Engine *engine = opaque;
    return engine->deadline_ms > 0 && now_ms() > engine->deadline_ms;
}

static jbyteArray to_bytes(JNIEnv *env, const char *text, size_t length) {
    jbyteArray bytes = (*env)->NewByteArray(env, (jsize) length);
    if (bytes) (*env)->SetByteArrayRegion(env, bytes, 0, (jsize) length, (const jbyte *) text);
    return bytes;
}

/** A JS value as a Java byte array of UTF-8, or NULL for undefined. JSON unless it is already a string. */
static jbyteArray value_bytes(JNIEnv *env, JSContext *context, JSValue value) {
    if (JS_IsUndefined(value)) return NULL;
    JSValue text = JS_IsString(value) ? JS_DupValue(context, value) : JS_JSONStringify(context, value, JS_UNDEFINED, JS_UNDEFINED);
    if (JS_IsException(text) || JS_IsUndefined(text)) {
        JS_FreeValue(context, text);
        return NULL;
    }
    size_t length;
    const char *chars = JS_ToCStringLen(context, &length, text);
    jbyteArray bytes = chars ? to_bytes(env, chars, length) : NULL;
    JS_FreeCString(context, chars);
    JS_FreeValue(context, text);
    return bytes;
}

/** Throws the pending JS exception into Java as app.sabicord.plugins.JsException ("message\nstack"). */
static void throw_java(JNIEnv *env, JSContext *context) {
    JSValue error = JS_GetException(context);
    JSValue stack = JS_IsObject(error) ? JS_GetPropertyStr(context, error, "stack") : JS_UNDEFINED;
    const char *message = JS_ToCString(context, error);
    const char *trace = JS_IsUndefined(stack) ? NULL : JS_ToCString(context, stack);
    size_t size = (message ? strlen(message) : 7) + (trace ? strlen(trace) + 1 : 0) + 1;
    char *text = malloc(size);
    if (text) {
        strcpy(text, message ? message : "unknown");
        if (trace) {
            strcat(text, "\n");
            strcat(text, trace);
        }
    }
    jclass exception = (*env)->FindClass(env, "app/sabicord/plugins/JsException");
    if (exception) (*env)->ThrowNew(env, exception, text ? text : "unknown");
    free(text);
    JS_FreeCString(context, message);
    JS_FreeCString(context, trace);
    JS_FreeValue(context, stack);
    JS_FreeValue(context, error);
}

/** __host(name, json): calls JsEngine.onHost(context, name, json) and returns its answer (a string) or undefined. */
static JSValue host(JSContext *context, JSValueConst this_value, int argc, JSValueConst *argv) {
    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) return JS_ThrowInternalError(context, "no JNI env");
    size_t name_length = 0, json_length = 0;
    const char *name = argc > 0 ? JS_ToCStringLen(context, &name_length, argv[0]) : NULL;
    if (!name) return JS_ThrowTypeError(context, "__host needs a name");
    const char *json = NULL;
    if (argc > 1 && !JS_IsUndefined(argv[1])) {
        json = JS_ToCStringLen(context, &json_length, argv[1]);
        if (!json) {
            JS_FreeCString(context, name);
            return JS_EXCEPTION;
        }
    }
    jbyteArray name_bytes = to_bytes(env, name, name_length);
    jbyteArray json_bytes = json ? to_bytes(env, json, json_length) : NULL;
    JS_FreeCString(context, name);
    JS_FreeCString(context, json);
    jbyteArray answer = (*env)->CallStaticObjectMethod(env, engine_class, on_host, (jlong) (intptr_t) context, name_bytes, json_bytes);
    (*env)->DeleteLocalRef(env, name_bytes);
    if (json_bytes) (*env)->DeleteLocalRef(env, json_bytes);
    if ((*env)->ExceptionCheck(env)) {
        jthrowable thrown = (*env)->ExceptionOccurred(env);
        (*env)->ExceptionClear(env);
        jclass throwable = (*env)->FindClass(env, "java/lang/Throwable");
        jmethodID to_string = (*env)->GetMethodID(env, throwable, "toString", "()Ljava/lang/String;");
        jstring description = (*env)->CallObjectMethod(env, thrown, to_string);
        const char *chars = description ? (*env)->GetStringUTFChars(env, description, NULL) : NULL;
        // QuickJS-ng marks InternalError as uncatchable.
        JSValue error = JS_ThrowPlainError(context, "%s", chars ? chars : "host call failed");
        if (chars) (*env)->ReleaseStringUTFChars(env, description, chars);
        if (description) (*env)->DeleteLocalRef(env, description);
        (*env)->DeleteLocalRef(env, throwable);
        (*env)->DeleteLocalRef(env, thrown);
        return error;
    }
    if (!answer) return JS_UNDEFINED;
    jsize length = (*env)->GetArrayLength(env, answer);
    jbyte *bytes = (*env)->GetByteArrayElements(env, answer, NULL);
    JSValue result = JS_NewStringLen(context, (const char *) bytes, (size_t) length);
    (*env)->ReleaseByteArrayElements(env, answer, bytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, answer);
    return result;
}

JNIEXPORT jint JNI_OnLoad(JavaVM *loaded, void *reserved) {
    vm = loaded;
    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass local = (*env)->FindClass(env, "app/sabicord/plugins/JsEngine");
    if (!local) return JNI_ERR;
    engine_class = (*env)->NewGlobalRef(env, local);
    on_host = (*env)->GetStaticMethodID(env, engine_class, "onHost", "(J[B[B)[B");
    return on_host ? JNI_VERSION_1_6 : JNI_ERR;
}

JNIEXPORT jlong JNICALL Java_app_sabicord_plugins_JsEngine_nativeCreate(JNIEnv *env, jclass type) {
    Engine *engine = calloc(1, sizeof(Engine));
    if (!engine) return 0;
    engine->runtime = JS_NewRuntime();
    if (!engine->runtime) {
        free(engine);
        return 0;
    }
    JS_SetMemoryLimit(engine->runtime, MEMORY_LIMIT);
    JS_SetInterruptHandler(engine->runtime, interrupt, engine);
    JSContext *context = JS_NewContext(engine->runtime);
    if (!context) {
        JS_FreeRuntime(engine->runtime);
        free(engine);
        return 0;
    }
    JS_SetContextOpaque(context, engine);
    JSValue global = JS_GetGlobalObject(context);
    JS_SetPropertyStr(context, global, "__host", JS_NewCFunction(context, host, "__host", 2));
    JS_FreeValue(context, global);
    return (jlong) (intptr_t) context;
}

JNIEXPORT void JNICALL Java_app_sabicord_plugins_JsEngine_nativeDestroy(JNIEnv *env, jclass type, jlong handle) {
    JSContext *context = (JSContext *) (intptr_t) handle;
    if (!context) return;
    Engine *engine = JS_GetContextOpaque(context);
    JS_FreeContext(context);
    JS_FreeRuntime(engine->runtime);
    free(engine);
}

/** Evaluates UTF-8 code, runs the promise jobs it queued, and returns the result as UTF-8 JSON (or the string). */
JNIEXPORT jbyteArray JNICALL Java_app_sabicord_plugins_JsEngine_nativeEval(JNIEnv *env, jclass type, jlong handle,
                                                                        jbyteArray code, jstring file, jint timeout_ms) {
    JSContext *context = (JSContext *) (intptr_t) handle;
    Engine *engine = JS_GetContextOpaque(context);
    jsize length = (*env)->GetArrayLength(env, code);
    char *source = malloc((size_t) length + 1);
    if (!source) return NULL;
    (*env)->GetByteArrayRegion(env, code, 0, length, (jbyte *) source);
    source[length] = 0;
    const char *name = (*env)->GetStringUTFChars(env, file, NULL);
    engine->deadline_ms = timeout_ms > 0 ? now_ms() + timeout_ms : 0;
    JSValue value = JS_Eval(context, source, (size_t) length, name, JS_EVAL_TYPE_GLOBAL);
    (*env)->ReleaseStringUTFChars(env, file, name);
    free(source);
    if (JS_IsException(value)) {
        engine->deadline_ms = 0;
        throw_java(env, context);
        return NULL;
    }
    JSContext *job_context;
    int job;
    while ((job = JS_ExecutePendingJob(engine->runtime, &job_context)) > 0) {}
    if (job < 0) {
        JS_FreeValue(context, value);
        engine->deadline_ms = 0;
        throw_java(env, job_context);
        return NULL;
    }
    jbyteArray result = value_bytes(env, context, value);
    JS_FreeValue(context, value);
    engine->deadline_ms = 0;
    return result;
}
