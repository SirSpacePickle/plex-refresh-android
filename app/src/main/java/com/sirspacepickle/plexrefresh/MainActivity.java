package com.sirspacepickle.plexrefresh;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends Activity {
    static final String PRODUCT = "Plex Refresh";
    static final int ACCENT = Color.parseColor("#E5A00D");
    static final int BG = Color.parseColor("#121212");
    static final int SURFACE = Color.parseColor("#1E1E1E");
    static final int SURFACE2 = Color.parseColor("#2C2C2C");

    SharedPreferences prefs;
    String clientId;
    final Handler h = new Handler(Looper.getMainLooper());

    TextView status, codeView;
    LinearLayout loginBox, mainBox, libsBox;
    Spinner serverSpinner;
    Button refreshBtn;
    android.widget.ProgressBar refreshSpin;
    boolean busy = false;
    LinearLayout manualBox;
    TextView logView;
    TextView autoInfo;
    LinearLayout batteryBox;
    Button signOutBtn;
    long scanStart = 0;
    List<String[]> scanLibs = new ArrayList<>();
    android.widget.EditText manualField;

    final List<Server> servers = new ArrayList<>();
    Server current;
    final List<CheckBox> checks = new ArrayList<>();
    final List<String[]> libs = new ArrayList<>(); // {key, title, type, refreshing}

    int pinId = -1;
    boolean polling = false, watching = false, sawScanning = false;
    int watchCount = 0;

    static class Server {
        String name, id, token, uri;
        final List<String> uris = new ArrayList<>();
        public String toString() { return name; }
    }

    static class HttpErr extends IOException {
        final int code;
        HttpErr(int c) { super("HTTP " + c); code = c; }
    }

    interface Job { void run() throws Exception; }

    // ---------- UI ----------
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("plex", MODE_PRIVATE);
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try { prefs.edit().putString("crash", android.util.Log.getStackTraceString(e)).commit(); } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
        String crash = prefs.getString("crash", null);
        if (crash != null) {
            String[] ln = crash.split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < ln.length && i < 12; i++) sb.append(i == 0 ? "" : "\n").append(ln[i].trim());
            Plex.log(this, "💥 The app crashed last time:\n" + sb);
            prefs.edit().remove("crash").apply();
        }
        clientId = prefs.getString("clientId", null);
        if (clientId == null) {
            clientId = UUID.randomUUID().toString();
            prefs.edit().putString("clientId", clientId).apply();
        }

        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.setBackgroundColor(BG);
        LinearLayout root = vbox();
        root.setPadding(dp(16), dp(20), dp(16), dp(24));
        scroll.addView(root);

        TextView title = text("Plex Refresh", 32, true);
        title.setTextColor(ACCENT);
        title.setPadding(dp(4), dp(8), 0, dp(16));
        root.addView(title);

        // Status card
        LinearLayout statusCard = card(root);
        statusCard.setBackground(rounded(Color.parseColor("#2A2412"), 20));
        status = text("", 15, false);
        status.setTextColor(Color.parseColor("#F3E7C4"));
        statusCard.addView(status);

        // Login card
        loginBox = card(root);
        loginBox.addView(label("LINK YOUR PLEX ACCOUNT"));
        codeView = text("", 52, true);
        codeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeView.setGravity(Gravity.CENTER);
        codeView.setTextColor(ACCENT);
        codeView.setLetterSpacing(0.15f);
        codeView.setPadding(0, dp(12), 0, dp(16));
        loginBox.addView(codeView);
        Button openLink = primary("Open plex.tv/link");
        openLink.setOnClickListener(v -> openUrl("https://plex.tv/link"));
        loginBox.addView(openLink, fullWidth(52, 0));
        Button newCode = tonal("Get a new code");
        newCode.setOnClickListener(v -> startLogin());
        loginBox.addView(newCode, fullWidth(48, 10));

        // Main section
        mainBox = vbox();
        root.addView(mainBox);

        LinearLayout serverCard = card(mainBox);
        serverCard.addView(label("SERVER"));
        LinearLayout serverRow = new LinearLayout(this);
        serverRow.setOrientation(LinearLayout.HORIZONTAL);
        serverRow.setGravity(Gravity.CENTER_VERTICAL);
        serverSpinner = new Spinner(this);
        serverSpinner.setPopupBackgroundDrawable(rounded(SURFACE2, 16));
        LinearLayout spinBox = new LinearLayout(this);
        spinBox.setBackground(rounded(SURFACE2, 24));
        spinBox.setPadding(dp(4), 0, dp(4), 0);
        spinBox.setGravity(Gravity.CENTER_VERTICAL);
        spinBox.addView(serverSpinner, new LinearLayout.LayoutParams(-1, -2));
        serverRow.addView(spinBox, new LinearLayout.LayoutParams(0, dp(48), 1f));
        android.widget.ImageButton reload = new android.widget.ImageButton(this);
        reload.setImageResource(R.drawable.ic_refresh);
        reload.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        reload.setPadding(0, 0, 0, 0);
        reload.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.parseColor("#33FFFFFF")), rounded(SURFACE2, 100), rounded(Color.WHITE, 100)));
        reload.setContentDescription("Reload servers");
        reload.setOnClickListener(v -> loadServers());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(dp(48), dp(48));
        rp.leftMargin = dp(10);
        serverRow.addView(reload, rp);
        serverCard.addView(serverRow);

        manualBox = vbox();
        manualBox.setVisibility(View.GONE);
        manualBox.setPadding(0, dp(14), 0, 0);
        serverCard.addView(manualBox);
        manualBox.addView(label("SERVER ADDRESS"));
        manualField = new android.widget.EditText(this);
        manualField.setSingleLine(true);
        manualField.setHint("192.168.1.20:32400");
        manualField.setHintTextColor(Color.parseColor("#757575"));
        manualField.setTextColor(Color.WHITE);
        manualField.setBackground(rounded(SURFACE2, 24));
        manualField.setPadding(dp(18), 0, dp(18), 0);
        manualField.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        manualBox.addView(manualField, fullWidth(48, 0));
        Button manualBtn = tonal("Connect to this address");
        manualBtn.setOnClickListener(v -> connectManual());
        manualBox.addView(manualBtn, fullWidth(48, 10));

        LinearLayout libCard = card(mainBox);
        libCard.addView(label("LIBRARIES"));
        libsBox = vbox();
        libCard.addView(libsBox);

        refreshBtn = primary("Refresh libraries");
        refreshBtn.setTextSize(19);
        refreshBtn.setOnClickListener(v -> refresh());
        android.widget.FrameLayout refreshFrame = new android.widget.FrameLayout(this);
        refreshFrame.addView(refreshBtn, new android.widget.FrameLayout.LayoutParams(-1, -1));
        refreshSpin = new android.widget.ProgressBar(this);
        refreshSpin.setIndeterminate(true);
        refreshSpin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#1A1A1A")));
        refreshSpin.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams sp = new android.widget.FrameLayout.LayoutParams(dp(26), dp(26),
                Gravity.CENTER_VERTICAL | Gravity.START);
        sp.leftMargin = dp(26);
        refreshFrame.addView(refreshSpin, sp);
        mainBox.addView(refreshFrame, fullWidth(64, 4));

        LinearLayout autoCard = card(mainBox);
        ((LinearLayout.LayoutParams) autoCard.getLayoutParams()).topMargin = dp(16);
        autoCard.addView(label("AUTOMATIC"));
        android.widget.Switch autoSw = toggle("Refresh every hour");
        autoSw.setChecked(prefs.getBoolean("auto", false));
        android.widget.Switch notifySw = toggle("Notify me about new content");
        notifySw.setChecked(prefs.getBoolean("notify", true));
        autoSw.setOnCheckedChangeListener((v, on) -> {
            try {
                prefs.edit().putBoolean("auto", on).apply();
                String err = Plex.scheduleHourly(this, on);
                if (err != null && on && err.startsWith("Scheduled")) addLog("⚠ " + err);
                else if (err != null) {
                    addLog("⚠ Couldn't schedule hourly refresh: " + err);
                    setStatus("⚠ Couldn't turn on hourly refresh:\n" + err);
                    prefs.edit().putBoolean("auto", false).apply();
                    v.setChecked(false);
                    return;
                }
                addLog(on ? "Hourly auto refresh turned on" : "Hourly auto refresh turned off");
                if (on && notifySw.isChecked()) ensureNotifPermission();
                updateAutoInfo();
            } catch (Exception e) {
                addLog("⚠ Hourly toggle error: " + android.util.Log.getStackTraceString(e));
                setStatus("⚠ " + e);
            }
        });
        notifySw.setOnCheckedChangeListener((v, on) -> {
            prefs.edit().putBoolean("notify", on).apply();
            if (on) ensureNotifPermission();
        });
        autoCard.addView(autoSw);
        autoCard.addView(notifySw);
        autoInfo = text("", 13, false);
        autoInfo.setTextColor(Color.parseColor("#9E9E9E"));
        autoInfo.setPadding(0, dp(6), 0, dp(4));
        autoCard.addView(autoInfo);
        batteryBox = vbox();
        batteryBox.setBackground(rounded(Color.parseColor("#3A2A12"), 16));
        batteryBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView bw = text("⚠ Your phone is limiting this app in the background, so hourly checks may not run until you open it.", 14, false);
        bw.setTextColor(Color.parseColor("#F3E7C4"));
        batteryBox.addView(bw);
        Button allow = primary("Allow background running");
        allow.setTextSize(14);
        allow.setOnClickListener(v -> requestBatteryExemption());
        batteryBox.addView(allow, fullWidth(40, 10));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = dp(8);
        autoCard.addView(batteryBox, bp);
        batteryBox.setVisibility(View.GONE);
        Button runNow = tonal("Run a background check now");
        runNow.setOnClickListener(v -> {
            if (prefs.getBoolean("notify", true)) ensureNotifPermission();
            try {
                Plex.runNow(this);
                setStatus("Background check started. You'll get a notification if anything new turns up.");
            } catch (Exception e) {
                addLog("⚠ Couldn't start background check: " + e);
                setStatus("⚠ " + e);
            }
        });
        autoCard.addView(runNow, fullWidth(44, 8));
        updateAutoInfo();
        try { Plex.ensureArmed(this); } catch (Exception ignored) {} // fix a missing schedule without resetting it

        // Log card
        LinearLayout logCard = card(root);
        ((LinearLayout.LayoutParams) logCard.getLayoutParams()).topMargin = dp(16);
        LinearLayout logHead = new LinearLayout(this);
        logHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView lh = label("LOG");
        lh.setPadding(0, 0, 0, 0);
        logHead.addView(lh, new LinearLayout.LayoutParams(0, -2, 1f));
        Button clear = tonal("Clear");
        clear.setTextSize(13);
        clear.setOnClickListener(v -> { prefs.edit().remove("log").apply(); renderLog(); });
        logHead.addView(clear, new LinearLayout.LayoutParams(-2, dp(36)));
        logCard.addView(logHead);
        logView = text("", 12, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextColor(Color.parseColor("#BDBDBD"));
        logView.setLineSpacing(dp(3), 1f);
        logView.setPadding(0, dp(10), 0, 0);
        logView.setTextIsSelectable(true);
        logCard.addView(logView);

        signOutBtn = outlined("Sign out");
        signOutBtn.setOnClickListener(v -> signOut());
        root.addView(signOutBtn, fullWidth(48, 20));
        renderLog();

        setContentView(scroll);

        serverSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                if (pos < 0 || pos >= servers.size()) return;
                Server s = servers.get(pos);
                if (current != null && current.id.equals(s.id)) return;
                prefs.edit().putString("server", s.id).apply();
                connect(s);
            }
            public void onNothingSelected(AdapterView<?> a) {}
        });

        if (token() == null) startLogin(); else loadServers();
    }

    @Override protected void onDestroy() {
        polling = false;
        watching = false;
        super.onDestroy();
    }

    // ---------- Sign-in (plex.tv/link PIN flow) ----------
    void startLogin() {
        polling = false;
        loginBox.setVisibility(View.VISIBLE);
        mainBox.setVisibility(View.GONE);
        if (signOutBtn != null) signOutBtn.setVisibility(View.GONE);
        codeView.setText("…");
        setStatus("Getting a link code…");
        bg(() -> {
            JSONObject p = new JSONObject(http("POST", "https://plex.tv/api/v2/pins", null));
            int id = p.getInt("id");
            String code = p.getString("code");
            ui(() -> {
                pinId = id;
                codeView.setText(code);
                setStatus("On any phone or computer, go to plex.tv/link, sign in, and enter this code.");
                polling = true;
                h.postDelayed(this::poll, 2000);
            });
        });
    }

    void poll() {
        if (!polling) return;
        final int id = pinId;
        new Thread(() -> {
            try {
                JSONObject p = new JSONObject(http("GET", "https://plex.tv/api/v2/pins/" + id, null));
                String t = p.isNull("authToken") ? "" : p.optString("authToken", "");
                ui(() -> {
                    if (!polling || id != pinId) return;
                    if (!t.isEmpty()) {
                        polling = false;
                        prefs.edit().putString("token", t).apply();
                        addLog("Linked to Plex account");
                        loadServers();
                    } else {
                        h.postDelayed(this::poll, 2000);
                    }
                });
            } catch (HttpErr e) {
                if (e.code == 404) {
                    ui(() -> {
                        if (id != pinId) return;
                        polling = false;
                        codeView.setText("—");
                        setStatus("That code expired. Tap “Get a new code”.");
                    });
                } else ui(() -> h.postDelayed(this::poll, 4000));
            } catch (Exception e) {
                ui(() -> h.postDelayed(this::poll, 4000));
            }
        }).start();
    }

    void signOut() {
        addLog("Signed out");
        polling = false;
        watching = false;
        prefs.edit().remove("token").remove("server").apply();
        servers.clear();
        current = null;
        startLogin();
    }

    // ---------- Servers ----------
    void loadServers() {
        loginBox.setVisibility(View.GONE);
        mainBox.setVisibility(View.VISIBLE);
        if (signOutBtn != null) signOutBtn.setVisibility(View.VISIBLE);
        setRefreshEnabled(false);
        libsBox.removeAllViews();
        setStatus("Finding your Plex servers…");
        bg(() -> {
            String body;
            try {
                body = http("GET", "https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1", token());
            } catch (HttpErr e) {
                if (e.code == 401) {
                    ui(() -> { signOut(); setStatus("Your Plex sign-in expired. Link the app again."); });
                    return;
                }
                throw e;
            }
            JSONArray arr = new JSONArray(body);
            List<Server> found = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (!o.optString("provides").contains("server")) continue;
                if (!o.optBoolean("owned")) continue; // shared servers can't be scanned by us
                Server s = new Server();
                s.name = o.optString("name", "Plex server");
                s.id = o.optString("clientIdentifier");
                s.token = o.isNull("accessToken") ? token() : o.optString("accessToken", token());
                Set<String> localHttps = new LinkedHashSet<>(), localHttp = new LinkedHashSet<>(),
                        remote = new LinkedHashSet<>(), relay = new LinkedHashSet<>();
                JSONArray cs = o.optJSONArray("connections");
                if (cs != null) for (int j = 0; j < cs.length(); j++) {
                    JSONObject c = cs.getJSONObject(j);
                    String uri = c.optString("uri");
                    if (uri.isEmpty()) continue;
                    if (c.optBoolean("relay")) relay.add(uri);
                    else if (c.optBoolean("local")) {
                        localHttps.add(uri);
                        String addr = c.optString("address");
                        if (!addr.isEmpty()) localHttp.add("http://" + addr + ":" + c.optInt("port", 32400));
                    } else remote.add(uri);
                }
                Set<String> all = new LinkedHashSet<>();
                all.addAll(localHttps); all.addAll(localHttp); all.addAll(remote); all.addAll(relay);
                s.uris.addAll(all);
                if (o.optBoolean("owned")) found.add(0, s); else found.add(s);
            }
            ui(() -> {
                servers.clear();
                servers.addAll(found);
                if (servers.isEmpty()) { setStatus("No servers you own were found on this account. (Servers shared with you can't be refreshed.)"); return; }
                ArrayAdapter<Server> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, servers);
                ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                String saved = prefs.getString("server", null);
                int sel = 0;
                for (int i = 0; i < servers.size(); i++) if (servers.get(i).id.equals(saved)) sel = i;
                Server chosen = servers.get(sel);
                current = chosen; // so the spinner listener ignores the initial selection
                serverSpinner.setAdapter(ad);
                serverSpinner.setSelection(sel);
                connect(chosen);
            });
        });
    }

    void connect(Server s) {
        current = s;
        s.uri = null;
        watching = false;
        if (busy) setBusy(false);
        setRefreshEnabled(false);
        libsBox.removeAllViews();
        manualBox.setVisibility(View.GONE);
        String manual = prefs.getString("manual_" + s.id, "");
        manualField.setText(manual);
        setStatus("Connecting to " + s.name + "…");
        final List<String> tryList = new ArrayList<>();
        if (!manual.isEmpty()) tryList.add(manual);
        for (String u : s.uris) if (!tryList.contains(u)) tryList.add(u);
        bg(() -> {
            final Object lock = new Object();
            final String[] win = {null};
            final List<String> errors = Collections.synchronizedList(new ArrayList<>());
            final int[] done = {0};
            for (String u : tryList) {
                new Thread(() -> {
                    try {
                        http("GET", u + "/identity", s.token, 4000, 6000);
                        synchronized (lock) { if (win[0] == null) win[0] = u; lock.notifyAll(); }
                    } catch (Exception e) {
                        errors.add(shortUri(u) + " → " + friendly(e));
                        synchronized (lock) { done[0]++; lock.notifyAll(); }
                    }
                }).start();
            }
            long end = System.currentTimeMillis() + 12000;
            synchronized (lock) {
                while (win[0] == null && done[0] < tryList.size()) {
                    long left = end - System.currentTimeMillis();
                    if (left <= 0) break;
                    lock.wait(left);
                }
            }
            String ok = win[0];
            if (ok == null) {
                StringBuilder sb = new StringBuilder("⚠️ Couldn't reach " + s.name + ".");
                if (tryList.isEmpty()) sb.append("\nPlex didn't list any addresses for it.");
                for (String e : new ArrayList<>(errors)) sb.append("\n• ").append(e);
                if (errors.size() < tryList.size()) sb.append("\n• (others timed out)");
                sb.append("\n\nIs the server on? You can also type its address below.");
                ui(() -> { if (current == s) { setStatus(sb.toString()); manualBox.setVisibility(View.VISIBLE); addLog("✗ Couldn't reach " + s.name); } });
                return;
            }
            s.uri = ok;
            List<String[]> l = fetchSections(s);
            ui(() -> {
                if (current != s) return;
                List<String> order = new ArrayList<>();
                order.add(ok);
                for (String u : tryList) if (!order.contains(u)) order.add(u);
                prefs.edit().putString("srv_id", s.id).putString("srv_name", s.name).putString("srv_token", s.token)
                        .putString("srv_uris", new JSONArray(order).toString()).apply();
                showLibs(s, l);
                setStatus("Connected to " + s.name + " via " + shortUri(ok) + "." + lastResultLine());
            });
        });
    }

    static String shortUri(String u) {
        try {
            URL x = new URL(u);
            String host = x.getHost();
            if (host.endsWith(".plex.direct")) host = host.substring(0, host.indexOf('.')).replace('-', '.') + " (secure)";
            return host + (x.getPort() > 0 ? ":" + x.getPort() : "");
        } catch (Exception e) { return u; }
    }

    void connectManual() {
        if (current == null) return;
        String v = manualField.getText().toString().trim();
        if (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        if (!v.isEmpty() && !v.startsWith("http")) v = "http://" + v;
        if (!v.isEmpty() && !v.matches(".*:\\d+$")) v = v + ":32400";
        prefs.edit().putString("manual_" + current.id, v).apply();
        connect(current);
    }

    // ---------- Libraries ----------
    List<String[]> fetchSections(Server s) throws Exception {
        JSONObject mc = new JSONObject(http("GET", s.uri + "/library/sections", s.token)).getJSONObject("MediaContainer");
        JSONArray d = mc.optJSONArray("Directory");
        List<String[]> out = new ArrayList<>();
        if (d != null) for (int i = 0; i < d.length(); i++) {
            JSONObject o = d.getJSONObject(i);
            out.add(new String[]{o.optString("key"), o.optString("title"), o.optString("type"),
                    String.valueOf(o.optBoolean("refreshing")), String.valueOf(o.optLong("scannedAt", 0))});
        }
        return out;
    }

    void showLibs(Server s, List<String[]> l) {
        libsBox.removeAllViews();
        checks.clear();
        libs.clear();
        libs.addAll(l);
        String saved = prefs.getString("sel_" + s.id, null);
        Set<String> sel = saved == null ? null : new HashSet<>(Arrays.asList(saved.split(",")));
        for (String[] lib : l) {
            CheckBox cb = new CheckBox(this);
            cb.setTextSize(18);
            cb.setTextColor(Color.WHITE);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            cb.setPadding(dp(8), dp(10), 0, dp(10));
            cb.setChecked(sel != null ? sel.contains(lib[0]) : (lib[2].equals("movie") || lib[2].equals("show")));
            cb.setOnCheckedChangeListener((v, c) -> saveSel());
            checks.add(cb);
            libsBox.addView(cb);
        }
        if (l.isEmpty()) libsBox.addView(text("No libraries on this server.", 16, false));
        updateLabels(l);
        saveSel();
        setRefreshEnabled(!l.isEmpty());
        refreshBtn.requestFocus();
    }

    void updateLabels(List<String[]> fresh) {
        for (int i = 0; i < libs.size() && i < checks.size(); i++) {
            String[] lib = libs.get(i);
            boolean scanning = false;
            for (String[] f : fresh) if (f[0].equals(lib[0])) { scanning = f[3].equals("true"); lib[3] = f[3]; lib[4] = f[4]; }
            String top = icon(lib[2]) + "  " + lib[1] + (scanning ? "   ⏳ scanning" : "");
            String sub = scanning ? "Scanning now…" : "Last scanned " + when(Long.parseLong(lib[4]) * 1000L);
            SpannableString sp = new SpannableString(top + "\n" + sub);
            int st = top.length() + 1;
            sp.setSpan(new RelativeSizeSpan(0.7f), st, sp.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new ForegroundColorSpan(Color.parseColor("#9E9E9E")), st, sp.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            checks.get(i).setText(sp);
        }
    }

    // ---------- What's new after a scan ----------
    void reportNew(Server s, List<String[]> scanned, long sinceSec, long secs) {
        new Thread(() -> {
            try {
                Plex.NewResult r = Plex.newSince(this, s.uri, s.token, scanned, sinceSec);
                ui(() -> {
                    setBusy(false);
                    if (r.summary.isEmpty()) {
                        prefs.edit().putString("last_result", "✅ Last check: nothing new.").apply();
                        setStatus("✅ Scan finished (" + secs + "s). Nothing new.");
                        addLog("■ Scan finished on " + s.name + " (" + secs + "s) — nothing new");
                    } else {
                        String sum = TextUtils.join(", ", r.summary);
                        prefs.edit().putString("last_result", "✨ Last check: " + sum + ".").apply();
                        setStatus("✅ Scan finished (" + secs + "s): " + sum + ".");
                        addLog("■ Scan finished on " + s.name + " (" + secs + "s)\n" + TextUtils.join("\n", r.lines));
                    }
                });
            } catch (Exception e) {
                ui(() -> { setBusy(false); setStatus("✅ Scan finished (" + secs + "s).");
                    addLog("■ Scan finished on " + s.name + " (" + secs + "s)\n  ⚠ Couldn't check new items: " + friendly(e)); });
            }
        }).start();
    }

    String lastResultLine() {
        String r = prefs.getString("last_result", null);
        return r == null ? "" : "\n" + r;
    }

    // ---------- Automatic checks ----------
    boolean batteryRestricted() {
        if (Build.VERSION.SDK_INT < 23) return false;
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    void requestBatteryExemption() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) { setStatus("Open Android Settings > Apps > Plex Refresh > Battery and allow background activity."); }
        }
    }

    void updateAutoInfo() {
        if (autoInfo == null) return;
        if (batteryBox != null)
            batteryBox.setVisibility(prefs.getBoolean("auto", false) && batteryRestricted() ? View.VISIBLE : View.GONE);
        boolean on = prefs.getBoolean("auto", false);
        long last = prefs.getLong("last_auto", 0);
        long next = prefs.getLong("next_auto", 0);
        String t;
        if (on) {
            t = "Checks every hour on the hour, even when the app is closed.";
            if (next > 0) t += "\nNext check: around " + new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(next)) + ".";
        } else t = "Automatic checks are off.";
        t += "\n" + (last > 0 ? "Last automatic check: " + when(last) + "." : "No automatic check has run yet.");
        autoInfo.setText(t);
    }

    void ensureNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
    }

    android.widget.Switch toggle(String label) {
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setText(label);
        sw.setTextSize(16);
        sw.setTextColor(Color.WHITE);
        sw.setPadding(0, dp(8), 0, dp(8));
        sw.setThumbTintList(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ACCENT, Color.parseColor("#BDBDBD")}));
        sw.setTrackTintList(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Color.parseColor("#806010"), Color.parseColor("#555555")}));
        return sw;
    }

    static String when(long ms) {
        if (ms <= 0) return "never";
        String abs;
        if (DateUtils.isToday(ms)) abs = "today " + new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(ms));
        else abs = new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new Date(ms));
        CharSequence rel = DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
        return abs + " · " + rel;
    }

    // ---------- Log ----------
    void addLog(String msg) {
        Plex.log(this, msg);
        renderLog();
    }

    void renderLog() {
        if (logView == null) return;
        try {
            JSONArray a = new JSONArray(prefs.getString("log", "[]"));
            if (a.length() == 0) { logView.setText("(empty)"); return; }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length(); i++) { if (i > 0) sb.append('\n'); sb.append(a.getString(i)); }
            logView.setText(sb);
        } catch (Exception e) { logView.setText("(empty)"); }
    }

    final Runnable ticker = new Runnable() {
        public void run() { if (!libs.isEmpty()) updateLabels(libs); h.postDelayed(this, 30000); }
    };

    @Override protected void onResume() {
        super.onResume();
        h.removeCallbacks(ticker);
        h.postDelayed(ticker, 30000);
        renderLog();
        updateAutoInfo();
        final Server s = current;
        if (s != null && s.uri != null && !watching && !busy) {
            setStatus("Connected to " + s.name + " via " + shortUri(s.uri) + "." + lastResultLine());
            new Thread(() -> {
                try { List<String[]> l = fetchSections(s); ui(() -> { if (current == s) updateLabels(l); }); }
                catch (Exception ignored) {}
            }).start();
        }
    }

    @Override protected void onPause() {
        h.removeCallbacks(ticker);
        super.onPause();
    }

    void saveSel() {
        if (current == null) return;
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < checks.size(); i++) if (checks.get(i).isChecked()) keys.add(libs.get(i)[0]);
        JSONArray sel = new JSONArray();
        for (int i = 0; i < checks.size(); i++) if (checks.get(i).isChecked()) {
            String[] l = libs.get(i);
            sel.put(new JSONArray().put(l[0]).put(l[1]).put(l[2]));
        }
        prefs.edit().putString("sel_" + current.id, TextUtils.join(",", keys)).putString("sel_libs", sel.toString()).apply();
    }

    void refresh() {
        Server s = current;
        if (s == null || s.uri == null) return;
        List<String[]> pick = new ArrayList<>();
        for (int i = 0; i < checks.size(); i++) if (checks.get(i).isChecked()) pick.add(libs.get(i));
        if (pick.isEmpty()) { setStatus("Tick at least one library."); return; }
        setBusy(true);
        setStatus("Starting scan…");
        bg(() -> {
            List<String> names = new ArrayList<>();
            for (String[] lib : pick) {
                http("GET", s.uri + "/library/sections/" + lib[0] + "/refresh", s.token);
                names.add(lib[1]);
            }
            ui(() -> {
                setStatus("✅ Scan started: " + TextUtils.join(", ", names));
                addLog("▶ Scan started on " + s.name + ": " + TextUtils.join(", ", names));
                scanStart = System.currentTimeMillis();
                scanLibs = new ArrayList<>(pick);
                watchCount = 0;
                sawScanning = false;
                if (!watching) { watching = true; h.postDelayed(() -> watch(s), 2000); }
            });
        });
    }

    void watch(Server s) {
        if (!watching || current != s) { watching = false; return; }
        new Thread(() -> {
            try {
                List<String[]> l = fetchSections(s);
                boolean any = false;
                for (String[] x : l) if (x[3].equals("true")) any = true;
                final boolean scanning = any;
                ui(() -> {
                    if (!watching || current != s) { watching = false; return; }
                    updateLabels(l);
                    watchCount++;
                    if (scanning) { sawScanning = true; setStatus("⏳ Scanning…"); }
                    else if (sawScanning || watchCount >= 3) {
                        watching = false;
                        long secs = Math.max(1, (System.currentTimeMillis() - scanStart) / 1000);
                        setStatus("✅ Scan finished (" + secs + "s). Checking what's new…");
                        reportNew(s, new ArrayList<>(scanLibs), scanStart / 1000 - 5, secs);
                        return;
                    }
                    if (watchCount > 400) { watching = false; setBusy(false); return; }
                    h.postDelayed(() -> watch(s), 3000);
                });
            } catch (Exception e) {
                ui(() -> { if (watching) h.postDelayed(() -> watch(s), 5000); });
            }
        }).start();
    }

    // ---------- Helpers ----------
    String token() { return prefs.getString("token", null); }

    String http(String method, String url, String token) throws IOException {
        return http(method, url, token, 8000);
    }

    String http(String method, String url, String token, int timeout) throws IOException {
        return http(method, url, token, timeout, 15000);
    }

    String http(String method, String url, String token, int timeout, int readTimeout) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(timeout);
            c.setReadTimeout(readTimeout);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("X-Plex-Client-Identifier", clientId);
            c.setRequestProperty("X-Plex-Product", PRODUCT);
            c.setRequestProperty("X-Plex-Version", "1.0");
            c.setRequestProperty("X-Plex-Platform", "Android");
            c.setRequestProperty("X-Plex-Device", Build.MODEL);
            c.setRequestProperty("X-Plex-Device-Name", PRODUCT + " (" + Build.MODEL + ")");
            if (token != null) c.setRequestProperty("X-Plex-Token", token);
            if (method.equals("POST")) {
                c.setDoOutput(true);
                OutputStream os = c.getOutputStream();
                os.close();
            }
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

    void bg(Job j) {
        new Thread(() -> {
            try { j.run(); }
            catch (Exception e) {
                ui(() -> {
                    setStatus("⚠️ " + friendly(e));
                    addLog("⚠ Error in the app: " + friendly(e));
                    setBusy(false);
                });
            }
        }).start();
    }

    void ui(Runnable r) { h.post(r); }

    String friendly(Exception e) {
        if (e instanceof UnknownHostException) return "address not found (DNS)";
        if (e instanceof SocketTimeoutException) return "timed out";
        if (e instanceof java.net.ConnectException) return "refused / unreachable";
        if (e instanceof javax.net.ssl.SSLException) return "secure connection failed";
        if (e instanceof HttpErr && ((HttpErr) e).code == 401) return "Plex refused access (401). Try signing out and in again.";
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    void openUrl(String u) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); }
        catch (ActivityNotFoundException e) { setStatus("No browser on this device. Open plex.tv/link on your phone or computer instead."); }
    }

    static String icon(String type) {
        switch (type) {
            case "movie": return "🎬";
            case "show": return "📺";
            case "artist": return "🎵";
            case "photo": return "📷";
            default: return "📁";
        }
    }

    void setStatus(String s) { status.setText(s); }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    LinearLayout vbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    TextView text(String s, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    Button button(String s) { return tonal(s); }

    void setBusy(boolean b) {
        busy = b;
        refreshSpin.setVisibility(b ? View.VISIBLE : View.GONE);
        refreshBtn.setText(b ? "Scanning…" : "Refresh libraries");
        if (b) { refreshBtn.setEnabled(false); refreshBtn.setAlpha(1f); }
        else setRefreshEnabled(current != null && current.uri != null && !libs.isEmpty());
    }

    void setRefreshEnabled(boolean on) {
        if (busy) on = false;
        if (busy) { refreshBtn.setEnabled(false); return; }
        refreshBtn.setEnabled(on);
        refreshBtn.setAlpha(on ? 1f : 0.4f);
    }

    android.graphics.drawable.GradientDrawable rounded(int color, int radiusDp) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    Button styled(String s, int bg, int fg, int strokeColor) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(16);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setStateListAnimator(null);
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        android.graphics.drawable.GradientDrawable shape = rounded(bg, 100);
        if (strokeColor != 0) shape.setStroke(dp(1), strokeColor);
        android.graphics.drawable.GradientDrawable mask = rounded(Color.WHITE, 100);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.parseColor("#33FFFFFF")), shape, mask));
        return b;
    }

    Button primary(String s) { return styled(s, ACCENT, Color.parseColor("#1A1A1A"), 0); }
    Button tonal(String s) { return styled(s, SURFACE2, Color.WHITE, 0); }
    Button outlined(String s) { return styled(s, Color.TRANSPARENT, Color.parseColor("#EF9A9A"), Color.parseColor("#5A3A3A")); }

    LinearLayout card(LinearLayout parent) {
        LinearLayout c = vbox();
        c.setBackground(rounded(SURFACE, 24));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        parent.addView(c, lp);
        return c;
    }

    TextView label(String s) {
        TextView t = text(s, 12, true);
        t.setTextColor(Color.parseColor("#9E9E9E"));
        t.setLetterSpacing(0.12f);
        t.setPadding(0, 0, 0, dp(10));
        return t;
    }

    LinearLayout.LayoutParams fullWidth(int heightDp, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(heightDp));
        lp.topMargin = dp(topDp);
        return lp;
    }
}
