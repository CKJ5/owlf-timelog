package com.ckj5.owlf;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import org.json.JSONArray;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

@CapacitorPlugin(
        name = "Owlf",
        permissions = {@Permission(alias = "notifications", strings = {"android.permission.POST_NOTIFICATIONS"})}
)
public class OwlfPlugin extends Plugin {
    static OwlfPlugin instance;

    @Override
    public void load() {
        instance = this;
        Notifs.ensureChannels(getContext());
    }

    @Override
    protected void handleOnDestroy() {
        if (instance == this) instance = null;
    }

    void pendingChanged() {
        notifyListeners("pending", new JSObject());
    }

    /** Snapshot for the widget and the pinned notification. */
    @PluginMethod
    public void syncState(PluginCall call) {
        Context c = getContext();
        Prefs.putState(c, call.getData().toString());
        WidgetProvider.refreshAll(c);
        TimerService.apply(c);
        call.resolve();
    }

    /** Replace every scheduled full-screen reminder with this list: [{id,title,body,at,kind,ref}] */
    @PluginMethod
    public void setAlarms(PluginCall call) {
        JSArray arr = call.getArray("alarms");
        Alarms.replaceAll(getContext(), arr == null ? new JSONArray() : arr);
        JSObject r = new JSObject();
        r.put("count", Alarms.count(getContext()));
        r.put("next", Alarms.nextAt(getContext()));
        call.resolve(r);
    }

    /** Everything needed to tell why a reminder did not show up. */
    @PluginMethod
    public void getDiag(PluginCall call) {
        Context c = getContext();
        JSObject r = new JSObject();
        r.put("sdk", Build.VERSION.SDK_INT);
        r.put("device", Build.MANUFACTURER + " " + Build.MODEL);
        r.put("notifications", Notifs.nm(c).areNotificationsEnabled());
        NotificationChannel ch = Notifs.nm(c).getNotificationChannel(Notifs.CH_REMINDER);
        r.put("channelImportance", ch == null ? -1 : ch.getImportance());
        r.put("count", Alarms.count(c));
        r.put("next", Alarms.nextAt(c));
        r.put("log", Prefs.logLines(c));
        call.resolve(r);
    }

    /** Fire a reminder right now, to separate "can it display?" from "was it scheduled?". */
    @PluginMethod
    public void testNow(PluginCall call) {
        AlarmReceiver.fire(getContext(), "test:now", "Test reminder", "Shown immediately by the Show now button.", "test", "", System.currentTimeMillis());
        call.resolve();
    }

    @PluginMethod
    public void notify(PluginCall call) {
        Integer to = call.getInt("timeout", 0);
        Notifs.postAlert(getContext(), call.getString("title", "OWLF"), call.getString("body", ""), call.getString("tag", "owlf"), to == null ? 0 : to);
        call.resolve();
    }

    /** Remove an alert posted with notify() (rest over, estimate reached, ...). */
    @PluginMethod
    public void cancel(PluginCall call) {
        Notifs.cancelAlert(getContext(), call.getString("tag", "owlf"));
        call.resolve();
    }

    /** Remove a full-screen reminder notification that was handled inside the app. */
    @PluginMethod
    public void cancelReminder(PluginCall call) {
        String id = call.getString("id");
        if (id != null) Notifs.nm(getContext()).cancel(ReminderOps.notifId(id));
        call.resolve();
    }

    @PluginMethod
    public void getPending(PluginCall call) {
        JSObject r = new JSObject();
        r.put("actions", Prefs.takePending(getContext()));
        call.resolve(r);
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        Context c = getContext();
        JSObject r = new JSObject();
        r.put("notifications", Notifs.nm(c).areNotificationsEnabled());
        r.put("overlay", Settings.canDrawOverlays(c));
        r.put("fullScreen", Build.VERSION.SDK_INT < 34 || Notifs.nm(c).canUseFullScreenIntent());
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        r.put("battery", pm.isIgnoringBatteryOptimizations(c.getPackageName()));
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        r.put("exactAlarm", Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms());
        r.put("maker", Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase());
        call.resolve(r);
    }

