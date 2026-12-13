package com.edward.bytewatch;

import android.app.AppOpsManager;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.TrafficStats;
import android.os.Process;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

/**
 * Reads Android's own data counters (the same ones behind Settings > Data usage) and keeps a copy of every
 * finished day in the app's storage, so the history lasts forever even after Android forgets old days.
 */
public final class Usage {
    public static final int MOBILE = 0, WIFI = 1;

    /** Bytes one app used: rx = downloaded, tx = uploaded; index 0 = mobile data, 1 = Wi-Fi. */
    public static final class Row {
        public String key;
        public final long[] rx = new long[2], tx = new long[2];
        public long mobile() { return rx[0] + tx[0]; }
        public long wifi() { return rx[1] + tx[1]; }
        public long down() { return rx[0] + rx[1]; }
        public long up() { return tx[0] + tx[1]; }
        public long total() { return mobile() + wifi(); }
        public long of(int net) { return net < 0 ? total() : rx[net] + tx[net]; }
        void add(Row o) { for (int i = 0; i < 2; i++) { rx[i] += o.rx[i]; tx[i] += o.tx[i]; } }
    }

    private Usage() {}

    // ---------- permission ----------

    @SuppressWarnings("deprecation")
    public static boolean hasAccess(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            if (mode == AppOpsManager.MODE_DEFAULT)
                return c.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED;
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) { return false; }
    }

    // ---------- app names + icons ----------

    private static final Map<Integer, String> keyByUid = new HashMap<>();
    private static final Map<String, String> names = new HashMap<>();
    private static final Map<String, Drawable> icons = new HashMap<>();
    private static boolean namesLoaded;

    public static synchronized String keyFor(Context c, int uid) {
        String k = keyByUid.get(uid);
        if (k != null) return k;
        PackageManager pm = c.getPackageManager();
        String name;
        if (uid == TrafficStats.UID_TETHERING) { k = "uid:tether"; name = "Hotspot & tethering"; }
        else if (uid == TrafficStats.UID_REMOVED) { k = "uid:removed"; name = "Removed apps"; }
        else if (uid == 0) { k = "uid:0"; name = "Android OS"; }
        else if (uid == 1000) { k = "uid:1000"; name = "Android system"; }
        else {
            String[] pkgs = null;
            try { pkgs = pm.getPackagesForUid(uid); } catch (Exception ignored) {}
            if (pkgs == null || pkgs.length == 0) { k = "uid:" + uid; name = uidName(uid); }
            else if (pkgs.length == 1) { k = pkgs[0]; name = appLabel(pm, pkgs[0]); }
            else {
                // several packages share one id (Google services, Samsung system apps…)
                String shared = null;
                try { shared = pm.getNameForUid(uid); } catch (Exception ignored) {}
                k = "uid:" + (shared != null ? shared.replaceAll(":\\d+$", "") : String.valueOf(uid));
                name = sharedName(pm, pkgs, shared);
            }
        }
        keyByUid.put(uid, k);
        if (name != null && !names.containsKey(k)) { names.put(k, name); saveNames(c); }
        return k;
    }

    private static String uidName(int uid) {
        if (uid == 1001) return "Phone & mobile network";
        if (uid == 1013) return "Media server";
        if (uid == 1020) return "Network discovery";
        if (uid == 1021) return "GPS";
        if (uid == 1051) return "Network DNS";
        if (uid == 1073) return "Network stack";
        if (uid < 10000) return "Android system (" + uid + ")";
        return "App " + uid;
    }

    private static String sharedName(PackageManager pm, String[] pkgs, String shared) {
        for (String p : pkgs) if (p.equals("com.google.android.gms")) return "Google Play services";
        if (shared != null) {
            if (shared.startsWith("android.uid.system")) return "Android system";
            if (shared.startsWith("android.uid.phone")) return "Phone & mobile network";
            if (shared.startsWith("android.media")) return "Media storage";
        }
        return appLabel(pm, pkgs[0]) + " +" + (pkgs.length - 1);
    }

    private static String appLabel(PackageManager pm, String pkg) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            if (l != null && l.length() > 0) return l.toString();
        } catch (Exception ignored) {}
        return pkg;
    }

    public static synchronized String name(Context c, String key) {
        loadNames(c);
        String n = names.get(key);
        if (n != null) return n;
        if (!key.startsWith("uid:")) {
            n = appLabel(c.getPackageManager(), key);
            names.put(key, n);
            return n;
        }
        return key.substring(4);
    }

    /** The app's icon, or null (removed apps, system groups). */
    public static synchronized Drawable icon(Context c, String key) {
        if (icons.containsKey(key)) return icons.get(key);
        Drawable d = null;
        try {
            String pkg = key.startsWith("uid:") ? (key.equals("uid:1000") || key.startsWith("uid:android.uid.system") ? "android" : null) : key;
            if (pkg != null) d = c.getPackageManager().getApplicationIcon(pkg);
        } catch (Exception ignored) {}
        icons.put(key, d);
        return d;
    }

    private static File namesFile(Context c) { return new File(c.getFilesDir(), "names.txt"); }

    private static void loadNames(Context c) {
        if (namesLoaded) return;
        namesLoaded = true;
        for (String line : readLines(namesFile(c))) {
            int i = line.indexOf('\t');
            if (i > 0 && !names.containsKey(line.substring(0, i))) names.put(line.substring(0, i), line.substring(i + 1));
        }
    }

    private static void saveNames(Context c) {
        loadNames(c);
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : names.entrySet())
            sb.append(e.getKey()).append('\t').append(e.getValue().replace('\t', ' ').replace('\n', ' ')).append('\n');
        writeAtomic(namesFile(c), sb.toString());
    }

    // ---------- reading Android's counters ----------

    private static int netType(int net) { return net == MOBILE ? ConnectivityManager.TYPE_MOBILE : ConnectivityManager.TYPE_WIFI; }

    /** Per-app usage between two moments (milliseconds), both networks. */
    public static Map<String, Row> apps(Context c, long start, long end) {
        Map<String, Row> map = new HashMap<>();
        NetworkStatsManager nsm = (NetworkStatsManager) c.getSystemService(Context.NETWORK_STATS_SERVICE);
        for (int net = 0; net < 2; net++) {
            NetworkStats s = null;
            try {
                s = nsm.querySummary(netType(net), null, start, end);
                NetworkStats.Bucket b = new NetworkStats.Bucket();
                while (s.hasNextBucket()) {
                    s.getNextBucket(b);
                    long rx = b.getRxBytes(), tx = b.getTxBytes();
                    if (rx + tx <= 0) continue;
                    String k = keyFor(c, b.getUid());
                    Row r = map.get(k);
                    if (r == null) { r = new Row(); r.key = k; map.put(k, r); }
                    r.rx[net] += rx;
                    r.tx[net] += tx;
                }
            } catch (Exception ignored) {
            } finally {
                if (s != null) try { s.close(); } catch (Exception ignored) {}
            }
        }
        return map;
    }

    /** Whole-phone usage between two moments: {mobile rx, mobile tx, wifi rx, wifi tx}. */
    public static long[] device(Context c, long start, long end) {
        long[] out = new long[4];
        NetworkStatsManager nsm = (NetworkStatsManager) c.getSystemService(Context.NETWORK_STATS_SERVICE);
        for (int net = 0; net < 2; net++) {
            try {
                NetworkStats.Bucket b = nsm.querySummaryForDevice(netType(net), null, start, end);
                if (b != null) { out[net * 2] = b.getRxBytes(); out[net * 2 + 1] = b.getTxBytes(); }
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static long startOf(LocalDate d) { return d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(); }

    // ---------- the forever history ----------

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "days");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File dayFile(Context c, LocalDate d) { return new File(dir(c), d.toString() + ".txt"); }

    private static final Map<LocalDate, Map<String, Row>> cache = new HashMap<>();

    /** Per-app usage of one day: from the saved copy, or straight from Android for recent days. */
    public static Map<String, Row> day(Context c, LocalDate d) {
        LocalDate today = LocalDate.now();
        if (!d.isBefore(today)) return apps(c, startOf(d), System.currentTimeMillis());
        synchronized (cache) {
            Map<String, Row> m = cache.get(d);
            if (m != null) return m;
        }
        File f = dayFile(c, d);
        Map<String, Row> m;
        if (f.exists()) m = read(f);
        else {
            m = apps(c, startOf(d), startOf(d.plusDays(1)));
            if (isFinal(d)) write(f, m);
        }
        synchronized (cache) { cache.put(d, m); }
        return m;
    }

    /** A day is final once Android has had a few hours after midnight to count its last bytes. */
    private static boolean isFinal(LocalDate d) {
        return System.currentTimeMillis() > startOf(d.plusDays(1)) + 3 * 3600_000L;
    }

    /** Saves every finished day that isn't saved yet (Android keeps per-app counts for a few months only). */
    public static void catchUp(Context c) {
        if (!hasAccess(c)) return;
        LocalDate today = LocalDate.now();
        for (int back = 90; back >= 1; back--) {
            LocalDate d = today.minusDays(back);
            File f = dayFile(c, d);
            if (f.exists() || !isFinal(d)) continue;
            Map<String, Row> m = apps(c, startOf(d), startOf(d.plusDays(1)));
            write(f, m);
        }
    }

    public static LocalDate firstDay(Context c) {
        LocalDate first = LocalDate.now();
        String[] files = dir(c).list();
        if (files != null)
            for (String n : files) {
                try {
                    LocalDate d = LocalDate.parse(n.replace(".txt", ""));
                    if (d.isBefore(first)) first = d;
                } catch (Exception ignored) {}
            }
        return first;
    }

    private static Map<String, Row> read(File f) {
        Map<String, Row> m = new HashMap<>();
        for (String line : readLines(f)) {
            String[] p = line.split("\t");
            if (p.length < 5) continue;
            try {
                Row r = new Row();
                r.key = p[0];
                r.rx[0] = Long.parseLong(p[1]); r.tx[0] = Long.parseLong(p[2]);
                r.rx[1] = Long.parseLong(p[3]); r.tx[1] = Long.parseLong(p[4]);
                m.put(r.key, r);
            } catch (Exception ignored) {}
        }
        return m;
    }

    private static void write(File f, Map<String, Row> m) {
        StringBuilder sb = new StringBuilder();
        for (Row r : m.values())
            sb.append(r.key).append('\t').append(r.rx[0]).append('\t').append(r.tx[0]).append('\t')
              .append(r.rx[1]).append('\t').append(r.tx[1]).append('\n');
        writeAtomic(f, sb.toString());
    }

    private static java.util.List<String> readLines(File f) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (!f.exists()) return out;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) out.add(line);
        } catch (Exception ignored) {}
        return out;
    }

    private static void writeAtomic(File f, String text) {
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(text);
        } catch (Exception e) { return; }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
    }

    /** Adds rows into a total map. */
    public static void merge(Map<String, Row> into, Map<String, Row> from) {
        for (Row r : from.values()) {
            Row t = into.get(r.key);
            if (t == null) { t = new Row(); t.key = r.key; into.put(r.key, t); }
            t.add(r);
        }
    }
}
