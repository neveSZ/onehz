package io.github.nevesz.onehz.shizuku;

import android.os.IBinder;
import io.github.nevesz.onehz.shizuku.IForegroundCallback;
import io.github.nevesz.onehz.shizuku.IPlaybackCallback;
import io.github.nevesz.onehz.shizuku.ITouchCallback;

interface IOneHzService {
    String listInputDevices();
    String dumpInputState();
    String foregroundPackage();
    boolean setDozeWhitelist(String packageName, boolean enabled);
    boolean isDozeWhitelisted(String packageName);
    void startTouchMonitoring(in String[] devicePaths, ITouchCallback callback);
    void stopTouchMonitoring();

    boolean writeSecureMode(String key, int value);
    int readSecureMode(String key);
    String readRefreshRateSetting(String key);
    boolean writeRefreshRateSetting(String key, String value);
    boolean deleteRefreshRateSetting(String key);
    String readSecureSetting(String key);
    boolean writeSecureSetting(String key, String value);
    boolean deleteSecureSetting(String key);
    boolean writeGlobalString(String key, String value);
    String readGlobalString(String key);
    String verifySettings();
    String serviceStats();
    String videoPlayback();

    boolean writeAodBrightness(int value);
    boolean clearAodBrightness();
    int readAodBrightness();

    void registerClient(IBinder client);
    void destroy();

    /** Video detection with user-tunable rules, encoded by VideoConfig. */
    String videoPlaybackWithConfig(String config);

    // Appended after the original methods so existing transaction ids stay stable.
    String dozeWhitelist();
    boolean forceIdle(boolean deep);
    boolean unforceIdle();
    String idleState();

    /** Uncached foreground read for policy decisions. */
    String foregroundPackageFresh();

    /**
     * Starts task-stack foreground callbacks. Returns false when the platform does not
     * allow the listener, in which case the app falls back to the touch probe.
     */
    boolean startForegroundMonitoring(IForegroundCallback callback);
    void stopForegroundMonitoring();

    /** Raw task line for the pinned (PiP) task, or an empty string. */
    String pipPackage();

    /** Cheap liveness probe for opportunistic readiness checks. */
    boolean isReady();

    /** Filtered display capability dump for AOSP route detection. */
    String displayCapabilities();

    /** Restores settings captured before the first privileged write. */
    boolean restoreCapturedSettings();

    /**
     * Starts media playback callbacks from the privileged process. Returns false when the
     * platform rejects the listener; the app then keeps its local playback trigger.
     */
    boolean startPlaybackMonitoring(IPlaybackCallback callback);
    void stopPlaybackMonitoring();
}