    @PluginMethod
    public void requestNotifications(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 33 && getPermissionState("notifications") != PermissionState.GRANTED) {
            requestPermissionForAlias("notifications", call, "notifPermResult");
        } else {
            JSObject r = new JSObject();
            r.put("granted", Notifs.nm(getContext()).areNotificationsEnabled());
            call.resolve(r);
        }
    }

    @PermissionCallback
    private void notifPermResult(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", getPermissionState("notifications") == PermissionState.GRANTED);
        call.resolve(r);
    }

    @PluginMethod
    public void openSettings(PluginCall call) {
        Context c = getContext();
        String kind = call.getString("kind", "notifications");
        String pkg = c.getPackageName();
        Intent i;
        switch (kind) {
            case "overlay":
                i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + pkg));
                break;
            case "fullScreen":
                i = Build.VERSION.SDK_INT >= 34
                        ? new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + pkg))
                        : new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
                break;
            case "battery":
                i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                break;
            case "miuiAutostart": // Xiaomi / Redmi / POCO: without this, alarms cannot start the app once it is closed
                i = new Intent().setComponent(new ComponentName("com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity"));
                break;
            case "miuiPerms": // "Display pop-up windows while running in the background", "Show on lock screen"
                i = new Intent("miui.intent.action.APP_PERM_EDITOR")
                        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                        .putExtra("extra_pkgname", pkg);
                break;
            default:
                i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
            call.resolve();
        } catch (Exception e) {
            if (kind.startsWith("miui")) {
                // Newer HyperOS builds moved these screens: fall back to the app's info page (Permissions are in there).
                try {
                    c.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    call.resolve();
                    return;
                } catch (Exception ignored) {
                }
            }
            call.reject("Cannot open settings: " + e.getMessage());
        }
    }

    @PluginMethod
    public void pinWidget(PluginCall call) {
        Context c = getContext();
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        if (m.isRequestPinAppWidgetSupported()) {
            m.requestPinAppWidget(new ComponentName(c, WidgetProvider.class), null, null);
            call.resolve();
        } else {
            call.reject("This launcher cannot pin widgets. Long-press the home screen → Widgets → OWLF.");
        }
    }

    @PluginMethod
    public void saveFile(PluginCall call) {
        Context c = getContext();
        String name = call.getString("name", "owlf-file.txt");
        String mime = call.getString("mime", "application/octet-stream");
        String text = call.getString("text", "");
        try {
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            JSObject r = new JSObject();
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) throw new Exception("Could not create file");
                try (OutputStream os = c.getContentResolver().openOutputStream(u)) {
                    os.write(data);
                }
                v.clear();
                v.put(MediaStore.Downloads.IS_PENDING, 0);
                c.getContentResolver().update(u, v, null, null);
                r.put("uri", u.toString());
                r.put("where", "Downloads/" + name);
            } else {
                File dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                File f = new File(dir, name);
                try (FileOutputStream os = new FileOutputStream(f)) {
                    os.write(data);
                }
                r.put("uri", Uri.fromFile(f).toString());
                r.put("where", f.getAbsolutePath());
            }
            call.resolve(r);
        } catch (Exception e) {
            call.reject("Save failed: " + e.getMessage());
        }
    }

    @PluginMethod
    public void openUri(PluginCall call) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse(call.getString("uri", "")), call.getString("mime", "*/*"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            call.reject("No app can open this file: " + e.getMessage());
        }
    }

    // ───────────────────────── self-update ─────────────────────────

    /** Identity of the installed native layer — the web layer compares it with the latest release. */
    @PluginMethod
    public void getNativeInfo(PluginCall call) {
        Context c = getContext();
        JSObject r = new JSObject();
        r.put("nativeHash", c.getString(R.string.owlf_native_hash));
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            r.put("versionName", pi.versionName);
        } catch (Exception ignored) {
        }
        r.put("badBuild", Updater.prefs(c).getString("badBuild", ""));
        r.put("canInstall", Build.VERSION.SDK_INT < 26 || c.getPackageManager().canRequestPackageInstalls());
        call.resolve(r);
    }

    /** The page booted fine — keep the hot-updated web layer. */
    @PluginMethod
    public void webOk(PluginCall call) {
        Updater.webOk(getContext());
        call.resolve();
    }

    /**
     * Downloads the new web layer. reload=true switches to it immediately, otherwise it is used from the next launch.
     * Params: url, build, reload
     */
    @PluginMethod
    public void applyWeb(final PluginCall call) {
        final String url = call.getString("url", "");
        final String build = call.getString("build", "");
        final boolean reload = Boolean.TRUE.equals(call.getBoolean("reload", false));
        if (url.isEmpty() || build.length() < 7) {
            call.reject("Bad parameters");
            return;
        }
        final Context c = getContext();
        new Thread(() -> {
            try {
                String path = Updater.stageWeb(c, url, build, null);
                Updater.activate(c, path, build);
                call.resolve();
                if (reload) getBridge().setServerBasePath(path);
            } catch (Exception e) {
                call.reject("Web update failed: " + e.getMessage());
            }
        }, "owlf-web-update").start();
    }

    /** Downloads the new APK and opens Android's installer. Param: url */
    @PluginMethod
    public void installApk(final PluginCall call) {
        final String url = call.getString("url", "");
        final Context c = getContext();
        if (url.isEmpty()) {
            call.reject("Bad parameters");
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !c.getPackageManager().canRequestPackageInstalls()) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            } catch (Exception ignored) {
            }
            call.reject("NEEDS_PERMISSION");
            return;
        }
        new Thread(() -> {
            try {
                File dir = new File(c.getCacheDir(), "update");
                Updater.deleteRecursive(dir);
                dir.mkdirs();
                File apk = new File(dir, "owlf.apk");
                Updater.download(url, apk, pct -> {
                    JSObject o = new JSObject();
                    o.put("pct", pct);
                    notifyListeners("dlProgress", o);
                });
                Uri u = androidx.core.content.FileProvider.getUriForFile(c, c.getPackageName() + ".fileprovider", apk);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(u, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                c.startActivity(i);
                call.resolve();
            } catch (Exception e) {
                call.reject("Download failed: " + e.getMessage());
            }
        }, "owlf-apk-download").start();
    }

    // ── Phone use (wake / sleep detection): reads screen-on/off history from Android usage stats ──
    private boolean hasUsageAccess() {
        try {
            Context c = getContext();
            android.app.AppOpsManager ops = (android.app.AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int uid = android.os.Process.myUid();
            int mode = Build.VERSION.SDK_INT >= 29
                    ? ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, uid, c.getPackageName())
                    : ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, uid, c.getPackageName());
            return mode == android.app.AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    @PluginMethod
    public void usageAccess(PluginCall call) {
        JSObject o = new JSObject();
        o.put("granted", hasUsageAccess());
        call.resolve(o);
    }

    @PluginMethod
    public void openUsageAccess(PluginCall call) {
        Context c = getContext();
        try {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            i.setData(Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e) {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        }
        call.resolve();
    }

    // Returns screen events: on / off / unlock, plus foreground-app marks ("clk" = clock/alarm/OWLF reminder, "app" = anything else)
    @PluginMethod
    public void screenEvents(PluginCall call) {
        if (!hasUsageAccess()) {
            call.reject("no_access");
            return;
        }
        long from = call.getData().optLong("from", 0L);
        long to = call.getData().optLong("to", System.currentTimeMillis());
        try {
            android.app.usage.UsageStatsManager usm =
                    (android.app.usage.UsageStatsManager) getContext().getSystemService(Context.USAGE_STATS_SERVICE);
            android.app.usage.UsageEvents ev = usm.queryEvents(from, to);
            android.app.usage.UsageEvents.Event e = new android.app.usage.UsageEvents.Event();
            JSArray arr = new JSArray();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int t = e.getEventType();
                String k = null;
                if (t == 15) k = "on";            // SCREEN_INTERACTIVE
                else if (t == 16) k = "off";       // SCREEN_NON_INTERACTIVE
                else if (t == 18) k = "unlock";    // KEYGUARD_HIDDEN
                else if (t == 1) {                 // ACTIVITY_RESUMED
                    String p = e.getPackageName() == null ? "" : e.getPackageName().toLowerCase();
                    String cn = e.getClassName() == null ? "" : e.getClassName();
                    k = (p.contains("clock") || p.contains("alarm") || cn.endsWith("ReminderActivity")) ? "clk" : "app";
                }
                if (k != null) {
                    JSObject o = new JSObject();
                    o.put("t", e.getTimeStamp());
                    o.put("k", k);
                    arr.put(o);
                }
            }
            JSObject res = new JSObject();
            res.put("events", arr);
            call.resolve(res);
        } catch (Exception ex) {
            call.reject("usage_failed: " + ex.getMessage());
        }
    }

    @PluginMethod
    public void minimize(PluginCall call) {
        getActivity().moveTaskToBack(true);
        call.resolve();
    }
}
