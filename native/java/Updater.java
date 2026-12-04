package com.ckj5.owlf;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Self-update helpers.
 *  - Web hot-update: the app's web layer (index.html) is downloaded to filesDir/web/&lt;build&gt; and served by
 *    Capacitor instead of the copy bundled in the APK. The bundled vendor/ and icons are copied next to it.
 *  - APK download for the one-tap installer.
 *  - Rollback: if a hot-updated page never calls webOk() (it crashed on boot), the next launch drops it.
 */
final class Updater {
    private Updater() {}

    static final String PREFS = "owlf_update";
    /** Capacitor's own prefs: the path it serves the web app from (ignored by Capacitor after an APK upgrade). */
    static final String CAP_PREFS = "CapWebViewSettings";
    static final String CAP_KEY = "serverBasePath";

    interface Progress { void onPct(int pct); }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static File webRoot(Context c) {
        return new File(c.getFilesDir(), "web");
    }

    /** Called before the bridge starts: undo a hot-update that never confirmed it booted. */
    static void rollbackIfNeeded(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean("trial", false)) {
            String bad = p.getString("trialBuild", "");
            c.getSharedPreferences(CAP_PREFS, Context.MODE_PRIVATE).edit().remove(CAP_KEY).commit();
            deleteRecursive(webRoot(c));
            p.edit().putBoolean("trial", false).putString("badBuild", bad).putString("webBuild", "").commit();
        }
    }

    static void webOk(Context c) {
        prefs(c).edit().putBoolean("trial", false).apply();
    }

    /** Downloads index.html, assembles a complete web root and returns its path. */
    static String stageWeb(Context c, String url, String build, Progress pr) throws IOException {
        File root = webRoot(c);
        File dir = new File(root, build);
        File tmp = new File(root, build + ".tmp");
        deleteRecursive(tmp);
        if (!tmp.mkdirs()) throw new IOException("Cannot create " + tmp);

        // 1. the new index.html
        File html = new File(tmp, "index.html");
        download(url, html, pr);
        byte[] head = readAll(html);
        String text = new String(head, StandardCharsets.UTF_8);
        if (head.length < 100000 || !text.contains("OWLF Time Log") || !text.contains(build.substring(0, Math.min(7, build.length())))) {
            deleteRecursive(tmp);
            throw new IOException("Downloaded page failed validation");
        }

        // 2. vendor/, icons ... from the APK's bundled web assets
        copyAssets(c.getAssets(), "public", tmp, true);

        // 3. swap in
        deleteRecursive(dir);
        if (!tmp.renameTo(dir)) {
            deleteRecursive(tmp);
            throw new IOException("Cannot activate update");
        }
        // remove older staged versions
        File[] old = root.listFiles();
        if (old != null) for (File f : old) if (!f.equals(dir)) deleteRecursive(f);
        return dir.getAbsolutePath();
    }

    /** Remember the staged build so Capacitor serves it from the next launch on (and arm the rollback). */
    static void activate(Context c, String path, String build) {
        c.getSharedPreferences(CAP_PREFS, Context.MODE_PRIVATE).edit().putString(CAP_KEY, path).commit();
        prefs(c).edit().putBoolean("trial", true).putString("trialBuild", build).putString("webBuild", build).commit();
    }

    static void download(String url, File out, Progress pr) throws IOException {
        File part = new File(out.getParentFile(), out.getName() + ".part");
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setInstanceFollowRedirects(true);
            con.setConnectTimeout(15000);
            con.setReadTimeout(30000);
            con.setRequestProperty("User-Agent", "OWLF-Android");
            int code = con.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            long total = con.getContentLengthLong();
            long done = 0;
            int lastPct = -1;
            try (InputStream in = con.getInputStream(); OutputStream os = new FileOutputStream(part)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    done += n;
                    if (pr != null && total > 0) {
                        int pct = (int) (done * 100 / total);
                        if (pct != lastPct) { lastPct = pct; pr.onPct(pct); }
                    }
                }
            }
            if (total > 0 && done != total) throw new IOException("Incomplete download");
            if (out.exists() && !out.delete()) throw new IOException("Cannot replace " + out);
            if (!part.renameTo(out)) throw new IOException("Cannot save " + out);
        } finally {
            if (con != null) con.disconnect();
            if (part.exists()) part.delete();
        }
    }

    private static byte[] readAll(File f) throws IOException {
        try (InputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }

    private static void copyAssets(AssetManager am, String assetPath, File dest, boolean skipIndex) throws IOException {
        String[] names = am.list(assetPath);
        if (names == null) return;
        for (String n : names) {
            String child = assetPath + "/" + n;
            String[] sub = am.list(child);
            File target = new File(dest, n);
            if (sub != null && sub.length > 0) {
                if (!target.exists() && !target.mkdirs()) throw new IOException("mkdir " + target);
                copyAssets(am, child, target, false);
            } else {
                if (skipIndex && n.equals("index.html")) continue;
                try (InputStream in = am.open(child); OutputStream os = new FileOutputStream(target)) {
                    byte[] buf = new byte[32768];
                    int k;
                    while ((k = in.read(buf)) > 0) os.write(buf, 0, k);
                }
            }
        }
    }

    static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        f.delete();
    }
}
