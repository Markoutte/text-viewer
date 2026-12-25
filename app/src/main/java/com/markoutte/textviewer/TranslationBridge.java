package com.markoutte.textviewer;

/** JNI bridge to bundled llama.cpp for local HY-MT3 translation. */
final class TranslationBridge {
    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("llama");
    }

    private TranslationBridge() {
    }

    static native long nativeInit(String modelPath);

    static native String nativeTranslate(long context, String prompt, int maxTokens, int threads);

    static native void nativeFree(long context);

    static native void nativeSetCancelled(boolean cancelled);
}
