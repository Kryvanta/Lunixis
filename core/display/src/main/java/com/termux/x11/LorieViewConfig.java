// Modified for Koreon integration (GPL-3.0-only), 2026-12-06.
package com.termux.x11;

/**
 * Runtime display configuration for {@link LorieView} when embedded inside Koreon apps.
 */
public final class LorieViewConfig {
    public String displayResolutionMode = "scaled";
    public int displayScale = 100;
    public String displayResolutionExact = "1280x720";
    public String displayResolutionCustom = "1280x720";
    public boolean adjustResolution = true;
    public boolean displayStretch = false;
    public boolean nearestFiltering = false;
    public boolean zoomFollowsCursor = false;
    public boolean hardwareKbdScancodesWorkaround = false;
    public boolean clipboardEnable = true;
    public boolean enforceCharBasedInput = false;
}
