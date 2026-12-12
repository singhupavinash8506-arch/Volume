package com.volumee;

import android.app.AppOpsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Differences between Android versions and phone brands, in one place.
 * Xiaomi / Redmi / POCO (MIUI, HyperOS) and Realme / OPPO / OnePlus (ColorOS) have their own
 * permission screens for floating windows and autostart; without them the bubble is hidden or killed.
 */
final class Compat {
    private Compat() { }

    private static String brand() {
        return (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
    }

    static boolean isXiaomi() {
        String b = brand();
        return b.contains("xiaomi") || b.contains("redmi") || b.contains("poco");
    }

    static boolean isColorOs() {
        String b = brand();
        return b.contains("oppo") || b.contains("realme") || b.contains("oneplus");
    }

    static boolean isVivo() {
        String b = brand();
        return b.contains("vivo") || b.contains("iqoo");
    }

    static boolean needsExtraSteps() { return isXiaomi() || isColorOs() || isVivo(); }

    /** Can the app draw the floating button? Also checks the hidden MIUI switch on Android 5 / 5.1. */
    static boolean canDrawOverlays(Context c) {
        if (Build.VERSION.SDK_INT >= 23) {
            try { return Settings.canDrawOverlays(c); } catch (Exception e) { return true; }
        }
        try {   // Android 5.x: some ROMs (MIUI, ColorOS) block overlays through app-ops op 24
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            Method m = AppOpsManager.class.getMethod("checkOp", int.class, int.class, String.class);
            int mode = (Integer) m.invoke(ops, 24, android.os.Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return true;
        }
    }

    static boolean ignoresBatteryOptimizations(Context c) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Exception e) {
            return true;
        }
    }

    /** Starts the first intent that exists on this phone. */
    static boolean open(Context c, Intent... intents) {
        for (Intent i : intents) {
            if (i == null) continue;
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    private static Intent component(String pkg, String cls) {
        return new Intent().setComponent(new ComponentName(pkg, cls));
    }

    private static Intent appDetails(Context c) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + c.getPackageName()));
    }

    private static Intent miuiPermissions(Context c) {
        return new Intent("miui.intent.action.APP_PERM_EDITOR")
                .putExtra("extra_pkgname", c.getPackageName());
    }

    /** "Display over other apps" / "Floating window" screen. */
    static void openOverlaySettings(Context c) {
        Intent std = Build.VERSION.SDK_INT >= 23
                ? new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName()))
                : null;
        Intent stdAll = Build.VERSION.SDK_INT >= 23 ? new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) : null;
        if (isXiaomi()) {
            open(c, miuiPermissions(c).setClassName("com.miui.securitycenter",
                            "com.miui.permcenter.permissions.PermissionsEditorActivity"),
                    miuiPermissions(c).setClassName("com.miui.securitycenter",
                            "com.miui.permcenter.permissions.AppPermissionsEditorActivity"),
                    miuiPermissions(c), std, stdAll, appDetails(c));
        } else if (isColorOs()) {
            open(c, std,
                    component("com.coloros.safecenter", "com.coloros.safecenter.sysfloatwindow.FloatWindowListActivity"),
                    component("com.oppo.safe", "com.oppo.safe.permission.floatwindow.FloatWindowListActivity"),
                    stdAll, appDetails(c));
        } else {
            open(c, std, stdAll, appDetails(c));
        }
    }

    /** Xiaomi "Other permissions" (pop-up windows while running in background, show on lock screen). */
    static void openOtherPermissions(Context c) {
        if (isXiaomi()) {
            open(c, miuiPermissions(c).setClassName("com.miui.securitycenter",
                            "com.miui.permcenter.permissions.PermissionsEditorActivity"),
                    miuiPermissions(c), appDetails(c));
        } else {
            openOverlaySettings(c);
        }
    }

    /** Autostart / "Allow background activity" screens that stop the phone from killing the bubble. */
    static void openAutostart(Context c) {
        if (isXiaomi()) {
            open(c, component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    appDetails(c));
        } else if (isColorOs()) {
            open(c, component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                    component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                    component("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                    component("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"),
                    appDetails(c));
        } else if (isVivo()) {
            open(c, component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                    appDetails(c));
        } else {
            open(c, appDetails(c));
        }
    }

    /** "Don't optimise battery" so the floating button keeps running. */
    static void openBatterySettings(Context c) {
        if (Build.VERSION.SDK_INT < 23) { open(c, appDetails(c)); return; }
        open(c, new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + c.getPackageName())),
                new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                appDetails(c));
    }
}
