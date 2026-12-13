package com.edward.bytewatch;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.Switch;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stops chosen apps from using mobile data in the background. Wi-Fi isn't affected. */
public class DataSaverActivity extends ToolActivity {
    private List<Object[]> apps;           // {pkg, uid, mobile bytes 30 days}
    private Set<Integer> restricted = new HashSet<>();
    private Boolean globalSaver;
    private boolean loading;

    @Override protected String title() { return "Mobile data saver"; }

    @Override protected void onResume() {
        super.onResume();
        load();
    }

    @Override protected void onShizukuChanged() { load(); }

    private void load() {
        if (loading) return;
        loading = true;
        bg.execute(() -> {
            List<Object[]> list = new ArrayList<>();
            if (Usage.hasAccess(this)) {
                LocalDate today = LocalDate.now();
                Map<String, Usage.Row> m = Usage.apps(app(), Usage.startOf(today.minusDays(29)), System.currentTimeMillis());
                PackageManager pm = getPackageManager();
                for (Usage.Row r : m.values()) {
                    if (r.key.startsWith("uid:") || r.mobile() <= 0) continue;
                    try { list.add(new Object[]{r.key, pm.getApplicationInfo(r.key, 0).uid, r.mobile()}); } catch (Exception ignored) {}
                }
                Collections.sort(list, (a, b) -> Long.compare((long) b[2], (long) a[2]));
            }
            Set<Integer> rs = new HashSet<>();
            Boolean g = null;
            if (Sh.ready()) {
                Sh.Result r = Sh.run("cmd netpolicy list restrict-background-blacklist");
                for (String part : r.out.replaceAll("[^0-9 ]", " ").trim().split("\\s+")) {
                    try { rs.add(Integer.parseInt(part)); } catch (Exception ignored) {}
                }
                Sh.Result gs = Sh.run("cmd netpolicy get restrict-background");
                g = gs.out.toLowerCase().contains("enabled");
            }
            Boolean gf = g;
            ui.post(() -> { apps = list; restricted = rs; globalSaver = gf; loading = false; rebuild(); });
        });
    }

    @Override protected void fill() {
        LinearLayout intro = card();
        heading(intro, "Save mobile data");
        note(intro, "Switch an app off to stop it using mobile data when you're not using it (updates, syncing, ads). "
                + "It still works normally on Wi-Fi and while it's open on your screen.");

        shizukuCard("With Shizuku, the switches below work directly. Without it, each app opens its own settings page where you turn off \"Allow background data usage\".");

        if (Sh.ready() && globalSaver != null) {
            LinearLayout g = card();
            LinearLayout r = Ui.hbox(this);
            LinearLayout t = Ui.vbox(this);
            t.addView(Ui.bold(this, "Android Data Saver (all apps)", 16, Ui.TEXT));
            note(t, "Blocks background mobile data for every app at once, except ones you allow.");
            r.addView(t, Ui.lp(0, -2, 1));
            Switch sw = toggle(globalSaver, (b, on) -> bg.execute(() -> {
                Sh.run("cmd netpolicy set restrict-background " + on);
                ui.post(this::load);
            }));
            r.addView(sw);
            g.addView(r);
        }

        if (!Usage.hasAccess(this)) {
            LinearLayout c = card();
            heading(c, "Usage access needed");
            note(c, "To list apps by how much mobile data they use, turn on Usage access from ByteWatch's Live page.");
            return;
        }
        LinearLayout c = card();
        heading(c, "Apps that used mobile data (30 days)");
        if (apps == null) { loading(c, "Loading…"); return; }
        if (apps.isEmpty()) { loading(c, "No app has used mobile data in the last 30 days."); return; }
        note(c, "Switch on = may use mobile data in the background.");
        PackageManager pm = getPackageManager();
        for (Object[] a : apps) {
            String pkg = (String) a[0];
            int uid = (int) a[1];
            Drawable icon = null;
            try { icon = pm.getApplicationIcon(pkg); } catch (Exception ignored) {}
            boolean blocked = restricted.contains(uid);
            LinearLayout row = row(icon, Usage.name(this, pkg), Ui.bytes((long) a[2]) + " mobile data" + (blocked ? " · background blocked" : ""), null, null, 0);
            if (Sh.ready()) {
                Switch sw = toggle(!blocked, (b, on) -> bg.execute(() -> {
                    Sh.run("cmd netpolicy " + (on ? "remove" : "add") + " restrict-background-blacklist " + uid);
                    ui.post(this::load);
                }));
                row.addView(sw);
            } else {
                row.setOnClickListener(v -> {
                    try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))); } catch (Exception ignored) {}
                    toast("Tap Mobile data › turn off \"Allow background data usage\"");
                });
            }
            c.addView(row);
        }
    }
}
