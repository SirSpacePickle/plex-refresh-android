package com.sirspacepickle.plexrefresh;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Shared Plex helpers used by both the screen and the background job. */
final class Plex {
    static final String PRODUCT = "Plex Refresh";
    static final int JOB_HOURLY = 1, JOB_NOW = 2, JOB_AUTO = 3;
    static final long HOUR = 60 * 60 * 1000L;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("plex", Context.MODE_PRIVATE);
    }

    static String clientId(Context c) {
        SharedPreferences p = prefs(c);
        String id = p.getString("clientId", null);
        if (id == null) { id = UUID.randomUUID().toString(); p.edit().putString("clientId", id).apply(); }
        return id;
    }

    static class HttpErr extends IOException {
        final int code;
        HttpErr(int c) { super("HTTP " + c); code = c; }
    }

    static String http(Context ctx, String method, String url, String token, int connectMs, int readMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("X-Plex-Client-Identifier", clientId(ctx));
            c.setRequestProperty("X-Plex-Product", PRODUCT);
            c.setRequestProperty("X-Plex-Version", "1.0");
            c.setRequestProperty("X-Plex-Platform", "Android");
            c.setRequestProperty("X-Plex-Device", Build.MODEL);
            c.setRequestProperty("X-Plex-Device-Name", PRODUCT + " (" + Build.MODEL + ")");
            if (token != null) c.setRequestProperty("X-Plex-Token", token);
            if (method.equals("POST")) { c.setDoOutput(true); OutputStream os = c.getOutputStream(); os.close(); }
            int code = c.getResponseCode();
            if (code >= 400) throw new HttpErr(code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    /** {key, title, type, refreshing, scannedAt} */
    static List<String[]> sections(Context c, String uri, String token) throws Exception {
        JSONObject mc = new JSONObject(http(c, "GET", uri + "/library/sections", token, 8000, 15000)).getJSONObject("MediaContainer");
        JSONArray d = mc.optJSONArray("Directory");
        List<String[]> out = new ArrayList<>();
        if (d != null) for (int i = 0; i < d.length(); i++) {
            JSONObject o = d.getJSONObject(i);
            out.add(new String[]{o.optString("key"), o.optString("title"), o.optString("type"),
                    String.valueOf(o.optBoolean("refreshing")), String.valueOf(o.optLong("scannedAt", 0))});
        }
        return out;
    }

    /** Tries all addresses at once; returns the first that answers, or null. */
    static String pickUri(Context c, List<String> uris, String token, List<String> errors) throws InterruptedException {
        final Object lock = new Object();
        final String[] win = {null};
        final int[] done = {0};
        for (String u : uris) {
            new Thread(() -> {
                try {
                    http(c, "GET", u + "/identity", token, 4000, 6000);
                    synchronized (lock) { if (win[0] == null) win[0] = u; lock.notifyAll(); }
                } catch (Exception e) {
                    if (errors != null) synchronized (errors) { errors.add(u + " → " + friendly(e)); }
                    synchronized (lock) { done[0]++; lock.notifyAll(); }
                }
            }).start();
        }
        long end = System.currentTimeMillis() + 12000;
        synchronized (lock) {
            while (win[0] == null && done[0] < uris.size()) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                lock.wait(left);
            }
            return win[0];
        }
    }

    static class NewResult {
        final List<String> summary = new ArrayList<>(); // "2 new movies"
        final List<String> lines = new ArrayList<>();   // log lines per library
        final List<String> items = new ArrayList<>();   // one line per movie / show / album for notifications
        final List<String[]> entries = new ArrayList<>(); // {kind, name, detail, count}
    }

    /** Looks for items added since sinceSec in the given libraries ({key,title,type,...}). */
    static NewResult newSince(Context c, String uri, String token, List<String[]> libs, long sinceSec) throws Exception {
        NewResult r = new NewResult();
        for (String[] lib : libs) {
            String type = lib[2];
            int plexType;
            String noun;
            if (type.equals("movie")) { plexType = 1; noun = "movie"; }
            else if (type.equals("show")) { plexType = 4; noun = "episode"; }
            else if (type.equals("artist")) { plexType = 9; noun = "album"; }
            else continue;
            JSONObject mc = new JSONObject(http(c, "GET", uri + "/library/sections/" + lib[0]
                    + "/all?type=" + plexType + "&sort=addedAt:desc&X-Plex-Container-Start=0&X-Plex-Container-Size=200",
                    token, 8000, 20000)).getJSONObject("MediaContainer");
            JSONArray md = mc.optJSONArray("Metadata");
            int count = 0;
            List<String> parts = new ArrayList<>();
            LinkedHashMap<String, List<int[]>> shows = new LinkedHashMap<>();
            if (md != null) for (int i = 0; i < md.length(); i++) {
                JSONObject m = md.getJSONObject(i);
                if (m.optLong("addedAt", 0) < sinceSec) break;
                count++;
                if (plexType == 1) {
                    int y = m.optInt("year", 0);
                    String t = m.optString("title") + (y > 0 ? " (" + y + ")" : "");
                    parts.add(t);
                    r.entries.add(new String[]{"movie", t, "", "1"});
                } else if (plexType == 4) {
                    String show = m.optString("grandparentTitle", "?");
                    if (!shows.containsKey(show)) shows.put(show, new ArrayList<>());
                    shows.get(show).add(new int[]{m.optInt("parentIndex", 0), m.optInt("index", 0)});
                } else {
                    String t = m.optString("parentTitle", "?") + " – " + m.optString("title");
                    parts.add(t);
                    r.entries.add(new String[]{"album", t, "", "1"});
                }
            }
            if (count == 0) continue;
            if (plexType == 4) for (Map.Entry<String, List<int[]>> e : shows.entrySet()) {
                int n = e.getValue().size();
                String eps = compressEpisodes(e.getValue());
                parts.add(e.getKey() + " " + eps + (n > 1 ? " (" + n + " episodes)" : ""));
                r.entries.add(new String[]{"show", e.getKey(), eps, String.valueOf(n)});
            }
            String counted = count + " new " + noun + (count == 1 ? "" : "s");
            r.summary.add(counted);
            int shown = Math.min(parts.size(), 10);
            StringBuilder sb = new StringBuilder("  + " + lib[1] + ": " + counted + " — ");
            sb.append(TextUtils.join("; ", parts.subList(0, shown)));
            if (parts.size() > shown) sb.append("; +").append(parts.size() - shown).append(" more");
            r.lines.add(sb.toString());
            r.items.addAll(parts);
        }
        return r;
    }

    /** Sorts episodes and joins consecutive ones: S08E01–E28, S09E01, E03 */
    static String compressEpisodes(List<int[]> eps) {
        List<int[]> l = new ArrayList<>(eps);
        Collections.sort(l, (x, y) -> x[0] != y[0] ? Integer.compare(x[0], y[0]) : Integer.compare(x[1], y[1]));
        List<String> out = new ArrayList<>();
        int prevSeason = Integer.MIN_VALUE;
        int i = 0;
        while (i < l.size()) {
            int season = l.get(i)[0], start = l.get(i)[1], end = start;
            int j = i + 1;
            while (j < l.size() && l.get(j)[0] == season && l.get(j)[1] <= end + 1) { end = Math.max(end, l.get(j)[1]); j++; }
            String part = (season != prevSeason ? String.format(Locale.US, "S%02dE%02d", season, start)
                    : String.format(Locale.US, "E%02d", start))
                    + (end > start ? String.format(Locale.US, "–E%02d", end) : "");
            out.add(part);
            prevSeason = season;
            i = j;
        }
        return TextUtils.join(", ", out);
    }

    /** A specific title when only one or two things were added, otherwise a summary. */
    static String headline(String server, NewResult r) {
        if (r.entries.size() == 1) {
            String[] e = r.entries.get(0);
            switch (e[0]) {
                case "movie": return "New movie added: " + e[1];
                case "album": return "New album added: " + e[1];
                default:
                    int n = Integer.parseInt(e[3]);
                    return n == 1 ? "New episode of " + e[1] + ": " + e[2] : n + " new episodes of " + e[1] + " (" + e[2] + ")";
            }
        }
        if (r.entries.size() == 2) {
            return describe(r.entries.get(0)) + " and " + describe(r.entries.get(1)) + " added";
        }
        return "New on " + server + ": " + TextUtils.join(", ", r.summary);
    }

    static String describe(String[] e) {
        if (e[0].equals("show")) {
            int n = Integer.parseInt(e[3]);
            return n == 1 ? e[1] + " " + e[2] : n + " episodes of " + e[1];
        }
        return e[1];
    }

    static void log(Context c, String msg) {
        SharedPreferences p = prefs(c);
        String line = new SimpleDateFormat("d MMM HH:mm:ss", Locale.getDefault()).format(new Date()) + "  " + msg;
        synchronized (Plex.class) {
            try {
                JSONArray old = new JSONArray(p.getString("log", "[]"));
                JSONArray neu = new JSONArray();
                neu.put(line);
                for (int i = 0; i < old.length() && i < 199; i++) neu.put(old.getString(i));
                p.edit().putString("log", neu.toString()).commit();
            } catch (Exception ignored) {}
        }
    }

    static String friendly(Exception e) {
        if (e instanceof UnknownHostException) return "address not found (DNS)";
        if (e instanceof SocketTimeoutException) return "timed out";
        if (e instanceof java.net.ConnectException) return "refused / unreachable";
        if (e instanceof javax.net.ssl.SSLException) return "secure connection failed";
        if (e instanceof HttpErr && ((HttpErr) e).code == 401) return "Plex refused access (401)";
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    static JobScheduler jobs(Context c) {
        return (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
    }

    /** Turns hourly checks on/off. Returns null on success, or an error message. */
    static String scheduleHourly(Context c, boolean on) {
        jobs(c).cancel(JOB_HOURLY); // old JobScheduler-based schedule from earlier versions
        android.app.AlarmManager am = (android.app.AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (!on) {
            am.cancel(alarmIntent(c));
            prefs(c).edit().remove("next_auto").apply();
            return null;
        }
        try { armAlarm(c); return null; }
        catch (Exception e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); }
    }

    /** Sets the next hourly alarm. Allowed to fire while the phone is idle (may drift a few minutes). */
    static void armAlarm(Context c) {
        android.app.AlarmManager am = (android.app.AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        long at = nextRoundHour(System.currentTimeMillis());
        if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, alarmIntent(c));
        else am.set(android.app.AlarmManager.RTC_WAKEUP, at, alarmIntent(c));
        prefs(c).edit().putLong("next_auto", at).apply();
    }

    /** The next whole hour (e.g. 02:00) at least 5 minutes from now, in local time. */
    static long nextRoundHour(long now) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(now + 5 * 60 * 1000L);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        cal.add(java.util.Calendar.HOUR_OF_DAY, 1);
        return cal.getTimeInMillis();
    }

    /** Re-arms only if the alarm is missing or overdue (e.g. after an app update), without resetting a healthy schedule. */
    static void ensureArmed(Context c) {
        if (!prefs(c).getBoolean("auto", false)) return;
        jobs(c).cancel(JOB_HOURLY);
        long next = prefs(c).getLong("next_auto", 0);
        boolean exists = android.app.PendingIntent.getBroadcast(c, 0, new android.content.Intent(c, AlarmReceiver.class),
                android.app.PendingIntent.FLAG_NO_CREATE | android.app.PendingIntent.FLAG_IMMUTABLE) != null;
        if (!exists || next < System.currentTimeMillis() - 10 * 60 * 1000L) armAlarm(c);
    }

    static android.app.PendingIntent alarmIntent(Context c) {
        return android.app.PendingIntent.getBroadcast(c, 0, new android.content.Intent(c, AlarmReceiver.class),
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void startCheck(Context c, int id) throws Exception {
        jobs(c).schedule(new JobInfo.Builder(id, new ComponentName(c, RefreshJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(0)
                .build());
    }

    static void runNow(Context c) throws Exception { startCheck(c, JOB_NOW); }

    static List<String> list(JSONArray a) {
        List<String> l = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) l.add(a.optString(i));
        return l;
    }

}
