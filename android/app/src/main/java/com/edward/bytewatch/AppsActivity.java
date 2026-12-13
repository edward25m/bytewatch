package com.edward.bytewatch;

import android.Manifest;
import android.app.AlertDialog;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Environment;
import android.os.Process;
import android.os.storage.StorageManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** App manager: unused apps, sizes, who can use camera/mic/location, APK backup, batch uninstall, bloatware. */
public class AppsActivity extends ToolActivity {
    static final class App {
        String pkg, name, version;
        boolean system, disabled, removed;
        long size = -1, lastUsed, installed;
        boolean camera, mic, location;
        Drawable icon;
    }

    private static final String[] FILTERS = {"Unused", "Biggest", "Camera", "Microphone", "Location", "A–Z", "Pre-installed", "Removed & disabled"};
    private static final Set<String> COMMON_BLOAT = new HashSet<>(Arrays.asList(
            "com.facebook.appmanager", "com.facebook.services", "com.facebook.system", "com.facebook.katana",
            "com.netflix.partner.activation", "com.netflix.mediaclient", "com.microsoft.skydrive", "com.microsoft.office.officehubrow",
            "com.linkedin.android", "com.spotify.music",
            "com.samsung.android.tvplus", "com.samsung.android.app.tips", "com.samsung.android.arzone", "com.samsung.android.ardrawing",
            "com.samsung.android.aremoji", "com.samsung.android.app.spage", "com.samsung.android.game.gamehome",
            "com.samsung.android.game.gametools", "com.samsung.android.bixby.agent", "com.samsung.android.bixby.wakeup",
            "com.samsung.android.bixbyvision.framework", "com.samsung.android.visionintelligence", "com.samsung.android.app.routines",
            "com.samsung.android.forest", "com.samsung.android.kidsinstaller", "com.samsung.android.app.watchmanager",
            "com.samsung.android.mdx.kit", "com.samsung.android.voc", "com.sec.android.app.sbrowser",
            "com.google.android.apps.youtube.music", "com.google.android.apps.tachyon", "com.google.android.videos",
            "com.google.android.apps.subscriptions.red", "com.google.android.apps.googleassistant", "com.google.android.apps.magazines"));

    private List<App> apps;
    private boolean loading;
    private int filter = 0;
    private final Set<String> selected = new HashSet<>();

    @Override protected String title() { return "Apps"; }

    @Override protected void onResume() {
        super.onResume();
        load(); // refresh after uninstalling
    }

    @Override protected void onShizukuChanged() { load(); }

    private void load() {
        if (loading) return;
        loading = true;
        bg.execute(() -> {
            List<App> list = read();
            ui.post(() -> { apps = list; loading = false; selected.retainAll(pkgs(list)); rebuild(); });
        });
    }

    private static Set<String> pkgs(List<App> l) { Set<String> s = new HashSet<>(); for (App a : l) s.add(a.pkg); return s; }

