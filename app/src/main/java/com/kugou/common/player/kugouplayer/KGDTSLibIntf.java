package com.kugou.common.player.kugouplayer;

/** Minimal reconstructed JNI entry point for unmodified on-demand Kugou DTS SDK library. */
@androidx.annotation.Keep
public final class KGDTSLibIntf {
    private KGDTSLibIntf() {}

    public static native long nativeGetInterface();
}
