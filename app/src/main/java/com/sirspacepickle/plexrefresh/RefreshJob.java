package com.sirspacepickle.plexrefresh;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.text.TextUtils;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Background check: scan the chosen libraries, wait for Plex to finish, notify about new items. */
public class RefreshJob extends JobService {
    volatile boolean stopped;

    @Override public boolean onStartJob(JobParameters p) {
        stopped = false;
        final boolean manual = p.getJobId() == Plex.JOB_NOW;
        Plex.log(this, "⏱ " + (manual ? "Manual" : "Auto") + " check started");
        new Thread(() -> {
            try { run(manual); }
            catch (Exception e) {
                Plex.log(this, "⚠ " + (manual ? "Manual" : "Auto") + " check failed: " + Plex.friendly(e));
                Plex.prefs(this).edit().putString("last_result", "⚠ Last check failed: " + Plex.friendly(e)).apply();
            } finally {
                if (!manual) Plex.prefs(this).edit().putLong("last_auto", System.currentTimeMillis()).apply();
                jobFinished(p, false);
            }
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) {
        stopped = true;
        Plex.log(this, "⚠ Android interrupted the " + (p.getJobId() == Plex.JOB_NOW ? "manual" : "auto") + " check (battery saving?)");
        return false;
    }

    void run(boolean manual) throws Exception {
        SharedPreferences pr = Plex.prefs(this);
        String tag = manual ? "Manual check" : "Auto check";
        String token = pr.getString("srv_token", null);
        String name = pr.getString("srv_name", "server");
        List<String> uris = Plex.list(new JSONArray(pr.getString("srv_uris", "[]")));
        JSONArray libsJ = new JSONArray(pr.getString("sel_libs", "[]"));
        List<String[]> libs = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < libsJ.length(); i++) {
            JSONArray a = libsJ.getJSONArray(i);
            libs.add(new String[]{a.getString(0), a.getString(1), a.getString(2)});
            keys.add(a.getString(0));
        }
        if (token == null || uris.isEmpty() || libs.isEmpty()) {
            Plex.log(this, "⏱ " + tag + " skipped: open the app and pick a server and libraries");
            return;
        }

        String uri = Plex.pickUri(this, uris, token, null);
        if (uri == null) {
            Plex.log(this, "⚠ " + tag + ": couldn't reach " + name);
            pr.edit().putString("last_result", "⚠ Last check couldn't reach " + name + ".").apply();
            return;
        }
        if (!uri.equals(uris.get(0))) { // remember the address that worked
            uris.remove(uri);
            uris.add(0, uri);
            pr.edit().putString("srv_uris", new JSONArray(uris).toString()).apply();
        }

        long start = System.currentTimeMillis();
        for (String[] lib : libs)
            Plex.http(this, "GET", uri + "/library/sections/" + lib[0] + "/refresh", token, 8000, 15000);

        boolean saw = false;
        for (int polls = 1; polls <= 120 && !stopped; polls++) { // up to ~8 minutes
            Thread.sleep(4000);
            boolean any = false;
            try {
                for (String[] s : Plex.sections(this, uri, token))
                    if (keys.contains(s[0]) && s[3].equals("true")) any = true;
            } catch (Exception e) { continue; }
            if (any) saw = true;
            else if (saw || polls >= 3) break;
        }
        if (stopped) { Plex.log(this, "⚠ " + tag + " was stopped by Android before it finished"); return; }
        long secs = Math.max(1, (System.currentTimeMillis() - start) / 1000);

        Plex.NewResult r = Plex.newSince(this, uri, token, libs, start / 1000 - 5);
        if (r.summary.isEmpty()) {
            Plex.log(this, "⏱ " + tag + " on " + name + " (" + secs + "s) — nothing new");
            pr.edit().putString("last_result", "✅ Last check: nothing new.").apply();
        } else {
            String sum = TextUtils.join(", ", r.summary);
            Plex.log(this, "⏱ " + tag + " on " + name + " (" + secs + "s)\n" + TextUtils.join("\n", r.lines));
            pr.edit().putString("last_result", "✨ Last check: " + sum + ".").apply();
            if (pr.getBoolean("notify", true)) notifyNew(Plex.headline(name, r), r.items);
        }
    }

    void notifyNew(String title, List<String> items) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("new_content", "New content", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "new_content") : new Notification.Builder(this);
        List<String> shown = items.subList(0, Math.min(items.size(), 8));
        String body = TextUtils.join("\n", shown) + (items.size() > shown.size() ? "\n+" + (items.size() - shown.size()) + " more" : "");
        b.setSmallIcon(R.drawable.ic_refresh)
                .setColor(Color.parseColor("#E5A00D"))
                .setContentTitle(title)
                .setContentText(TextUtils.join(", ", shown))
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true);
        nm.notify((int) (System.currentTimeMillis() / 1000), b.build());
    }
}
