package io.github.bilirec.localplayer;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Rational;

/** Pins the existing playback Activity, including its WebView overlays. */
final class ReplayPictureInPicture {
    private final Activity activity;
    private final boolean supported;
    private Rational aspect = new Rational(16,9);
    private boolean autoOnHome, configured, active;
    private long pendingUntil;

    ReplayPictureInPicture(Activity activity) {
        this.activity=activity;
        supported=Build.VERSION.SDK_INT>=24 && activity.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    boolean supported() {return supported;}

    boolean userAllows() {
        if (!supported || Build.VERSION.SDK_INT<26) return supported;
        AppOpsManager ops=(AppOpsManager)activity.getSystemService(Context.APP_OPS_SERVICE);
        if (ops==null) return true;
        try {
            int mode=ops.checkOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE,Process.myUid(),activity.getPackageName());
            return mode!=AppOpsManager.MODE_IGNORED && mode!=AppOpsManager.MODE_ERRORED;
        } catch (RuntimeException unavailable) {
            // Some vendors don't expose the app-op check. Let the actual entry call decide.
            return true;
        }
    }

    static Rational aspectFor(int width,int height) {
        if (width<=0 || height<=0) return new Rational(16,9);
        double ratio=(double)width/height;
        if (ratio>2.38) return new Rational(238,100);
        if (ratio<1/2.38) return new Rational(100,238);
        return new Rational(width,height);
    }

    void update(boolean autoOnHome,int width,int height) {
        Rational ratio=aspectFor(width,height);
        if (configured && this.autoOnHome==autoOnHome && ratio.equals(aspect)) return;
        this.autoOnHome=autoOnHome;
        aspect=ratio;
        if (!supported || Build.VERSION.SDK_INT<26 || activity.isFinishing() || activity.isDestroyed()) return;
        try {
            Api26.configure(activity,aspect,autoOnHome);
            configured=true;
        } catch (RuntimeException unavailable) {
            configured=false;
        }
    }

    boolean activeOrEntering() {
        return supported && (active || activity.isInPictureInPictureMode() || pendingUntil>SystemClock.uptimeMillis());
    }

    String enter(boolean ready,int width,int height) {
        if (!ready) return "请先打开并播放一段录像，再进入小窗";
        if (!supported) return "这台设备没有系统画中画，可以使用后台听音";
        if (!userAllows()) return "系统已关闭本应用的画中画，请在画中画设置中打开";
        if (activity.isFinishing() || activity.isDestroyed()) return "请回到播放器后再打开小窗";
        if (activeOrEntering()) return "";
        aspect=aspectFor(width,height);
        pendingUntil=SystemClock.uptimeMillis()+1800;
        try {
            if (Build.VERSION.SDK_INT>=26) {
                if (Api26.enter(activity,aspect,autoOnHome)) return "";
            } else {
                // API 24/25 Android TV devices may publish the PiP feature.
                activity.enterPictureInPictureMode();
                return "";
            }
        } catch (RuntimeException unavailable) {
            // OEMs can refuse entry during a transition or while the display is locked.
        }
        pendingUntil=0;
        return "系统暂时无法打开小窗。请检查画中画设置，或使用后台听音";
    }

    String onUserLeaveHint() {
        if (!autoOnHome || !supported || activeOrEntering()) return "";
        // Android 12 handles the Home gesture itself, using the stored params.
        if (Build.VERSION.SDK_INT>=31 && configured) return "";
        return enter(true,aspect.getNumerator(),aspect.getDenominator());
    }

    void onModeChanged(boolean isActive) {
        active=isActive;
        pendingUntil=0;
    }

    boolean openSettings() {
        if (!supported) return false;
        Uri app=Uri.fromParts("package",activity.getPackageName(),null);
        String[] actions={"android.settings.PICTURE_IN_PICTURE_SETTINGS",Settings.ACTION_APPLICATION_DETAILS_SETTINGS};
        for (String action:actions) {
            try {activity.startActivity(new Intent(action,app));return true;}
            catch (RuntimeException unavailable) { /* Fall through on vendor settings builds. */ }
        }
        return false;
    }

    private static final class Api26 {
        static void configure(Activity activity,Rational aspect,boolean auto) {
            activity.setPictureInPictureParams(params(aspect,auto));
        }
        static boolean enter(Activity activity,Rational aspect,boolean auto) {
            return activity.enterPictureInPictureMode(params(aspect,auto));
        }
        private static PictureInPictureParams params(Rational aspect,boolean auto) {
            PictureInPictureParams.Builder builder=new PictureInPictureParams.Builder().setAspectRatio(aspect);
            if (Build.VERSION.SDK_INT>=31) builder.setAutoEnterEnabled(auto);
            return builder.build();
        }
    }
}
