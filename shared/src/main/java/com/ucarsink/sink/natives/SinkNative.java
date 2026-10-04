package com.ucarsink.sink.natives;

/**
 * Narrow JNI boundary for the optional ICCOA WFD sink runtime.
 *
 * The binary is supplied as a local, ignored build input. Keeping this class limited to the
 * documented callback ABI prevents the proprietary runtime from leaking into app architecture.
 */
public final class SinkNative {
    public interface Listener {
        void onAudioData(String sessionId, int audioType, int length, byte[] data);
        void onVideoData(String sessionId, int videoType, int length, byte[] data);
        void onAudioConfigured(String sessionId, String mimeType, int sampleRate, int channelCount);
        void onVideoConfigured(String sessionId, String mimeType, int width, int height);
        void onUibcEncryptionConfigured(String sessionId, boolean enabled);
        void onStopped(String sessionId);
    }

    private static volatile Listener listener;
    private static final boolean AVAILABLE;

    static {
        boolean loaded = false;
        try {
            System.loadLibrary("ovmsink");
            loaded = true;
        } catch (LinkageError ignored) {
            // The controller reports a typed runtime-unavailable error when this path is selected.
        }
        AVAILABLE = loaded;
    }

    private SinkNative() {}

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static void setListener(Listener value) {
        listener = value;
    }

    public static native boolean start(
            String host,
            int port,
            int width,
            int height,
            int densityDpi,
            int fps);

    public static native boolean stop(String sessionId);
    public static native boolean pause(String sessionId);
    public static native boolean resume(String sessionId);
    public static native boolean onUibcEvent(String sessionId, byte[] data);

    public static void onNativeAudioDataReceived(
            String sessionId,
            int audioType,
            int length,
            byte[] data) {
        Listener current = listener;
        if (current != null) current.onAudioData(sessionId, audioType, length, data);
    }

    public static void onNativeVideoDataReceived(
            String sessionId,
            int videoType,
            int length,
            byte[] data) {
        Listener current = listener;
        if (current != null) current.onVideoData(sessionId, videoType, length, data);
    }

    public static void onNativeCastAudioInitialized(
            String sessionId,
            String mimeType,
            int sampleRate,
            int channelCount) {
        Listener current = listener;
        if (current != null) {
            current.onAudioConfigured(sessionId, mimeType, sampleRate, channelCount);
        }
    }

    public static void onNativeCastVideoInitialized(
            String sessionId,
            String mimeType,
            int width,
            int height) {
        Listener current = listener;
        if (current != null) current.onVideoConfigured(sessionId, mimeType, width, height);
    }

    public static void onUibcEncrypted(String sessionId, boolean enabled) {
        Listener current = listener;
        if (current != null) current.onUibcEncryptionConfigured(sessionId, enabled);
    }

    public static void onNativeWfdSinkStopped(String sessionId) {
        Listener current = listener;
        if (current != null) current.onStopped(sessionId);
    }
}
