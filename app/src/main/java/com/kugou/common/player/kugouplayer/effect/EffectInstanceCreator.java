package com.kugou.common.player.kugouplayer.effect;

/** Minimal reconstructed JNI entry points for unmodified Kugou 20.9.2 arm64 DSP libraries.
 * No vendor library or entitlement override is bundled; caller loads verified binaries first.
 */
@androidx.annotation.Keep
public final class EffectInstanceCreator {
    private EffectInstanceCreator() {}
    public static native long createEffectInstance0(int type, byte[] data);
    public static native long createEffectInstance_viper4android(int type, byte[] data);
}
