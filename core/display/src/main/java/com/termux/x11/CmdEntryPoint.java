// Modified from termux/termux-x11 (GPL-3.0-only) on 2026-12-06 for in-APK XlorieServerService.
package com.termux.x11;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.Keep;

import dalvik.annotation.optimization.CriticalNative;

@Keep
@SuppressLint({"StaticFieldLeak", "UnsafeDynamicallyLoadedCode"})
public class CmdEntryPoint extends ICmdEntryInterface.Stub {
    public static final String ACTION_START = "dev.kryvanta.koreon.display.ACTION_X11_READY";
    static final Handler handler;
    public static Context ctx;
    private final Intent intent;
    private boolean broadcastPending;

    public CmdEntryPoint(Context appContext, String[] args) {
        ctx = appContext.getApplicationContext();
        intent = createIntent();
        if (!start(args)) {
            throw new IllegalStateException("Failed to start Xlorie server");
        }
    }

    private Intent createIntent() {
        Bundle bundle = new Bundle();
        bundle.putBinder("binder", this);
        Intent i = new Intent(ACTION_START);
        i.putExtra("bundle", bundle);
        if (ctx != null) {
            i.setPackage(ctx.getPackageName());
        }
        return i;
    }

    @SuppressWarnings("unused") // Called from native libXlorie.so
    private void sendBroadcast() {
        synchronized (this) {
            if (broadcastPending) return;
            broadcastPending = true;
        }
        handler.postDelayed(() -> {
            synchronized (this) { broadcastPending = false; }
            if (ctx != null) {
                try {
                    ctx.sendBroadcast(intent);
                } catch (Exception e) {
                    Log.w("CmdEntryPoint", "Failed to broadcast X11 readiness", e);
                }
            }
        }, 150);
    }

    @SuppressWarnings("unused") // Called from native libXlorie.so
    private void sendBroadcastDelayed() {
        if (!connected() && ctx != null) {
            try {
                ctx.sendBroadcast(intent);
            } catch (Exception ignored) {}
        }
        handler.postDelayed(this::sendBroadcastDelayed, 1000);
    }

    @Keep
    @SuppressWarnings("unused") // Called from native libXlorie.so
    private void setDocumentTag(String tag) {
    }

    public native boolean start(String[] args);
    public native ParcelFileDescriptor getXConnection();
    public native ParcelFileDescriptor getLogcatOutput();
    public native void reportFatalError(String message);
    @Override
    public native void windowChanged(Surface surface);
    @Override
    public native void cursorWindowChanged(Surface surface);
    @CriticalNative private static native boolean connected();

    static {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper();
        }
        handler = new Handler(Looper.getMainLooper());
        System.loadLibrary("Xlorie");
    }
}
