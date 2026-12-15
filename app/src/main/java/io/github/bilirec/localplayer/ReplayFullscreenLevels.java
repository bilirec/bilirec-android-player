package io.github.bilirec.localplayer;

import android.app.Activity;
import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.provider.Settings;
import android.view.Window;
import android.view.WindowManager;

/** Activity-scoped screen brightness and the Android media volume stream. */
final class ReplayFullscreenLevels {
    static final String BRIGHTNESS = "brightness";
    static final String VOLUME = "volume";
    private static final int MUSIC = AudioManager.STREAM_MUSIC;

    private final Activity activity;
    private final AudioManager audio;
    private volatile int brightnessOverride = -1;
    private float previousBrightness;

    ReplayFullscreenLevels(Activity activity) {
        this.activity = activity;
        this.audio = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
    }

    String read(String control) {
        try {
            if (BRIGHTNESS.equals(control)) {
                int current = brightnessOverride;
                if (current < 0) {
                    float existing = activity.getWindow().getAttributes().screenBrightness;
                    current = existing >= 0 ? Math.round(100 * existing) : systemBrightness();
                }
                return level(1, 100, clamp(current, 1, 100), true);
            }
            if (VOLUME.equals(control) && audio != null) {
                int min = Build.VERSION.SDK_INT >= 28 ? audio.getStreamMinVolume(MUSIC) : 0;
                int max = audio.getStreamMaxVolume(MUSIC);
                return level(min, max, audio.getStreamVolume(MUSIC), max > min && !audio.isVolumeFixed());
            }
        } catch (RuntimeException unavailable) {
            // The current output route need not expose an adjustable stream on every device.
        }
        return "null";
    }

    private int systemBrightness() {
        int current = Settings.System.getInt(activity.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        return (int) Math.round(100.0 * current / 255);
    }

    void set(String control, int requested) {
        if (BRIGHTNESS.equals(control)) {
            Window window = activity.getWindow();
            WindowManager.LayoutParams attrs = window.getAttributes();
            if (brightnessOverride < 0) previousBrightness = attrs.screenBrightness;
            int next = clamp(requested, 1, 100);
            attrs.screenBrightness = next / 100f;
            window.setAttributes(attrs);
            brightnessOverride = next;
        } else if (VOLUME.equals(control) && audio != null && !audio.isVolumeFixed()) {
            int min = Build.VERSION.SDK_INT >= 28 ? audio.getStreamMinVolume(MUSIC) : 0;
            int value = clamp(requested, min, audio.getStreamMaxVolume(MUSIC));
            if (audio.getStreamVolume(MUSIC) != value) audio.setStreamVolume(MUSIC, value, 0);
        }
    }

    void restore() {
        if (brightnessOverride < 0) return;
        Window window = activity.getWindow();
        WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.screenBrightness = previousBrightness;
        window.setAttributes(attrs);
        brightnessOverride = -1;
    }

    private static int clamp(int x, int lo, int hi) {
        return Math.max(lo, Math.min(hi, x));
    }

    private static String level(int min, int max, int value, boolean adjustable) {
        return "[" + min + "," + max + "," + value + "," + adjustable + "]";
    }
}
