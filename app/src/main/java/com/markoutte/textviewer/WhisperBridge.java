package com.markoutte.textviewer;

/** JNI bridge to the bundled whisper.cpp native library. */
final class WhisperBridge {
    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("whisper");
    }

    private WhisperBridge() {
    }

    static native long init(String modelPath);

    static native String transcribe(long context, float[] samples, int threads, String language);

    static native void free(long context);

    static native String systemInfo();
}
