// Lunixis. SPDX-License-Identifier: GPL-3.0-only
package com.termux.x11;

import androidx.annotation.Keep;

/**
 * JNI target stub required by the prebuilt native X11 library during JNI_OnLoad and LorieView.nativeInit().
 * Do not obfuscate or strip these members.
 */
@Keep
@SuppressWarnings("unused")
public class MainActivity {
    @Keep
    public long lastServerHeartbeat;

    @Keep
    public void clientConnectedStateChanged() {
    }

    @Keep
    public static native void nativeSetLaunchWindowingModeFreeform(Object options);
}