    private List<App> read() {
        PackageManager pm = getPackageManager();
        List<App> out = new ArrayList<>();
        Map<String, Long> last = new HashMap<>();
        boolean access = Usage.hasAccess(this);
        if (access) {
            try {
                UsageStatsManager usm = getSystemService(UsageStatsManager.class);
                long now = System.currentTimeMillis();
                for (Map.Entry<String, UsageStats> e : usm.queryAndAggregateUsageStats(now - 365L * 86400_000L, now).entrySet())
                    last.put(e.getKey(), e.getValue().getLastTimeUsed());
            } catch (Exception ignored) {}
        }
        StorageStatsManager ssm = getSystemService(StorageStatsManager.class);
        Set<String> removedForUser = new HashSet<>();
        if (Sh.ready()) {
            Set<String> present = new HashSet<>();
            for (String l : Sh.run("pm list packages").out.split("\n")) present.add(l.replace("package:", "").trim());
            for (String l : Sh.run("pm list packages -u").out.split("\n")) {
                String p = l.replace("package:", "").trim();
                if (!p.isEmpty() && !present.contains(p)) removedForUser.add(p);
            }
        }
        List<PackageInfo> infos = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS | PackageManager.MATCH_UNINSTALLED_PACKAGES
                | PackageManager.MATCH_DISABLED_COMPONENTS);
        for (PackageInfo pi : infos) {
            ApplicationInfo ai = pi.applicationInfo;
            if (ai == null) continue;
            boolean installedForUser = (ai.flags & ApplicationInfo.FLAG_INSTALLED) != 0;
            App a = new App();
            a.pkg = pi.packageName;
            a.system = (ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            a.removed = !installedForUser || removedForUser.contains(a.pkg);
            a.disabled = !ai.enabled;
            // skip low-level system parts without an icon on the home screen (they can't be "used" anyway)
            if (a.system && !a.removed && !a.disabled && pm.getLaunchIntentForPackage(a.pkg) == null && !COMMON_BLOAT.contains(a.pkg)) continue;
            a.name = pm.getApplicationLabel(ai).toString();
            a.version = pi.versionName == null ? "" : pi.versionName;
            a.installed = pi.firstInstallTime;
            Long lu = last.get(a.pkg);
            a.lastUsed = lu == null ? 0 : lu;
            if (pi.requestedPermissions != null && pi.requestedPermissionsFlags != null) {
                for (int i = 0; i < pi.requestedPermissions.length; i++) {
                    if ((pi.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) == 0) continue;
                    String p = pi.requestedPermissions[i];
                    if (Manifest.permission.CAMERA.equals(p)) a.camera = true;
                    else if (Manifest.permission.RECORD_AUDIO.equals(p)) a.mic = true;
                    else if (Manifest.permission.ACCESS_FINE_LOCATION.equals(p) || Manifest.permission.ACCESS_COARSE_LOCATION.equals(p)) a.location = true;
                }
            }
            if (access && !a.removed) {
                try {
                    StorageStats st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, a.pkg, Process.myUserHandle());
                    a.size = st.getAppBytes() + st.getDataBytes();
                } catch (Exception ignored) {}
            }
            try { a.icon = pm.getApplicationIcon(ai); } catch (Exception ignored) {}
            out.add(a);
        }
        return out;
    }

    @Override protected void fill() {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = Ui.hbox(this);
        for (int i = 0; i < FILTERS.length; i++) {
            final int f = i;
            chips.addView(Ui.chip(this, FILTERS[i], filter == i, v -> { filter = f; selected.clear(); rebuild(); }),
                    Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        }
        hs.addView(chips);
        col.addView(hs, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 12));

        if (apps == null) { loading(card(), "Loading your apps…"); return; }
        if (!Usage.hasAccess(this) && (filter == 0 || filter == 1)) {
            LinearLayout c = card();
            heading(c, "Usage access needed");
            note(c, "To know when each app was last opened and how big it is, turn on Usage access for ByteWatch (Live page).");
        }
        boolean bloat = filter >= 6;
        if (bloat) {
            shizukuCard("Removing or disabling pre-installed apps (Samsung, Google, Facebook…) needs Shizuku. Removed apps can be restored here any time.");
            if (filter == 6) {
                LinearLayout w = card();
                heading(w, "Be careful here");
                note(w, "Apps marked \"Commonly removed\" are safe for most people. Leave anything you don't recognise. Removing only hides an app for you; restore it any time from \"Removed & disabled\".");
            }
        }

        List<App> list = filtered();
        LinearLayout top = card();
        heading(top, list.size() + " apps" + (filter == 0 ? " not opened for 30+ days" : ""));
        if (!selected.isEmpty()) {
            LinearLayout br = buttons(top);
            if (filter == 7) inRow(br, "Restore " + selected.size(), true, v -> restoreSelected());
            else {
                inRow(br, (filter == 6 ? "Remove " : "Uninstall ") + selected.size(), true, v -> uninstallSelected());
                if (filter == 6) inRow(br, "Disable", false, v -> disableSelected());
                else inRow(br, "Save APKs", false, v -> saveSelected());
            }
            inRow(br, "Clear", false, v -> { selected.clear(); rebuild(); });
        } else note(top, filter == 7 ? "Tick apps to bring them back." : "Tap an app for details. Tick apps to uninstall or back up several at once.");

        LinearLayout c = card();
        if (list.isEmpty()) { loading(c, filter == 0 ? "Every app has been used recently." : "Nothing here."); return; }
        DateFormat df = DateFormat.getDateInstance(DateFormat.MEDIUM);
        long now = System.currentTimeMillis();
        for (App a : list) {
            String sub;
            if (filter == 7) sub = a.removed ? "Removed for you" : "Disabled";
            else {
                String used = a.lastUsed > 0 ? "Used " + ago(now - a.lastUsed) : "Not used this year";
                StringBuilder perms = new StringBuilder();
                if (a.camera) perms.append(" · camera");
                if (a.mic) perms.append(" · mic");
                if (a.location) perms.append(" · location");
                sub = used + perms;
                if (filter == 6) sub = (COMMON_BLOAT.contains(a.pkg) ? "Commonly removed · " : "") + a.pkg;
            }
            LinearLayout row = Ui.hbox(this);
            CheckBox cb = check(selected.contains(a.pkg));
            boolean canSelect = filter == 7 || filter == 6 || !a.system;
            cb.setEnabled(canSelect);
            cb.setOnCheckedChangeListener((b, on) -> { if (on) selected.add(a.pkg); else selected.remove(a.pkg); rebuild(); });
            row.addView(cb);
            LinearLayout inner = row(a.icon, a.name, sub, a.size >= 0 ? Ui.bytes(a.size) : null,
                    filter == 6 && COMMON_BLOAT.contains(a.pkg) ? "Safe" : null, Ui.OK);
            inner.setOnClickListener(v -> details(a, df));
            row.addView(inner, Ui.lp(0, -2, 1));
            c.addView(row);
        }
    }

    private List<App> filtered() {
        List<App> l = new ArrayList<>();
        long cut = System.currentTimeMillis() - 30L * 86400_000L;
        for (App a : apps) {
            boolean gone = a.removed || a.disabled;
            switch (filter) {
                case 0: if (!a.system && !gone && a.lastUsed < cut && a.installed < cut) l.add(a); break;
                case 1: case 5: if (!a.system && !gone) l.add(a); break;
                case 2: if (a.camera && !gone) l.add(a); break;
                case 3: if (a.mic && !gone) l.add(a); break;
                case 4: if (a.location && !gone) l.add(a); break;
                case 6: if (a.system && !gone) l.add(a); break;
                default: if (gone) l.add(a); break;
            }
        }
        if (filter == 0) Collections.sort(l, (x, y) -> Long.compare(x.lastUsed, y.lastUsed));
        else if (filter == 1) Collections.sort(l, (x, y) -> Long.compare(y.size, x.size));
        else if (filter == 6) Collections.sort(l, (x, y) -> {
            int bx = COMMON_BLOAT.contains(x.pkg) ? 0 : 1, by = COMMON_BLOAT.contains(y.pkg) ? 0 : 1;
            return bx != by ? bx - by : x.name.compareToIgnoreCase(y.name);
        });
        else Collections.sort(l, (x, y) -> x.name.compareToIgnoreCase(y.name));
        return l;
    }

    static String ago(long ms) {
        long d = ms / 86400_000L;
        if (d < 1) return "today";
        if (d == 1) return "yesterday";
        if (d < 60) return d + " days ago";
        return (d / 30) + " months ago";
    }

    private void details(App a, DateFormat df) {
        StringBuilder sb = new StringBuilder();
        sb.append(a.pkg).append("\nVersion ").append(a.version);
        if (a.size >= 0) sb.append("\nSize: ").append(Ui.bytes(a.size));
        sb.append("\nInstalled: ").append(df.format(new Date(a.installed)));
        sb.append("\nLast used: ").append(a.lastUsed > 0 ? df.format(new Date(a.lastUsed)) : "not this year");
        List<String> p = new ArrayList<>();
        if (a.camera) p.add("camera");
        if (a.mic) p.add("microphone");
        if (a.location) p.add("location");
        sb.append("\nCan use: ").append(p.isEmpty() ? "none of camera, mic or location" : String.join(", ", p));
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(a.name).setMessage(sb.toString())
                .setNegativeButton("App info", (d, w) -> {
                    try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg))); } catch (Exception ignored) {}
                });
        Intent open = getPackageManager().getLaunchIntentForPackage(a.pkg);
        if (open != null && !a.removed && !a.disabled) b.setPositiveButton("Open", (d, w) -> startActivity(open));
        if (!a.system) b.setNeutralButton("Save APK", (d, w) -> { selected.clear(); selected.add(a.pkg); saveSelected(); });
        b.show();
    }

    // ---------------- actions ----------------

    private void uninstallSelected() {
        List<String> chosen = new ArrayList<>(selected);
        boolean bloat = filter == 6;
        if (bloat && !Sh.ready()) { toast("Connect Shizuku first (card above)."); return; }
        String msg = bloat
                ? "Remove " + chosen.size() + " pre-installed apps for you? You can restore them from \"Removed & disabled\"."
                : Sh.ready() ? "Uninstall " + chosen.size() + " apps? Their data is deleted too." : "Android will ask you to confirm each of the " + chosen.size() + " apps.";
        new AlertDialog.Builder(this).setTitle(bloat ? "Remove apps" : "Uninstall apps").setMessage(msg)
                .setPositiveButton(bloat ? "Remove" : "Uninstall", (d, w) -> {
                    if (Sh.ready()) {
                        bg.execute(() -> {
                            int ok = 0;
                            for (String p : chosen) if (Sh.run((bloat ? "pm uninstall -k --user 0 " : "pm uninstall ") + Sh.q(p)).out.contains("Success")) ok++;
                            int okF = ok;
                            ui.post(() -> { toast("Done: " + okF + " of " + chosen.size()); selected.clear(); load(); });
                        });
                    } else {
                        for (String p : chosen) {
                            Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + p));
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                            try { startActivity(i); } catch (Exception ignored) {}
                        }
                        selected.clear();
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void disableSelected() {
        if (!Sh.ready()) { toast("Connect Shizuku first (card above)."); return; }
        List<String> chosen = new ArrayList<>(selected);
        bg.execute(() -> {
            int ok = 0;
            for (String p : chosen) if (Sh.run("pm disable-user --user 0 " + Sh.q(p)).ok()) ok++;
            int okF = ok;
            ui.post(() -> { toast("Disabled " + okF + " apps"); selected.clear(); load(); });
        });
    }

    private void restoreSelected() {
        if (!Sh.ready()) { toast("Connect Shizuku first (card above)."); return; }
        List<String> chosen = new ArrayList<>(selected);
        bg.execute(() -> {
            int ok = 0;
            for (String p : chosen) {
                Sh.Result r = Sh.run("cmd package install-existing --user 0 " + Sh.q(p) + " ; pm enable " + Sh.q(p));
                if (r.ok() || r.out.toLowerCase(Locale.ROOT).contains("installed") || r.out.contains("enabled")) ok++;
            }
            int okF = ok;
            ui.post(() -> { toast("Restored " + okF + " apps"); selected.clear(); load(); });
        });
    }

    private void saveSelected() {
        List<String> chosen = new ArrayList<>(selected);
        bg.execute(() -> {
            int ok = 0;
            String where = "";
            for (String p : chosen) {
                try { where = saveApk(p); ok++; } catch (Exception e) { /* skip */ }
            }
            int okF = ok;
            String w = where;
            ui.post(() -> { toast("Saved " + okF + " APK" + (okF == 1 ? "" : "s") + " to Downloads/" + w); selected.clear(); rebuild(); });
        });
    }

    /** Copies the app's installer into Downloads/ByteWatch APKs (several parts become one .apks file). */
    private String saveApk(String pkg) throws Exception {
        PackageManager pm = getPackageManager();
        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
        PackageInfo pi = pm.getPackageInfo(pkg, 0);
        String base = (pm.getApplicationLabel(ai) + "_" + (pi.versionName == null ? "" : pi.versionName)).replaceAll("[^\\w.\\- ]", "_");
        boolean split = ai.splitSourceDirs != null && ai.splitSourceDirs.length > 0;
        String name = base + (split ? ".apks" : ".apk");
        String folder = "ByteWatch APKs";
        OutputStream out;
        if (Environment.isExternalStorageManager()) {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), folder);
            dir.mkdirs();
            out = new FileOutputStream(new File(dir, name));
        } else {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + folder);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            out = getContentResolver().openOutputStream(uri);
        }
        try (OutputStream o = out) {
            if (!split) copy(new FileInputStream(ai.sourceDir), o);
            else try (ZipOutputStream z = new ZipOutputStream(o)) {
                List<String> parts = new ArrayList<>();
                parts.add(ai.sourceDir);
                parts.addAll(Arrays.asList(ai.splitSourceDirs));
                for (String part : parts) {
                    z.putNextEntry(new ZipEntry(new File(part).getName()));
                    try (InputStream in = new FileInputStream(part)) { copyNoClose(in, z); }
                    z.closeEntry();
                }
            }
        }
        return folder;
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        try (InputStream i = in) { copyNoClose(i, out); }
    }

    private static void copyNoClose(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[128 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
