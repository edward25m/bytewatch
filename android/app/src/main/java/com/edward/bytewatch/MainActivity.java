package com.edward.bytewatch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private FrameLayout content;
    private LinearLayout nav;
    private int tab = 0;
    private boolean resumed;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) tab = b.getInt("tab", 0);
        build();
        // In battery saver mode ByteWatch can open straight into the app launcher
        if (b == null && Prefs.sp(this).getBoolean("launcherInSaver", true) && LauncherActivity.hasApps(this)) {
            try {
                android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
                if (pm != null && pm.isPowerSaveMode()) startActivity(new Intent(this, LauncherActivity.class));
            } catch (Exception ignored) {}
        }
        SaveJob.schedule(this);
        if (MeterService.isOn(this)) try { startForegroundService(new Intent(this, MeterService.class)); } catch (Exception ignored) {}
        bg.execute(() -> Usage.catchUp(getApplicationContext()));
        if (Prefs.autoUpdate(this) && System.currentTimeMillis() - Prefs.lastUpdateCheck(this) > 24 * 3600_000L) {
            Prefs.lastUpdateCheck(this, System.currentTimeMillis());
            Updater.check(this, true);
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build(); // light/dark switch
    }

    private void build() {
        Ui.load(this);
        Ui.styleBars(this);
        LinearLayout root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);
        root.setFitsSystemWindows(true);
        content = new FrameLayout(this);
        root.addView(content, Ui.lp(-1, 0, 1));
        nav = Ui.hbox(this);
        nav.setBackgroundColor(Ui.CARD);
        nav.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        root.addView(nav, Ui.lp(-1, -2));
        setContentView(root);
        showTab(tab);
    }

    private void showTab(int t) {
        tab = t;
        stopLive();
        nav.removeAllViews();
        String[] names = {"Live", "History", "Tools", "Settings"};
        for (int i = 0; i < names.length; i++) {
            final int ii = i;
            TextView item = Ui.bold(this, names[i], 13, i == t ? Ui.DOWN : Ui.MUTED);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            Ui.clickable(item, i == t ? (Ui.dark ? 0xFF16264A : 0xFFE6EEFD) : Ui.CARD, 14);
            item.setOnClickListener(v -> { if (ii != tab) showTab(ii); });
            nav.addView(item, Ui.margins(Ui.lp(0, -2, 1), this, 4, 0, 4, 0));
        }
        content.removeAllViews();
        if (t == 0) content.addView(buildLive());
        else if (t == 1) content.addView(buildHistory());
        else if (t == 2) content.addView(buildTools());
        else content.addView(buildSettings());
        if (t == 0 && resumed) startLive();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (tab == 0) {
            refreshAccessCard();
            startLive();
        }
        if (tab >= 2) showTab(tab); // a permission may have just been granted
    }

    @Override protected void onPause() {
        resumed = false;
        stopLive();
        super.onPause();
    }

    @Override protected void onDestroy() {
        bg.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ helpers

    private LinearLayout page(ScrollView[] holder) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = Ui.vbox(this);
        int p = Ui.dp(this, 16);
        col.setPadding(p, p, p, p);
        sv.addView(col, new ViewGroup.LayoutParams(-1, -2));
        holder[0] = sv;
        return col;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = Ui.vbox(this);
        c.setBackground(Ui.card(this));
        int p = Ui.dp(this, 16);
        c.setPadding(p, p, p, p);
        parent.addView(c, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 12));
        return c;
    }

    private TextView title(String s) { return Ui.bold(this, s, 22, Ui.TEXT); }

    private View legendDot(int color, String label) {
        LinearLayout l = Ui.hbox(this);
        View dot = new View(this);
        dot.setBackground(Ui.round(this, color, 3));
        l.addView(dot, Ui.lp(Ui.dp(this, 10), Ui.dp(this, 10)));
        TextView t = Ui.text(this, label, 12, Ui.MUTED);
        t.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 14), 0);
        l.addView(t);
        return l;
    }

    private View appRow(String key, String main, String sub, String right, String rightSub, int rightSubColor, Runnable click) {
        LinearLayout row = Ui.hbox(this);
        int p = Ui.dp(this, 6);
        row.setPadding(p, Ui.dp(this, 9), p, Ui.dp(this, 9));
        Ui.clickable(row, Ui.CARD, 12);
        if (click != null) row.setOnClickListener(v -> click.run());

        Drawable d = Usage.icon(this, key);
        if (d != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(d);
            row.addView(iv, Ui.lp(Ui.dp(this, 36), Ui.dp(this, 36)));
        } else {
            TextView letter = Ui.bold(this, main.isEmpty() ? "?" : main.substring(0, 1).toUpperCase(Locale.ROOT), 15, Ui.DOWN);
            letter.setGravity(Gravity.CENTER);
            letter.setBackground(Ui.round(this, Ui.dark ? 0xFF1E2C4D : 0xFFE6EEFD, 10));
            row.addView(letter, Ui.lp(Ui.dp(this, 36), Ui.dp(this, 36)));
        }
        LinearLayout mid = Ui.vbox(this);
        mid.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        TextView n = Ui.bold(this, main, 15, Ui.TEXT);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(n);
        TextView s = Ui.text(this, sub, 12, Ui.MUTED);
        s.setPadding(0, Ui.dp(this, 4), 0, 0);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(s);
        row.addView(mid, Ui.lp(0, -2, 1));
        LinearLayout r = Ui.vbox(this);
        r.setGravity(Gravity.END);
        r.addView(Ui.bold(this, right, 15, Ui.TEXT));
        if (rightSub != null) {
            TextView rs = Ui.bold(this, rightSub, 11, rightSubColor);
            rs.setPadding(0, Ui.dp(this, 4), 0, 0);
            r.addView(rs);
        }
        row.addView(r);
        return row;
    }

    private void showDetails(String key, Usage.Row r, String period) {
        String msg = period + "\n\n" +
                "Total: " + Ui.bytes(r.total()) + "\n" + Ui.exact(r.total()) + "\n\n" +
                "Mobile data: " + Ui.bytes(r.mobile()) + "\n   ↓ " + Ui.exact(r.rx[0]) + "\n   ↑ " + Ui.exact(r.tx[0]) + "\n\n" +
                "Wi-Fi: " + Ui.bytes(r.wifi()) + "\n   ↓ " + Ui.exact(r.rx[1]) + "\n   ↑ " + Ui.exact(r.tx[1]);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(Usage.name(this, key)).setMessage(msg).setPositiveButton("OK", null);
        if (!key.startsWith("uid:"))
            b.setNeutralButton("App info", (dd, w) -> {
                try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + key))); } catch (Exception ignored) {}
            });
        b.show();
    }

    private String netWord(int net) { return net == Usage.MOBILE ? "Mobile data" : "Wi-Fi"; }

    private String split(Usage.Row r) {
        if (r.mobile() > 0 && r.wifi() > 0) return "Mobile " + Ui.bytes(r.mobile()) + "  ·  Wi-Fi " + Ui.bytes(r.wifi());
        if (r.mobile() > 0) return "Mobile data only";
        return "Wi-Fi only";
    }

    // ------------------------------------------------------------------ LIVE

    private TextView liveDown, liveUp, liveVia, connChip, todayTotal, todayMobile, todayWifi, monthTotal, appsNote;
    private LiveGraph graph;
    private LinearLayout appsBox, accessCard;
    private int appsNet = -1; // -1 all, 0 mobile, 1 wifi
    private LinearLayout appsChips;
    private long lastRx = -1, lastTx = -1, lastMobile = -1;
    private int ticks;
    private Map<String, Usage.Row> todayApps = new HashMap<>(), prevApps;
    private final Map<String, Long> gained = new HashMap<>();
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            liveTick();
            ui.postDelayed(this, 1000);
        }
    };

    private View buildLive() {
        ScrollView[] h = new ScrollView[1];
        LinearLayout col = page(h);

        LinearLayout head = Ui.hbox(this);
        head.addView(title("ByteWatch"), Ui.lp(0, -2, 1));
        connChip = Ui.bold(this, "…", 12, Ui.TEXT);
        connChip.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        GradientBorder(connChip);
        head.addView(connChip);
        col.addView(head, Ui.margins(Ui.lp(-1, -2), this, 4, 4, 0, 14));

        // speeds + graph
        LinearLayout sc = card(col);
        LinearLayout speeds = Ui.hbox(this);
        liveDown = speedBlock(speeds, "Download", Ui.DOWN);
        liveUp = speedBlock(speeds, "Upload", Ui.UP);
        sc.addView(speeds);
        graph = new LiveGraph(this);
        sc.addView(graph, Ui.margins(Ui.lp(-1, Ui.dp(this, 130)), this, 0, 12, 0, 4));
        liveVia = Ui.text(this, "Whole phone, updated every second", 12, Ui.MUTED);
        sc.addView(liveVia);

        // usage access
        accessCard = Ui.vbox(this);
        col.addView(accessCard);

        // today
        LinearLayout tc = card(col);
        LinearLayout trow = Ui.hbox(this);
        LinearLayout tl = Ui.vbox(this);
        tl.addView(Ui.text(this, "Today", 13, Ui.MUTED));
        todayTotal = Ui.bold(this, "—", 26, Ui.TEXT);
        todayTotal.setPadding(0, Ui.dp(this, 6), 0, 0);
        tl.addView(todayTotal);
        trow.addView(tl, Ui.lp(0, -2, 1));
        LinearLayout tr = Ui.vbox(this);
        tr.setGravity(Gravity.END);
        tr.addView(Ui.text(this, LocalDate.now().getMonth().getDisplayName(TextStyle.FULL, Locale.getDefault()), 13, Ui.MUTED));
        monthTotal = Ui.bold(this, "—", 18, Ui.TEXT);
        monthTotal.setPadding(0, Ui.dp(this, 8), 0, 0);
        tr.addView(monthTotal);
        trow.addView(tr);
        tc.addView(trow);
        LinearLayout split = Ui.hbox(this);
        split.setPadding(0, Ui.dp(this, 14), 0, 0);
        todayMobile = pillStat(split, Ui.MOBILE, "Mobile data");
        todayWifi = pillStat(split, Ui.WIFI, "Wi-Fi");
        tc.addView(split);

        // apps
        LinearLayout ac = card(col);
        LinearLayout ah = Ui.hbox(this);
        ah.addView(Ui.bold(this, "Apps today", 17, Ui.TEXT), Ui.lp(0, -2, 1));
        ac.addView(ah);
        appsChips = Ui.hbox(this);
        appsChips.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 6));
        ac.addView(appsChips);
        drawAppsChips();
        appsBox = Ui.vbox(this);
        ac.addView(appsBox);
        appsNote = Ui.text(this, "Android adds up each app's data every few minutes, so these can trail the live speed a little.", 12, Ui.MUTED);
        appsNote.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4), 0);
        ac.addView(appsNote);

        refreshAccessCard();
        lastRx = -1;
        ticks = 0;
        return h[0];
    }

    private void GradientBorder(TextView t) {
        android.graphics.drawable.GradientDrawable g = Ui.round(this, Ui.CARD, 16);
        g.setStroke(Ui.dp(this, 1), Ui.BORDER);
        t.setBackground(g);
    }

    private TextView speedBlock(LinearLayout parent, String label, int color) {
        LinearLayout b = Ui.vbox(this);
        LinearLayout lr = Ui.hbox(this);
        TextView arrow = Ui.bold(this, label.equals("Download") ? "↓" : "↑", 14, color);
        arrow.setGravity(Gravity.CENTER);
        arrow.setBackground(Ui.round(this, (color & 0x00FFFFFF) | (Ui.dark ? 0x40000000 : 0x22000000), 8));
        lr.addView(arrow, Ui.lp(Ui.dp(this, 24), Ui.dp(this, 24)));
        TextView l = Ui.text(this, label, 13, Ui.MUTED);
        l.setPadding(Ui.dp(this, 8), 0, 0, 0);
        lr.addView(l);
        b.addView(lr);
        TextView v = Ui.bold(this, "0 KB/s", 24, Ui.TEXT);
        v.setPadding(0, Ui.dp(this, 10), 0, 0);
        b.addView(v);
        parent.addView(b, Ui.lp(0, -2, 1));
        return v;
    }

    private TextView pillStat(LinearLayout parent, int color, String label) {
        LinearLayout b = Ui.vbox(this);
        b.setBackground(Ui.round(this, Ui.CARD2, 12));
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        LinearLayout lr = Ui.hbox(this);
        View dot = new View(this);
        dot.setBackground(Ui.round(this, color, 4));
        lr.addView(dot, Ui.lp(Ui.dp(this, 8), Ui.dp(this, 8)));
        TextView l = Ui.text(this, label, 12, Ui.MUTED);
        l.setPadding(Ui.dp(this, 6), 0, 0, 0);
        lr.addView(l);
        b.addView(lr);
        TextView v = Ui.bold(this, "—", 16, Ui.TEXT);
        v.setPadding(0, Ui.dp(this, 6), 0, 0);
        b.addView(v);
        boolean first = parent.getChildCount() == 0;
        parent.addView(b, Ui.margins(Ui.lp(0, -2, 1), this, first ? 0 : 5, 0, first ? 5 : 0, 0));
        return v;
    }

    private void drawAppsChips() {
        appsChips.removeAllViews();
        String[] labels = {"All", "Mobile data", "Wi-Fi"};
        for (int i = 0; i < 3; i++) {
            final int net = i - 1;
            appsChips.addView(Ui.chip(this, labels[i], appsNet == net, v -> { appsNet = net; drawAppsChips(); drawApps(); }),
                    Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        }
    }

    private void refreshAccessCard() {
        if (accessCard == null) return;
        accessCard.removeAllViews();
        if (Usage.hasAccess(this)) return;
        LinearLayout c = card(accessCard);
        c.setBackground(Ui.round(this, Ui.dark ? 0xFF2A2312 : 0xFFFFF7E6, 18));
        c.addView(Ui.bold(this, "One permission to see every app", 16, Ui.TEXT));
        TextView t = Ui.text(this, "The live speed works already. To count how much each app uses, Android needs you to turn on \"Usage access\" for ByteWatch. "
                + "Nothing leaves your phone.", 14, Ui.MUTED);
        t.setLineSpacing(0, 1.2f);
        t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
        c.addView(t);
        c.addView(Ui.button(this, "Allow usage access", true, v -> openUsageAccess()), Ui.lp(-2, -2));
    }

    private void openUsageAccess() {
        try {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); } catch (Exception ignored) {}
        }
    }

    private void startLive() {
        ui.removeCallbacks(tick);
        lastRx = -1;
        ticks = 0;
        ui.post(tick);
    }

    private void stopLive() { ui.removeCallbacks(tick); }

    private void liveTick() {
        if (liveDown == null) return;
        long rx = TrafficStats.getTotalRxBytes(), tx = TrafficStats.getTotalTxBytes();
        long mob = TrafficStats.getMobileRxBytes() + TrafficStats.getMobileTxBytes();
        if (lastRx >= 0 && rx >= lastRx && tx >= lastTx) {
            long d = rx - lastRx, u = tx - lastTx;
            liveDown.setText(Ui.speed(d));
            liveUp.setText(Ui.speed(u));
            graph.push(d, u);
        }
        lastRx = rx;
        lastTx = tx;
        lastMobile = mob;
        if (ticks % 3 == 0) updateConn();
        if (ticks % 15 == 0) refreshToday();
        ticks++;
    }

    private void updateConn() {
        String label = "Offline";
        int color = Ui.MUTED;
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            if (nc != null) {
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) { label = "● Wi-Fi"; color = Ui.WIFI; }
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) { label = "● Mobile data"; color = Ui.MOBILE; }
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) { label = "● Ethernet"; color = Ui.OK; }
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) { label = "● VPN"; color = Ui.OK; }
                else { label = "● Online"; color = Ui.OK; }
            }
        } catch (Exception ignored) {}
        connChip.setText(label);
        connChip.setTextColor(color);
    }

    private boolean loadingToday;

    private void refreshToday() {
        if (loadingToday) return;
        boolean access = Usage.hasAccess(this);
        if (!access) {
            refreshAccessCard();
            todayTotal.setText("—");
            appsBox.removeAllViews();
            TextView t = Ui.text(this, "Turn on usage access to see each app.", 14, Ui.MUTED);
            t.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), 0, Ui.dp(this, 8));
            appsBox.addView(t);
            return;
        }
        loadingToday = true;
        Context app = getApplicationContext();
        bg.execute(() -> {
            LocalDate today = LocalDate.now();
            long start = Usage.startOf(today), now = System.currentTimeMillis();
            Map<String, Usage.Row> apps = Usage.apps(app, start, now);
            long[] dev = Usage.device(app, start, now);
            long[] month = Usage.device(app, Usage.startOf(today.withDayOfMonth(1)), now);
            // preload names so the list draws without hitches
            for (String k : apps.keySet()) Usage.name(app, k);
            ui.post(() -> {
                loadingToday = false;
                if (isFinishing() || todayTotal == null) return;
                if (prevApps != null) {
                    gained.clear();
                    for (Usage.Row r : apps.values()) {
                        Usage.Row p = prevApps.get(r.key);
                        long g = r.total() - (p == null ? 0 : p.total());
                        if (g > 0) gained.put(r.key, g);
                    }
                }
                prevApps = apps;
                todayApps = apps;
                long mob = dev[0] + dev[1], wifi = dev[2] + dev[3];
                todayTotal.setText(Ui.bytes(mob + wifi));
                todayMobile.setText(Ui.bytes(mob));
                todayWifi.setText(Ui.bytes(wifi));
                monthTotal.setText(Ui.bytes(month[0] + month[1] + month[2] + month[3]));
                refreshAccessCard();
                drawApps();
            });
        });
    }

    private void drawApps() {
        if (appsBox == null) return;
        appsBox.removeAllViews();
        List<Usage.Row> rows = new ArrayList<>();
        for (Usage.Row r : todayApps.values()) if (r.of(appsNet) > 0) rows.add(r);
        Collections.sort(rows, (a, b) -> Long.compare(b.of(appsNet), a.of(appsNet)));
        if (rows.isEmpty()) {
            TextView t = Ui.text(this, Usage.hasAccess(this) ? "No data used yet today." : "Turn on usage access to see each app.", 14, Ui.MUTED);
            t.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), 0, Ui.dp(this, 8));
            appsBox.addView(t);
            return;
        }
        for (Usage.Row r : rows) {
            Long g = gained.get(r.key);
            String sub = appsNet < 0 ? split(r) : "↓ " + Ui.bytes(r.rx[appsNet]) + "   ↑ " + Ui.bytes(r.tx[appsNet]);
            appsBox.addView(appRow(r.key, Usage.name(this, r.key), sub, Ui.bytes(r.of(appsNet)),
                    g != null ? "● +" + Ui.bytes(g) + " just now" : null, Ui.OK, () -> showDetails(r.key, r, "Today")));
        }
    }

    // ------------------------------------------------------------------ HISTORY

    private static final String[] SPANS = {"Today", "7 days", "30 days", "This month", "12 months", "All time"};
    private int span = 1, histNet = -1, picked = -1;
    private BarChart chart;
    private LinearLayout histApps, spanChips, netChips;
    private TextView histTotal, histTotalSub, histAvg, histAvgSub, histAppsTitle;
    private List<BarChart.Bar> bars = new ArrayList<>();
    private List<Map<String, Usage.Row>> barApps = new ArrayList<>();
    private Map<String, Usage.Row> rangeApps = new HashMap<>();
    private int histJob;

    private View buildHistory() {
        ScrollView[] h = new ScrollView[1];
        LinearLayout col = page(h);
        col.addView(title("History"), Ui.margins(Ui.lp(-1, -2), this, 4, 4, 0, 12));

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        spanChips = Ui.hbox(this);
        hs.addView(spanChips);
        col.addView(hs, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 8));
        netChips = Ui.hbox(this);
        col.addView(netChips, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 12));
        drawHistChips();

        LinearLayout sums = Ui.hbox(this);
        LinearLayout s1 = Ui.vbox(this), s2 = Ui.vbox(this);
        for (LinearLayout s : new LinearLayout[]{s1, s2}) {
            s.setBackground(Ui.card(this));
            s.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        }
        s1.addView(Ui.text(this, "Total", 12, Ui.MUTED));
        histTotal = Ui.bold(this, "—", 20, Ui.TEXT);
        histTotal.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        s1.addView(histTotal);
        histTotalSub = Ui.text(this, "", 11, Ui.MUTED);
        s1.addView(histTotalSub);
        s2.addView(Ui.text(this, "Average", 12, Ui.MUTED));
        histAvg = Ui.bold(this, "—", 20, Ui.TEXT);
        histAvg.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        s2.addView(histAvg);
        histAvgSub = Ui.text(this, "", 11, Ui.MUTED);
        histAvgSub.setSingleLine(true);
        histAvgSub.setEllipsize(TextUtils.TruncateAt.END);
        s2.addView(histAvgSub);
        sums.addView(s1, Ui.margins(Ui.lp(0, -2, 1), this, 0, 0, 6, 0));
        sums.addView(s2, Ui.margins(Ui.lp(0, -2, 1), this, 6, 0, 0, 0));
        col.addView(sums, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 12));

        LinearLayout cc = card(col);
        LinearLayout leg = Ui.hbox(this);
        leg.addView(legendDot(Ui.MOBILE, "Mobile data"));
        leg.addView(legendDot(Ui.WIFI, "Wi-Fi"));
        cc.addView(leg);
        chart = new BarChart(this);
        chart.onPick(i -> { picked = i; chart.set(bars, picked); drawHistApps(); drawHistSummary(); });
        cc.addView(chart, Ui.margins(Ui.lp(-1, Ui.dp(this, 190)), this, 0, 10, 0, 0));
        TextView hint = Ui.text(this, "Tap a bar to see the apps behind it.", 12, Ui.MUTED);
        hint.setPadding(0, Ui.dp(this, 8), 0, 0);
        cc.addView(hint);

        LinearLayout ac = card(col);
        histAppsTitle = Ui.bold(this, "Apps", 17, Ui.TEXT);
        ac.addView(histAppsTitle, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 8));
        histApps = Ui.vbox(this);
        ac.addView(histApps);

        loadHistory();
        return h[0];
    }

    private void drawHistChips() {
        spanChips.removeAllViews();
        for (int i = 0; i < SPANS.length; i++) {
            final int ii = i;
            spanChips.addView(Ui.chip(this, SPANS[i], span == i, v -> { span = ii; picked = -1; drawHistChips(); loadHistory(); }),
                    Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        }
        netChips.removeAllViews();
        String[] nets = {"All networks", "Mobile data", "Wi-Fi"};
        for (int i = 0; i < 3; i++) {
            final int net = i - 1;
            netChips.addView(Ui.chip(this, nets[i], histNet == net, v -> { histNet = net; drawHistChips(); applyNet(); }),
                    Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        }
    }

    private List<BarChart.Bar> rawBars = new ArrayList<>();

    private void loadHistory() {
        if (histTotal == null) return;
        histTotal.setText("…");
        histApps.removeAllViews();
        TextView t = Ui.text(this, Usage.hasAccess(this) ? "Loading…" : "Turn on usage access (Live page) to see history.", 14, Ui.MUTED);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), 0, Ui.dp(this, 6));
        histApps.addView(t);
        final int job = ++histJob;
        final int sp = span;
        Context app = getApplicationContext();
        bg.execute(() -> {
            List<BarChart.Bar> list = new ArrayList<>();
            List<Map<String, Usage.Row>> per = new ArrayList<>();
            Map<String, Usage.Row> all = new HashMap<>();
            LocalDate today = LocalDate.now();
            Locale loc = Locale.getDefault();
            if (sp == 0) {
                // hourly, whole phone
                Map<String, Usage.Row> apps = Usage.day(app, today);
                long now = System.currentTimeMillis();
                for (int hr = 0; hr < 24; hr++) {
                    BarChart.Bar b = new BarChart.Bar();
                    long s = Usage.startOf(today) + hr * 3600_000L;
                    if (s < now) {
                        long[] d = Usage.device(app, s, Math.min(now, s + 3600_000L));
                        b.a = d[0] + d[1];
                        b.b = d[2] + d[3];
                    }
                    b.label = hr % 6 == 0 ? String.format(Locale.US, "%02d", hr) : "";
                    b.title = String.format(Locale.US, "%02d:00–%02d:00", hr, (hr + 1) % 24);
                    list.add(b);
                    per.add(null); // apps per hour aren't available on Android
                }
                Usage.merge(all, apps);
            } else if (sp <= 3) {
                int days = sp == 1 ? 7 : sp == 2 ? 30 : today.getDayOfMonth();
                LocalDate from = today.minusDays(days - 1);
                DateTimeFormatter dayName = DateTimeFormatter.ofPattern("EEE", loc), full = DateTimeFormatter.ofPattern("EEE d MMM yyyy", loc);
                for (int i = 0; i < days; i++) {
                    if (job != histJob) return;
                    LocalDate d = from.plusDays(i);
                    Map<String, Usage.Row> m = Usage.day(app, d);
                    BarChart.Bar b = bar(m);
                    b.label = days <= 7 ? d.format(dayName) : (i % 5 == 0 || i == days - 1 ? String.valueOf(d.getDayOfMonth()) : "");
                    b.title = d.equals(today) ? "Today" : d.equals(today.minusDays(1)) ? "Yesterday" : d.format(full);
                    list.add(b);
                    per.add(m);
                    Usage.merge(all, m);
                }
            } else {
                LocalDate first = today.withDayOfMonth(1).minusMonths(11);
                if (sp == 5) {
                    LocalDate f = Usage.firstDay(app).withDayOfMonth(1);
                    if (f.isBefore(first)) first = f;
                }
                DateTimeFormatter mon = DateTimeFormatter.ofPattern("MMM", loc), full = DateTimeFormatter.ofPattern("MMMM yyyy", loc);
                int i = 0;
                for (LocalDate m = first; !m.isAfter(today); m = m.plusMonths(1), i++) {
                    Map<String, Usage.Row> monthMap = new HashMap<>();
                    for (LocalDate d = m; d.getMonth() == m.getMonth() && !d.isAfter(today); d = d.plusDays(1)) {
                        if (job != histJob) return;
                        Usage.merge(monthMap, Usage.day(app, d));
                    }
                    BarChart.Bar b = bar(monthMap);
                    b.label = m.format(mon);
                    b.title = m.format(full);
                    list.add(b);
                    per.add(monthMap);
                    Usage.merge(all, monthMap);
                }
                if (list.size() > 14)
                    for (int k = 0; k < list.size(); k++) if (k % 3 != 0) list.get(k).label = "";
            }
            for (String k : all.keySet()) Usage.name(app, k);
            ui.post(() -> {
                if (job != histJob || isFinishing() || chart == null) return;
                rawBars = list;
                barApps = per;
                rangeApps = all;
                applyNet();
            });
        });
    }

    private static BarChart.Bar bar(Map<String, Usage.Row> m) {
        BarChart.Bar b = new BarChart.Bar();
        for (Usage.Row r : m.values()) { b.a += r.mobile(); b.b += r.wifi(); }
        return b;
    }

    /** Shows only mobile or only Wi-Fi when one is picked. */
    private void applyNet() {
        bars = new ArrayList<>();
        for (BarChart.Bar r : rawBars) {
            BarChart.Bar b = new BarChart.Bar();
            b.label = r.label;
            b.title = r.title;
            b.a = histNet == Usage.WIFI ? 0 : r.a;
            b.b = histNet == Usage.MOBILE ? 0 : r.b;
            bars.add(b);
        }
        if (picked >= bars.size()) picked = -1;
        chart.set(bars, picked);
        drawHistSummary();
        drawHistApps();
    }

    private void drawHistSummary() {
        long total = 0, mob = 0, wifi = 0;
        int used = 0;
        BarChart.Bar peak = null;
        for (BarChart.Bar b : bars) {
            total += b.total(); mob += b.a; wifi += b.b;
            if (b.total() > 0) used++;
            if (peak == null || b.total() > peak.total()) peak = b;
        }
        if (picked >= 0) {
            BarChart.Bar b = bars.get(picked);
            histTotal.setText(Ui.bytes(b.total()));
            histTotalSub.setText(b.title);
        } else {
            histTotal.setText(Ui.bytes(total));
            histTotalSub.setText(histNet < 0 ? "Mobile " + Ui.bytes(mob) + " · Wi-Fi " + Ui.bytes(wifi) : netWord(histNet));
        }
        String per = span == 0 ? "per hour" : span >= 4 ? "per month" : "per day";
        histAvg.setText(bars.isEmpty() ? "—" : Ui.bytes(total / Math.max(1, bars.size())));
        histAvgSub.setText(peak == null || peak.total() == 0 ? per : per + " · busiest: " + peak.title);
    }

    private void drawHistApps() {
        histApps.removeAllViews();
        Map<String, Usage.Row> src = picked >= 0 && picked < barApps.size() && barApps.get(picked) != null ? barApps.get(picked) : rangeApps;
        String period = picked >= 0 ? bars.get(picked).title : SPANS[span];
        if (span == 0 && picked >= 0) period = "Today (Android doesn't give per-app numbers for single hours)";
        histAppsTitle.setText("Apps · " + (picked >= 0 && span != 0 ? bars.get(picked).title : SPANS[span]));
        List<Usage.Row> rows = new ArrayList<>();
        long total = 0;
        for (Usage.Row r : src.values()) if (r.of(histNet) > 0) { rows.add(r); total += r.of(histNet); }
        Collections.sort(rows, (a, b) -> Long.compare(b.of(histNet), a.of(histNet)));
        if (rows.isEmpty()) {
            TextView t = Ui.text(this, Usage.hasAccess(this) ? "No data for this period." : "Turn on usage access (Live page) to see history.", 14, Ui.MUTED);
            t.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), 0, Ui.dp(this, 6));
            histApps.addView(t);
            return;
        }
        final String p = period;
        int shown = 0;
        for (Usage.Row r : rows) {
            if (shown++ >= 150) break;
            long v = r.of(histNet);
            String pct = total > 0 ? String.format(Locale.US, v * 1000 < total ? "%.1f%%" : "%.0f%%", 100.0 * v / total) : "";
            String sub = histNet < 0 ? split(r) : "↓ " + Ui.bytes(r.rx[histNet]) + "   ↑ " + Ui.bytes(r.tx[histNet]);
            histApps.addView(appRow(r.key, Usage.name(this, r.key), sub, Ui.bytes(v), pct, Ui.MUTED, () -> showDetails(r.key, r, p)));
        }
    }

    // ------------------------------------------------------------------ TOOLS

    private View buildTools() {
        ScrollView[] h = new ScrollView[1];
        LinearLayout col = page(h);
        col.addView(title("Tools"), Ui.margins(Ui.lp(-1, -2), this, 4, 4, 0, 12));

        // the speed meter switch sits on top
        LinearLayout mc = card(col);
        LinearLayout mr = Ui.hbox(this);
        LinearLayout mt = Ui.vbox(this);
        mt.addView(Ui.bold(this, "Speed in status bar", 16, Ui.TEXT));
        TextView md = Ui.text(this, "Shows the live speed at the top of the screen. Stays on until you switch it off.", 13, Ui.MUTED);
        md.setLineSpacing(0, 1.2f);
        md.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 8), 0);
        mt.addView(md);
        mr.addView(mt, Ui.lp(0, -2, 1));
        mr.addView(meterSwitch());
        mc.addView(mr);

        String[][] tools = {
                {"Storage", "Big files, junk, duplicates, caches", "▤", "storage"},
                {"Apps", "Unused apps, permissions, bloatware", "◫", "apps"},
                {"Notification history", "Deleted messages and missed notifications", "◉", "notif"},
                {"Mobile data saver", "Stop apps using mobile data in the background", "⇅", "saver"},
                {"Speed test", "Download, upload and ping", "◷", "speed"},
                {"Ping & DNS", "FC 27 servers, site checks, faster DNS", "◎", "ping"},
                {"Converter", "Units and currency (MWK)", "⇄", "conv"},
                {"App launcher", "Open any app from battery saver", "▦", "launch"},
        };
        int[] colors = {0xFF3B82F6, 0xFF8B5CF6, 0xFF0EA5E9, 0xFF6366F1, 0xFF3B82F6, 0xFF8B5CF6, 0xFF0EA5E9, 0xFF6366F1};
        LinearLayout rowL = null;
        for (int i = 0; i < tools.length; i++) {
            if (i % 2 == 0) {
                rowL = Ui.hbox(this);
                rowL.setBaselineAligned(false);
                col.addView(rowL, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 10));
            }
            final String id = tools[i][3];
            LinearLayout tile = Ui.vbox(this);
            tile.setBackground(Ui.card(this));
            tile.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
            tile.setForeground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(Ui.dark ? 0x33FFFFFF : 0x1A000000), null, Ui.round(this, 0xFFFFFFFF, 18)));
            tile.setClickable(true);
            tile.setOnClickListener(v -> openTool(id));
            TextView ic = Ui.bold(this, tools[i][2], 18, colors[i]);
            ic.setGravity(Gravity.CENTER);
            ic.setBackground(Ui.round(this, (colors[i] & 0x00FFFFFF) | (Ui.dark ? 0x40000000 : 0x22000000), 12));
            tile.addView(ic, Ui.lp(Ui.dp(this, 40), Ui.dp(this, 40)));
            TextView tn = Ui.bold(this, tools[i][0], 15, Ui.TEXT);
            tn.setPadding(0, Ui.dp(this, 12), 0, 0);
            tile.addView(tn);
            TextView td = Ui.text(this, tools[i][1], 12, Ui.MUTED);
            td.setPadding(0, Ui.dp(this, 4), 0, 0);
            td.setLines(2);
            tile.addView(td);
            rowL.addView(tile, Ui.margins(Ui.lp(0, -2, 1), this, i % 2 == 0 ? 0 : 5, 0, i % 2 == 0 ? 5 : 0, 0));
        }
        return h[0];
    }

    private void openTool(String id) {
        Class<?> c;
        switch (id) {
            case "storage": c = StorageActivity.class; break;
            case "apps": c = AppsActivity.class; break;
            case "notif": c = NotifHistoryActivity.class; break;
            case "saver": c = DataSaverActivity.class; break;
            case "speed": c = SpeedTestActivity.class; break;
            case "ping": c = PingActivity.class; break;
            case "conv": c = ConverterActivity.class; break;
            default: c = LauncherActivity.class; break;
        }
        startActivity(new Intent(this, c));
    }

    private Switch meterSwitch() {
        Switch sw = new Switch(this);
        sw.setChecked(MeterService.isOn(this));
        sw.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        sw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Ui.DOWN, Ui.dark ? 0xFF33405C : 0xFFCBD5E1}));
        sw.setOnCheckedChangeListener((b, on) -> {
            if (on && android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 7);
            MeterService.setOn(this, on);
        });
        return sw;
    }

    // ------------------------------------------------------------------ SETTINGS

    private View buildSettings() {
        ScrollView[] h = new ScrollView[1];
        LinearLayout col = page(h);
        col.addView(title("Settings"), Ui.margins(Ui.lp(-1, -2), this, 4, 4, 0, 12));

        section(col, "Appearance");
        LinearLayout th = settingRow(col, "Theme", "Follows your phone's light or dark mode unless you pick one.");
        LinearLayout chips = Ui.hbox(this);
        String[][] opts = {{"system", "Same as phone"}, {"light", "Light"}, {"dark", "Dark"}};
        for (String[] o : opts)
            chips.addView(Ui.chip(this, o[1], Prefs.theme(this).equals(o[0]), v -> { Prefs.theme(this, o[0]); build(); }),
                    Ui.margins(Ui.lp(-2, -2), this, 0, 10, 8, 0));
        th.addView(chips);

        section(col, "Status bar");
        LinearLayout sm = settingRow(col, "Speed in status bar", "The live speed at the top of the screen, like Xiaomi phones. Stays on (also after a restart) until you switch it off.");
        sm.addView(meterSwitch(), Ui.margins(Ui.lp(-2, -2), this, 0, 8, 0, 0));

        section(col, "Battery saver");
        LinearLayout ls = settingRow(col, "Open the app launcher in battery saver", "When the phone is in power saving mode, ByteWatch opens straight into your App launcher list.");
        Switch lsw = new Switch(this);
        lsw.setChecked(Prefs.sp(this).getBoolean("launcherInSaver", true));
        lsw.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        lsw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Ui.DOWN, Ui.dark ? 0xFF33405C : 0xFFCBD5E1}));
        lsw.setOnCheckedChangeListener((bb, on) -> Prefs.sp(this).edit().putBoolean("launcherInSaver", on).apply());
        ls.addView(lsw, Ui.margins(Ui.lp(-2, -2), this, 0, 8, 0, 0));

        section(col, "Tracking");
        boolean access = Usage.hasAccess(this);
        LinearLayout ua = settingRow(col, "Usage access: " + (access ? "on" : "off"),
                access ? "ByteWatch can count every app's data." : "Needed to count each app's data. The live speed works without it.");
        ua.addView(Ui.button(this, access ? "Open setting" : "Turn on", !access, v -> openUsageAccess()), Ui.margins(Ui.lp(-2, -2), this, 0, 10, 0, 0));
        settingRow(col, "How counting works",
                "Live speed: the whole phone, every second.\nPer app: Android's own counters (the same as Settings › Data usage), refreshed every few minutes. "
                        + "\"Hotspot & tethering\" is data your laptop used through your phone.");

        section(col, "Updates");
        LinearLayout up = settingRow(col, "ByteWatch " + Updater.currentVersion(this), "Check GitHub for a newer version.");
        up.addView(Ui.button(this, "Check for updates", true, v -> Updater.check(this, false)), Ui.margins(Ui.lp(-2, -2), this, 0, 10, 0, 0));
        LinearLayout au = settingRow(col, "Check automatically", "Once a day when you open ByteWatch. It always asks before downloading.");
        Switch sw = new Switch(this);
        sw.setChecked(Prefs.autoUpdate(this));
        sw.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        sw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Ui.DOWN, Ui.dark ? 0xFF33405C : 0xFFCBD5E1}));
        sw.setOnCheckedChangeListener((b, on) -> Prefs.autoUpdate(this, on));
        au.addView(sw, Ui.margins(Ui.lp(-2, -2), this, 0, 8, 0, 0));

        section(col, "Your data");
        settingRow(col, "History is kept forever", "Every finished day is saved on this phone only, even after Android forgets it. First saved day: "
                + Usage.firstDay(this).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())) + ".");
        return h[0];
    }

    private void section(LinearLayout col, String s) {
        TextView t = Ui.bold(this, s.toUpperCase(Locale.ROOT), 12, Ui.MUTED);
        t.setLetterSpacing(0.06f);
        col.addView(t, Ui.margins(Ui.lp(-1, -2), this, 6, 10, 0, 8));
    }

    private LinearLayout settingRow(LinearLayout col, String title, String desc) {
        LinearLayout c = card(col);
        c.addView(Ui.bold(this, title, 16, Ui.TEXT));
        TextView d = Ui.text(this, desc, 13, Ui.MUTED);
        d.setLineSpacing(0, 1.2f);
        d.setPadding(0, Ui.dp(this, 6), 0, 0);
        c.addView(d);
        return c;
    }
}
