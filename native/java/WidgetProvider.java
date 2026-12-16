package com.ckj5.owlf;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Locale;

/** Home-screen widget: Now / Next card with a one-tap tick, plus a colored day bar. */
public class WidgetProvider extends AppWidgetProvider {
    static final String ACT_REFRESH = "com.ckj5.owlf.WIDGET_REFRESH";
    static final String ACT_DONE = "com.ckj5.owlf.WIDGET_DONE";

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) m.updateAppWidget(id, build(c, m, id));
        schedule(c);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) {
        m.updateAppWidget(id, build(c, m, id));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (ACT_DONE.equals(a)) {
            markDone(c, i.getStringExtra("id"));
            refreshAll(c);
            return;
        }
        if (ACT_REFRESH.equals(a)) {
            refreshAll(c);
            return;
        }
        super.onReceive(c, i);
    }

    static void refreshAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, WidgetProvider.class));
        for (int id : ids) m.updateAppWidget(id, build(c, m, id));
        schedule(c);
    }

    /** Life blocks: queue "done" for the app (applied next time it runs) and tick it on the widget right away. */
    static void markDone(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        try {
            JSONObject a = new JSONObject();
            a.put("action", "planDone");
            a.put("ref", id);
            Prefs.addPending(c, a);
            JSONObject st = Prefs.state(c);
            JSONArray bl = st.optJSONArray("blocks");
            if (bl != null) {
                for (int k = 0; k < bl.length(); k++) {
                    JSONObject b = bl.optJSONObject(k);
                    if (b != null && id.equals(b.optString("id"))) b.put("d", 1);
                }
                Prefs.putState(c, st.toString());
            }
            if (OwlfPlugin.instance != null) OwlfPlugin.instance.pendingChanged();
        } catch (Exception ignored) {
        }
    }

    private static String hm(int min) {
        return String.format(Locale.US, "%02d:%02d", (min / 60) % 24, min % 60);
    }

    private static int color(String s, int def) {
        try {
            return Color.parseColor(s);
        } catch (Exception e) {
            return def;
        }
    }

    private static Bitmap dayBar(JSONArray bl, int ws, int we, int nowM, int w, int h) {
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Path clip = new Path();
        clip.addRoundRect(new RectF(0, 0, w, h), h / 2f, h / 2f, Path.Direction.CW);
        cv.clipPath(clip);
        p.setColor(Color.parseColor("#2A2F36"));
        cv.drawRect(0, 0, w, h, p);
        float span = Math.max(1, we - ws);
        for (int k = 0; k < bl.length(); k++) {
            JSONObject b = bl.optJSONObject(k);
            if (b == null) continue;
            int s = Math.max(ws, b.optInt("s")), e = Math.min(we, b.optInt("e"));
            if (e <= s) continue;
            int col = color(b.optString("c", "#4f9dff"), Color.parseColor("#4f9dff"));
            boolean done = b.optInt("d") == 1;
            if (done) {
                p.setColor(col);
            } else if (e <= nowM) {
                p.setColor(Color.parseColor("#555B63"));
            } else {
                p.setColor(col);
                p.setAlpha(110);
            }
            cv.drawRect((s - ws) / span * w + 1, 0, (e - ws) / span * w - 1, h, p);
            p.setAlpha(255);
        }
        if (nowM >= ws && nowM <= we) {
            p.setColor(Color.WHITE);
            float x = (nowM - ws) / span * w;
            cv.drawRect(x - 1.5f, 0, x + 1.5f, h, p);
        }
        return bm;
    }

    static RemoteViews build(Context c, AppWidgetManager m, int wid) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_owlf);
        JSONObject st = Prefs.state(c);
        JSONObject run = st.optJSONObject("running");
        Bundle opt = m.getAppWidgetOptions(wid);
        int minW = opt == null ? 250 : opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250);
        boolean compact = minW < 200;

        Calendar cal = Calendar.getInstance();
        int nowM = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.getTime());
        JSONArray bl = today.equals(st.optString("date", "")) ? st.optJSONArray("blocks") : null;
        if (bl == null) bl = new JSONArray();
        String pid = st.optString("pid", "");

        // Pick the block to show: the running one, else the one whose time it is, else the next one
        JSONObject cur = null, nxt = null;
        for (int k = 0; k < bl.length() && cur == null; k++) {
            JSONObject b = bl.optJSONObject(k);
            if (b != null && b.optInt("d") == 0 && !pid.isEmpty() && pid.equals(b.optString("id"))) cur = b;
        }
        for (int k = 0; k < bl.length() && cur == null; k++) {
            JSONObject b = bl.optJSONObject(k);
            if (b != null && b.optInt("d") == 0 && b.optInt("s") <= nowM && nowM < b.optInt("e")) cur = b;
        }
        for (int k = 0; k < bl.length() && nxt == null; k++) {
            JSONObject b = bl.optJSONObject(k);
            if (b != null && b != cur && b.optInt("d") == 0 && b.optInt("s") > nowM) nxt = b;
        }
        JSONObject act = cur != null ? cur : nxt;

        String tag, title, time = "";
        int mode = 0; // 0 hidden, 1 idle, 2 running, 3 done
        boolean timerOnThis = run != null && (cur == null ? act == null : pid.equals(cur.optString("id")));
        if (act != null) {
            int s = act.optInt("s"), e = act.optInt("e");
            title = act.optString("t", "");
            time = hm(s) + "–" + hm(e) + " · " + TimerService.fmt(e - s);
            if (cur != null) {
                tag = timerOnThis ? "IN PROGRESS" : "NOW";
            } else {
                tag = "NEXT · IN " + TimerService.fmt(Math.max(1, s - nowM)).toUpperCase(Locale.US);
            }
            mode = timerOnThis ? 2 : 1;
        } else if (run != null) {
            tag = "TIMER";
            title = run.optString("label", "Timer");
            mode = 2;
        } else if (bl.length() > 0) {
            tag = "ALL DONE";
            title = "Nothing left today";
            mode = 3;
        } else {
            tag = "TODAY";
            title = "Nothing planned";
        }
        v.setTextViewText(R.id.w_tag, tag);
        v.setTextViewText(R.id.w_label, title);
        v.setTextViewText(R.id.w_time, time);

        // Tick button
        v.setViewVisibility(R.id.w_tick, mode == 0 ? View.GONE : View.VISIBLE);
        if (mode == 2) {
            v.setInt(R.id.w_tick, "setBackgroundResource", R.drawable.widget_tick_run);
            v.setTextViewText(R.id.w_tick, "■");
            v.setTextColor(R.id.w_tick, Color.parseColor("#1A1000"));
            v.setOnClickPendingIntent(R.id.w_tick, Notifs.openApp(c, "stop", run == null ? "" : run.optString("ref", ""), 21));
        } else if (mode == 3) {
            v.setInt(R.id.w_tick, "setBackgroundResource", R.drawable.widget_tick_done);
            v.setTextViewText(R.id.w_tick, "✓");
            v.setTextColor(R.id.w_tick, Color.WHITE);
        } else if (mode == 1) {
            v.setInt(R.id.w_tick, "setBackgroundResource", R.drawable.widget_tick_idle);
            v.setTextColor(R.id.w_tick, Color.parseColor("#9AA0A6"));
            String k = act.optString("k", "l"), id = act.optString("id", "");
            if ("w".equals(k)) {
                v.setTextViewText(R.id.w_tick, "▶");
                v.setOnClickPendingIntent(R.id.w_tick, Notifs.openApp(c, "planStart", id, 22));
            } else if ("x".equals(k)) {
                v.setTextViewText(R.id.w_tick, "▶");
                v.setOnClickPendingIntent(R.id.w_tick, Notifs.openApp(c, "planOpen", id, 23));
            } else {
                v.setTextViewText(R.id.w_tick, "");
                Intent di = new Intent(c, WidgetProvider.class).setAction(ACT_DONE).putExtra("id", id);
                v.setOnClickPendingIntent(R.id.w_tick, PendingIntent.getBroadcast(c, 33, di, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            }
        }

        // Timer chronometer
        if (run != null) {
            long start = run.optLong("start", System.currentTimeMillis());
            v.setViewVisibility(R.id.w_chrono, View.VISIBLE);
            v.setChronometer(R.id.w_chrono, SystemClock.elapsedRealtime() - (System.currentTimeMillis() - start), null, true);
            v.setTextViewText(R.id.w_btn1, "■ Stop");
            v.setOnClickPendingIntent(R.id.w_btn1, Notifs.openApp(c, "stop", run.optString("ref", ""), 24));
        } else {
            v.setViewVisibility(R.id.w_chrono, View.GONE);
            v.setChronometer(R.id.w_chrono, SystemClock.elapsedRealtime(), null, false);
            v.setTextViewText(R.id.w_btn1, "▶ Work");
            v.setOnClickPendingIntent(R.id.w_btn1, Notifs.openApp(c, "work", null, 25));
        }

        // Free time today (not covered by any block) + work progress
        int ws = st.optInt("ws", 360), we = st.optInt("we", 1440);
        ArrayList<int[]> iv = new ArrayList<>();
        for (int k = 0; k < bl.length(); k++) {
            JSONObject b = bl.optJSONObject(k);
            if (b == null) continue;
            int s = Math.max(ws, b.optInt("s")), e = Math.min(we, b.optInt("e"));
            if (e > s) iv.add(new int[]{s, e});
        }
        Collections.sort(iv, new Comparator<int[]>() {
            @Override
            public int compare(int[] a, int[] b) {
                return a[0] - b[0];
            }
        });
        int used = 0, edge = ws;
        for (int[] x : iv) {
            if (x[1] > edge) {
                used += x[1] - Math.max(x[0], edge);
                edge = x[1];
            }
        }
        int free = Math.max(0, (we - ws) - used);
        int workMin = st.optInt("workMin", 0), workTarget = st.optInt("workTarget", 0);
        StringBuilder prog = new StringBuilder();
        if (!compact) {
            prog.append("Work ").append(TimerService.fmt(workMin));
            if (workTarget > 0) prog.append("/").append(TimerService.fmt(workTarget));
            prog.append("  ·  ");
        }
        prog.append("Free ").append(TimerService.fmt(free));
        v.setTextViewText(R.id.w_progress, prog.toString());

        // Next line + shortcut buttons only when there's room
        String nextLine = "";
        if (act != null && nxt != null && act != nxt) nextLine = "Next · " + hm(nxt.optInt("s")) + " " + nxt.optString("t", "");
        else if (act == null) nextLine = "";
        v.setTextViewText(R.id.w_next, nextLine);
        v.setViewVisibility(R.id.w_next, (compact || nextLine.isEmpty()) ? View.GONE : View.VISIBLE);
        v.setViewVisibility(R.id.w_btns, compact ? View.GONE : View.VISIBLE);

        // Day bar
        float d = c.getResources().getDisplayMetrics().density;
        int bw = Math.min(1000, Math.max(300, (int) (minW * d))), bh = Math.max(12, (int) (12 * d));
        try {
            v.setImageViewBitmap(R.id.w_bar, dayBar(bl, ws, we, nowM, bw, bh));
        } catch (Exception ignored) {
        }

        v.setOnClickPendingIntent(R.id.w_btn2, Notifs.openApp(c, "workout", null, 26));
        v.setOnClickPendingIntent(R.id.w_btn3, Notifs.openApp(c, "plan", null, 27));
        v.setOnClickPendingIntent(R.id.w_btn4, Notifs.openApp(c, "todo", null, 28));
        v.setOnClickPendingIntent(R.id.w_top, Notifs.openApp(c, null, null, 29));
        return v;
    }

    /** Wake the widget at the next block start/end so "Now" stays right while the app is closed. */
    static void schedule(Context c) {
        try {
            JSONObject st = Prefs.state(c);
            Calendar cal = Calendar.getInstance();
            int nowM = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.getTime());
            int best = 24 * 60 + 1; // default: just after midnight
            JSONArray bl = today.equals(st.optString("date", "")) ? st.optJSONArray("blocks") : null;
            if (bl != null) {
                for (int k = 0; k < bl.length(); k++) {
                    JSONObject b = bl.optJSONObject(k);
                    if (b == null) continue;
                    int s = b.optInt("s"), e = b.optInt("e");
                    if (s > nowM && s < best) best = s;
                    if (e > nowM && e < best) best = e;
                }
            }
            Calendar t = Calendar.getInstance();
            t.set(Calendar.HOUR_OF_DAY, 0);
            t.set(Calendar.MINUTE, 0);
            t.set(Calendar.SECOND, 0);
            t.set(Calendar.MILLISECOND, 0);
            t.add(Calendar.MINUTE, best);
            Intent i = new Intent(c, WidgetProvider.class).setAction(ACT_REFRESH);
            PendingIntent pi = PendingIntent.getBroadcast(c, 40, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.setAndAllowWhileIdle(AlarmManager.RTC, t.getTimeInMillis(), pi);
        } catch (Exception ignored) {
        }
    }
}
