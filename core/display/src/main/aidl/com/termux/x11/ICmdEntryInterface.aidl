package com.termux.x11;

import android.view.Surface;

// This interface is used between main UI process and isolated :x11 XlorieServerService.
interface ICmdEntryInterface {
    ParcelFileDescriptor getXConnection();
    ParcelFileDescriptor getLogcatOutput();
    void reportFatalError(String message);
    void windowChanged(in Surface surface);
    void cursorWindowChanged(in Surface surface);
}
