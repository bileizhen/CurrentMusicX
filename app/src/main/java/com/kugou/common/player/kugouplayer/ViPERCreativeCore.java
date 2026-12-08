package com.kugou.common.player.kugouplayer;

/** Minimal reconstructed JNI entry points for unmodified Kugou libvipercreativecore.so. */
@androidx.annotation.Keep
public final class ViPERCreativeCore {
    private ViPERCreativeCore() {}

    public static native long nativeGetInterface();

    public static native boolean nativeSetHardwareFtzEnabled(boolean enabled);
}
