package com.edward.bytewatch;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.provider.Settings;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ping to game server regions (FC 27), ping any site, "is it down?", and DNS speed + switching. */
public class PingActivity extends ToolActivity {
    /** Cloud regions where online games (EA FC included) commonly host matches. Each check is a tiny TCP handshake. */
    private static final String[][] REGIONS = {
            {"South Africa (Cape Town)", "dynamodb.af-south-1.amazonaws.com"},
            {"Middle East (Bahrain)", "dynamodb.me-south-1.amazonaws.com"},
            {"Middle East (UAE)", "dynamodb.me-central-1.amazonaws.com"},
            {"Europe (Frankfurt)", "dynamodb.eu-central-1.amazonaws.com"},
            {"Europe (London)", "dynamodb.eu-west-2.amazonaws.com"},
            {"Europe (Ireland)", "dynamodb.eu-west-1.amazonaws.com"},
            {"Europe (Paris)", "dynamodb.eu-west-3.amazonaws.com"},
            {"Europe (Milan)", "dynamodb.eu-south-1.amazonaws.com"},
            {"Asia (Mumbai)", "dynamodb.ap-south-1.amazonaws.com"},
            {"USA (Virginia)", "dynamodb.us-east-1.amazonaws.com"},
    };
    private static final String[][] DNS = {
            {"Cloudflare", "1.1.1.1", "one.one.one.one", "Fastest for most people"},
            {"Google", "8.8.8.8", "dns.google", "Very reliable"},
            {"Quad9", "9.9.9.9", "dns.quad9.net", "Blocks known scam and malware sites"},
            {"AdGuard", "94.140.14.14", "dns.adguard-dns.com", "Blocks most ads and trackers"},
    };

    private long[] regionMs;
    private boolean regionRunning;
    private long[] dnsMs;
    private boolean dnsRunning;
    private String pingHost = "", pingResult = "", siteUrl = "", siteResult = "";

    @Override protected String title() { return "Ping & DNS"; }

    @Override protected void onResume() {
        super.onResume();
        if (regionMs == null && !regionRunning) checkRegions();
    }

    @Override protected void fill() {
        // ---- game servers ----
        LinearLayout g = card();
        heading(g, "FC 27 server check");
        note(g, "Your ping to the regions where EA FC matches are usually hosted. EA picks the server for each match, normally the closest one with players. "
                + "Under 60 ms is great, under 100 ms is fine, over 150 ms feels laggy.");
        if (regionMs == null) loading(g, "Checking…");
        else {
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < REGIONS.length; i++) order.add(i);
            Collections.sort(order, (a, b) -> Long.compare(regionMs[a] < 0 ? Long.MAX_VALUE : regionMs[a], regionMs[b] < 0 ? Long.MAX_VALUE : regionMs[b]));
            boolean first = true;
            for (int i : order) {
                long ms = regionMs[i];
                String q = ms < 0 ? "no reply" : ms < 60 ? "great" : ms < 100 ? "fine" : ms < 150 ? "playable" : "laggy";
                int color = ms < 0 ? Ui.MUTED : ms < 60 ? Ui.OK : ms < 100 ? Ui.DOWN : ms < 150 ? Ui.WARN : Ui.MUTED;
                LinearLayout r = row(null, REGIONS[i][0], first && ms >= 0 ? "Your best region right now" : null, ms < 0 ? "—" : ms + " ms", q, color);
                ((TextView) r.getChildAt(0)).setText(first && ms >= 0 ? "★" : "");
                r.getChildAt(0).setBackground(Ui.round(this, (color & 0x00FFFFFF) | (Ui.dark ? 0x40000000 : 0x22000000), 10));
                g.addView(r);
                if (ms >= 0) first = false;
            }
        }
        if (!regionRunning) button(g, "Check again", true, v -> checkRegions());
        note(g, "Uses almost no data (a few KB). For the truest result, check on the same Wi-Fi you play on.");

        // ---- ping a site ----
        LinearLayout p = card();
        heading(p, "Ping a website or address");
        EditText ph = input("e.g. google.com or 192.168.1.1", pingHost);
        p.addView(ph, Ui.margins(Ui.lp(-1, -2), this, 0, 10, 0, 0));
        LinearLayout pb = buttons(p);
        inRow(pb, "Ping", true, v -> { pingHost = ph.getText().toString().trim(); ping(); });
        if (!pingResult.isEmpty()) note(p, pingResult);

