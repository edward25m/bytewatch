package com.edward.bytewatch;

import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Internet speed test (Cloudflare's servers), with the data it used. */
public class SpeedTestActivity extends ToolActivity {
    private static final String BASE = "https://speed.cloudflare.com/";
    private TextView big, phase, pingV, downV, upV, usedV, where;
    private volatile boolean running;
    private final AtomicBoolean stop = new AtomicBoolean();

    @Override protected String title() { return "Speed test"; }

    @Override protected void onDestroy() { stop.set(true); super.onDestroy(); }

    @Override protected void fill() {
        LinearLayout c = card();
        phase = Ui.text(this, running ? "Testing…" : "Ready", 13, Ui.MUTED);
        c.addView(phase);
        big = Ui.bold(this, running ? "…" : "— Mbps", 40, Ui.TEXT);
        big.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
        c.addView(big);
        LinearLayout stats = Ui.hbox(this);
        pingV = stat(stats, "Ping");
        downV = stat(stats, "Download");
        upV = stat(stats, "Upload");
        c.addView(stats);
        usedV = Ui.text(this, "", 13, Ui.MUTED);
        usedV.setPadding(0, Ui.dp(this, 12), 0, 0);
        c.addView(usedV);
        where = Ui.text(this, "", 12, Ui.MUTED);
        where.setPadding(0, Ui.dp(this, 4), 0, 0);
        c.addView(where);

        boolean mobile = onMobile();
        LinearLayout b = buttons(c);
        if (running) inRow(b, "Stop", false, v -> stop.set(true));
        else {
            inRow(b, "Quick test", true, v -> start(12L << 20, 4L << 20));
            inRow(b, "Full test", false, v -> start(60L << 20, 15L << 20));
        }
        note(c, (mobile ? "You're on mobile data. " : "") + "Quick test uses about 5–15 MB, full test up to 75 MB, depending on your speed.");

        List<String> hist = history();
        if (!hist.isEmpty()) {
            LinearLayout h = card();
            heading(h, "Earlier tests");
            for (String s : hist) {
                try {
                    JSONObject o = new JSONObject(s);
                    String when = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(o.getLong("t")));
                    h.addView(row(null, String.format(Locale.US, "↓ %.1f  ↑ %.1f Mbps", o.getDouble("d"), o.getDouble("u")),
                            when + " · " + o.optString("net"), o.getLong("p") + " ms", "ping", Ui.MUTED));
                } catch (Exception ignored) {}
            }
        }
    }

    private TextView stat(LinearLayout parent, String label) {
        LinearLayout b = Ui.vbox(this);
        b.setBackground(Ui.round(this, Ui.CARD2, 12));
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        b.addView(Ui.text(this, label, 12, Ui.MUTED));
        TextView v = Ui.bold(this, "—", 16, Ui.TEXT);
        v.setPadding(0, Ui.dp(this, 6), 0, 0);
        b.addView(v);
        boolean first = parent.getChildCount() == 0;
        parent.addView(b, Ui.margins(Ui.lp(0, -2, 1), this, first ? 0 : 4, 0, 4, 0));
        return v;
    }

    private boolean onMobile() {
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
        } catch (Exception e) { return false; }
    }

    private void set(TextView t, String s) { ui.post(() -> t.setText(s)); }

    private void start(long downCap, long upCap) {
        if (running) return;
        running = true;
        stop.set(false);
        rebuild();
        String net = onMobile() ? "Mobile data" : "Wi-Fi";
        bg.execute(() -> {
            AtomicLong used = new AtomicLong();
            try {
                // where: Cloudflare tells us the nearest server and your provider
                try {
                    JSONObject meta = new JSONObject(get(BASE + "meta", used));
                    String w = "Server: " + meta.optString("city", meta.optString("colo", "?")) + " · Provider: " + meta.optString("asOrganization", "?");
                    set(where, w);
                } catch (Exception ignored) {}

                set(phase, "Measuring ping…");
                List<Long> pings = new ArrayList<>();
                for (int i = 0; i < 8 && !stop.get(); i++) {
                    long t0 = System.nanoTime();
                    get(BASE + "__down?bytes=0", used);
                    pings.add((System.nanoTime() - t0) / 1_000_000L);
                }
                Collections.sort(pings);
                long ping = pings.isEmpty() ? 0 : pings.get(pings.size() / 2);
                set(pingV, ping + " ms");

                set(phase, "Download…");
                double down = transfer(true, downCap, used);
                set(downV, String.format(Locale.US, "%.1f Mbps", down));

                set(phase, "Upload…");
                double up = transfer(false, upCap, used);
                set(upV, String.format(Locale.US, "%.1f Mbps", up));

                long u = used.get();
                set(usedV, "This test used " + Ui.bytes(u) + " of data.");
                set(phase, stop.get() ? "Stopped" : "Done");
                set(big, String.format(Locale.US, "%.1f Mbps", down));
                if (!stop.get()) save(down, up, ping, net);
            } catch (Exception e) {
                set(phase, "Test failed: " + (e.getMessage() == null ? "no internet?" : e.getMessage()));
            }
            ui.post(() -> {
                running = false;
                String keepPing = pingV.getText().toString(), keepDown = downV.getText().toString(), keepUp = upV.getText().toString(),
                        keepBig = big.getText().toString(), keepUsed = usedV.getText().toString(), keepWhere = where.getText().toString(),
                        keepPhase = phase.getText().toString();
                rebuild();
                pingV.setText(keepPing); downV.setText(keepDown); upV.setText(keepUp); big.setText(keepBig);
                usedV.setText(keepUsed); where.setText(keepWhere); phase.setText(keepPhase);
            });
        });
    }

    private String get(String url, AtomicLong used) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(10000);
        h.setUseCaches(false);
        StringBuilder sb = new StringBuilder();
        try (InputStream in = h.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { sb.append(new String(buf, 0, n, "UTF-8")); used.addAndGet(n); }
        }
        used.addAndGet(600); // headers, roughly
        return sb.toString();
    }

    /** 4 parallel streams for up to 10 seconds or until the data cap; returns Mbps. */
    private double transfer(boolean download, long cap, AtomicLong used) throws Exception {
        final int streams = 4;
        final long perStream = cap / streams;
        final long limitMs = 10_000;
        AtomicLong bytes = new AtomicLong();
        long start = System.currentTimeMillis();
        List<Thread> threads = new ArrayList<>();
        for (int s = 0; s < streams; s++) {
            Thread t = new Thread(() -> {
                try {
                    if (download) {
                        HttpURLConnection h = (HttpURLConnection) new URL(BASE + "__down?bytes=" + perStream).openConnection();
                        h.setConnectTimeout(8000);
                        h.setReadTimeout(10000);
                        try (InputStream in = h.getInputStream()) {
                            byte[] buf = new byte[64 * 1024];
                            int n;
                            while (!stop.get() && System.currentTimeMillis() - start < limitMs && (n = in.read(buf)) > 0) {
                                bytes.addAndGet(n);
                                used.addAndGet(n);
                            }
                        }
                        h.disconnect();
                    } else {
                        HttpURLConnection h = (HttpURLConnection) new URL(BASE + "__up").openConnection();
                        h.setDoOutput(true);
                        h.setRequestMethod("POST");
                        h.setFixedLengthStreamingMode(perStream);
                        h.setConnectTimeout(8000);
                        h.setReadTimeout(15000);
                        byte[] buf = new byte[64 * 1024];
                        long sent = 0;
                        try (OutputStream out = h.getOutputStream()) {
                            while (sent < perStream) {
                                if (stop.get() || System.currentTimeMillis() - start > limitMs) throw new java.io.InterruptedIOException("time");
                                int n = (int) Math.min(buf.length, perStream - sent);
                                out.write(buf, 0, n);
                                sent += n;
                                bytes.addAndGet(n);
                                used.addAndGet(n);
                            }
                        }
                        h.getResponseCode();
                        h.disconnect();
                    }
                } catch (Exception ignored) {}
            }, "speed-" + s);
            threads.add(t);
            t.start();
        }
        while (threads.stream().anyMatch(Thread::isAlive)) {
            Thread.sleep(250);
            double secs = (System.currentTimeMillis() - start) / 1000.0;
            if (secs > 0.3) {
                double mbps = bytes.get() * 8 / secs / 1_000_000;
                set(big, String.format(Locale.US, "%.1f Mbps", mbps));
            }
        }
        double secs = Math.max(0.001, (System.currentTimeMillis() - start) / 1000.0);
        return bytes.get() * 8 / secs / 1_000_000;
    }

    private List<String> history() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Prefs.sp(this).getString("speedHistory", "[]"));
            for (int i = a.length() - 1; i >= 0; i--) out.add(a.getString(i));
        } catch (Exception ignored) {}
        return out;
    }

    private void save(double d, double u, long p, String net) {
        try {
            JSONArray a = new JSONArray(Prefs.sp(this).getString("speedHistory", "[]"));
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis()); o.put("d", d); o.put("u", u); o.put("p", p); o.put("net", net);
            a.put(o.toString());
            JSONArray trimmed = new JSONArray();
            for (int i = Math.max(0, a.length() - 10); i < a.length(); i++) trimmed.put(a.get(i));
            Prefs.sp(this).edit().putString("speedHistory", trimmed.toString()).apply();
        } catch (Exception ignored) {}
    }
}
