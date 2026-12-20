package com.markoutte.textviewer;

/** JNI bridge to bundled llama.cpp for local Qwen summarization. */
final class QwenBridge {
    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("llama");
    }

    private QwenBridge() {
    }

    static native long nativeInit(String modelPath);

    static native String nativeGenerate(long context, String prompt, int maxTokens, int threads);

    static native void nativeFree(long context);

    static native void nativeSetCancelled(boolean cancelled);
}