        // ---- is it down ----
        LinearLayout s = card();
        heading(s, "Is a site down?");
        EditText sh = input("e.g. whatsapp.com", siteUrl);
        s.addView(sh, Ui.margins(Ui.lp(-1, -2), this, 0, 10, 0, 0));
        LinearLayout sb = buttons(s);
        inRow(sb, "Check", true, v -> { siteUrl = sh.getText().toString().trim(); checkSite(); });
        if (!siteResult.isEmpty()) note(s, siteResult);

        // ---- DNS ----
        section("DNS");
        LinearLayout d = card();
        heading(d, "Faster DNS");
        String mode = Settings.Global.getString(getContentResolver(), "private_dns_mode");
        String host = Settings.Global.getString(getContentResolver(), "private_dns_specifier");
        String now = "hostname".equals(mode) && host != null ? host : "off".equals(mode) ? "Off" : "Automatic (your provider's DNS)";
        note(d, "DNS turns names like google.com into addresses. A faster one makes pages and apps start loading sooner.\n\nNow using: " + now);
        for (int i = 0; i < DNS.length; i++) {
            String[] x = DNS[i];
            String ms = dnsMs == null ? "" : dnsMs[i] < 0 ? "no reply" : dnsMs[i] + " ms";
            boolean active = x[2].equals(host) && "hostname".equals(mode);
            LinearLayout r = row(null, x[0] + (active ? "  ✓" : ""), x[3], ms, active ? "in use" : "tap to use", active ? Ui.OK : Ui.MUTED);
            r.setOnClickListener(v -> useDns(x[2], x[0]));
            d.addView(r);
        }
        LinearLayout db = buttons(d);
        if (!dnsRunning) inRow(db, dnsMs == null ? "Test DNS speed" : "Test again", true, v -> testDns());
        else inRow(db, "Testing…", false, v -> {});
        inRow(db, "Back to automatic", false, v -> useDns(null, null));
        if (!Sh.ready()) note(d, "Tip: with Shizuku connected, tapping a DNS switches it instantly. Without it, ByteWatch copies the name and opens the right settings page for you to paste it.");
    }

    private EditText input(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        e.setBackground(Ui.round(this, Ui.CARD2, 12));
        e.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        return e;
    }

    // ---------------- game regions ----------------

    private void checkRegions() {
        regionRunning = true;
        rebuild();
        bg.execute(() -> {
            long[] res = new long[REGIONS.length];
            for (int i = 0; i < REGIONS.length; i++) res[i] = tcpPing(REGIONS[i][1], 443, 4);
            ui.post(() -> { regionMs = res; regionRunning = false; rebuild(); });
        });
    }

    /** Median time of a TCP handshake (= one round trip), or -1. */
    static long tcpPing(String host, int port, int tries) {
        List<Long> times = new ArrayList<>();
        InetAddress addr;
        try { addr = InetAddress.getByName(host); } catch (Exception e) { return -1; }
        for (int i = 0; i < tries; i++) {
            try (Socket s = new Socket()) {
                long t0 = System.nanoTime();
                s.connect(new InetSocketAddress(addr, port), 3000);
                times.add((System.nanoTime() - t0) / 1_000_000L);
            } catch (Exception ignored) {}
        }
        if (times.isEmpty()) return -1;
        Collections.sort(times);
        return times.get(times.size() / 2);
    }

    // ---------------- ping ----------------

    private void ping() {
        if (pingHost.isEmpty()) return;
        String host = pingHost.replaceFirst("^https?://", "").replaceAll("/.*$", "");
        pingResult = "Pinging " + host + "…";
        rebuild();
        bg.execute(() -> {
            String res;
            try {
                java.lang.Process p = new ProcessBuilder("/system/bin/ping", "-c", "5", "-W", "2", host).redirectErrorStream(true).start();
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line).append('\n');
                }
                p.waitFor();
                String out = sb.toString();
                Matcher loss = Pattern.compile("(\\d+)% packet loss").matcher(out);
                Matcher rtt = Pattern.compile("= ([\\d.]+)/([\\d.]+)/([\\d.]+)").matcher(out);
                if (rtt.find()) {
                    res = String.format(Locale.US, "Average %s ms (fastest %s, slowest %s)", rtt.group(2), rtt.group(1), rtt.group(3))
                            + (loss.find() ? " · " + loss.group(1) + "% lost" : "");
                } else {
                    long t = tcpPing(host, 443, 3);
                    if (t < 0) t = tcpPing(host, 80, 3);
                    res = t >= 0 ? "About " + t + " ms (this address doesn't answer normal pings, so ByteWatch timed a web connection instead)"
                            : "No reply. The address may be wrong, offline, or blocking pings.";
                }
            } catch (Exception e) {
                long t = tcpPing(host, 443, 3);
                res = t >= 0 ? "About " + t + " ms" : "No reply.";
            }
            String r = res;
            ui.post(() -> { pingResult = r; rebuild(); });
        });
    }

    // ---------------- site check ----------------

    private void checkSite() {
        if (siteUrl.isEmpty()) return;
        String url = siteUrl.startsWith("http") ? siteUrl : "https://" + siteUrl;
        siteResult = "Checking…";
        rebuild();
        bg.execute(() -> {
            String res;
            try {
                long t0 = System.nanoTime();
                HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                h.setConnectTimeout(8000);
                h.setReadTimeout(8000);
                h.setInstanceFollowRedirects(true);
                h.setRequestProperty("User-Agent", "Mozilla/5.0 ByteWatch");
                int code = h.getResponseCode();
                long ms = (System.nanoTime() - t0) / 1_000_000L;
                h.disconnect();
                res = code < 500 ? "✓ It's up for you. The site answered in " + ms + " ms (code " + code + ")."
                        : "The site is reachable but having problems (error " + code + "). It's probably down for everyone.";
            } catch (java.net.UnknownHostException e) {
                res = "That name doesn't exist, or your DNS can't find it. Check the spelling, or try another DNS below.";
            } catch (Exception e) {
                res = "Not reachable from your connection (" + e.getClass().getSimpleName().replace("Exception", "") + "). If other sites work, this one is likely down or blocked.";
            }
            String r = res;
            ui.post(() -> { siteResult = r; rebuild(); });
        });
    }

    // ---------------- DNS ----------------

    private void testDns() {
        dnsRunning = true;
        rebuild();
        bg.execute(() -> {
            long[] res = new long[DNS.length];
            for (int i = 0; i < DNS.length; i++) res[i] = dnsTime(DNS[i][1]);
            ui.post(() -> { dnsMs = res; dnsRunning = false; rebuild(); });
        });
    }

    private static long dnsTime(String server) {
        List<Long> t = new ArrayList<>();
        String[] names = {"google.com", "whatsapp.net", "ea.com"};
        for (String n : names) {
            try (DatagramSocket s = new DatagramSocket()) {
                s.setSoTimeout(2000);
                byte[] q = query(n);
                InetAddress a = InetAddress.getByName(server);
                long t0 = System.nanoTime();
                s.send(new DatagramPacket(q, q.length, a, 53));
                byte[] buf = new byte[512];
                s.receive(new DatagramPacket(buf, buf.length));
                t.add((System.nanoTime() - t0) / 1_000_000L);
            } catch (Exception ignored) {}
        }
        if (t.isEmpty()) return -1;
        Collections.sort(t);
        return t.get(t.size() / 2);
    }

    private static byte[] query(String name) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int id = (int) (Math.random() * 65535);
        o.write(id >> 8); o.write(id & 0xff);
        o.write(0x01); o.write(0x00);          // recursion desired
        o.write(0); o.write(1);                // 1 question
        for (int i = 0; i < 6; i++) o.write(0);
        for (String part : name.split("\\.")) {
            o.write(part.length());
            o.write(part.getBytes(), 0, part.length());
        }
        o.write(0);
        o.write(0); o.write(1);                // type A
        o.write(0); o.write(1);                // class IN
        return o.toByteArray();
    }

    private void useDns(String hostname, String label) {
        if (Sh.ready()) {
            bg.execute(() -> {
                Sh.Result r = hostname == null
                        ? Sh.run("settings put global private_dns_mode opportunistic")
                        : Sh.run("settings put global private_dns_specifier " + Sh.q(hostname) + " && settings put global private_dns_mode hostname");
                ui.post(() -> { toast(r.ok() ? (hostname == null ? "DNS set back to automatic" : "Now using " + label + " DNS") : "Couldn't change DNS: " + r.err); rebuild(); });
            });
            return;
        }
        if (hostname != null) {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("dns", hostname));
            toast("Copied " + hostname + ". Choose Private DNS › Private DNS provider hostname › paste.");
        } else toast("Choose Private DNS › Automatic.");
        try { startActivity(new Intent("android.settings.PRIVATE_DNS_SETTINGS")); }
        catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)); } catch (Exception ignored) {}
        }
    }
}
