package com.edward.bytewatch;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A small app drawer: add ByteWatch to the apps allowed in battery saver, then open any other app from here. */
public class LauncherActivity extends ToolActivity {
    private static final String KEY = "launcherApps";

    static List<String> chosen(Context c) {
        String s = Prefs.sp(c).getString(KEY, "");
        List<String> l = new ArrayList<>();
        for (String p : s.split(",")) if (!p.trim().isEmpty()) l.add(p.trim());
        return l;
    }

    static boolean hasApps(Context c) { return !chosen(c).isEmpty(); }

    private void save(List<String> l) { Prefs.sp(this).edit().putString(KEY, TextUtils.join(",", l)).apply(); }

    @Override protected String title() { return "App launcher"; }

    @Override protected void fill() {
        TextView edit = Ui.bold(this, "Edit", 15, Ui.DOWN);
        edit.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
        edit.setOnClickListener(v -> pick());
        actions.addView(edit);

        List<String> apps = chosen(this);
        PackageManager pm = getPackageManager();
        // drop apps that were uninstalled
        List<String> live = new ArrayList<>();
        for (String p : apps) if (pm.getLaunchIntentForPackage(p) != null) live.add(p);
        if (live.size() != apps.size()) save(live);

        if (live.isEmpty()) {
            LinearLayout c = card();
            heading(c, "Your apps for battery saver");
            note(c, "In Samsung's Maximum power saving mode only a few apps are allowed. Add ByteWatch as one of them, "
                    + "then put any other apps you need here and open them with one tap.\n\n"
                    + "When the phone is in power saving mode, ByteWatch opens straight into this list (you can turn that off in Settings).");
            button(c, "Choose apps", true, v -> pick());
            return;
        }

        LinearLayout grid = card();
        LinearLayout row = null;
        for (int i = 0; i < live.size(); i++) {
            if (i % 4 == 0) {
                row = Ui.hbox(this);
                row.setGravity(Gravity.TOP);
                grid.addView(row, Ui.margins(Ui.lp(-1, -2), this, 0, i == 0 ? 0 : 10, 0, 0));
            }
            String pkg = live.get(i);
            row.addView(tile(pkg), Ui.lp(0, -2, 1));
        }
        for (int pad = live.size() % 4; pad != 0 && pad < 4; pad++) row.addView(new TextView(this), Ui.lp(0, 1, 1));

        LinearLayout tip = card();
        heading(tip, "If an app doesn't open");
        note(tip, "Some battery saver modes stop one app opening another. Long-press the app and choose \"Open via Settings\": "
                + "it opens that app's settings page, where you tap Open.");
    }

    private LinearLayout tile(String pkg) {
        PackageManager pm = getPackageManager();
        LinearLayout t = Ui.vbox(this);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8));
        Ui.clickable(t, Ui.CARD, 14);
        ImageView iv = new ImageView(this);
        try { iv.setImageDrawable(pm.getApplicationIcon(pkg)); } catch (Exception ignored) {}
        t.addView(iv, Ui.lp(Ui.dp(this, 52), Ui.dp(this, 52)));
        TextView n = Ui.text(this, Usage.name(this, pkg), 12, Ui.TEXT);
        n.setGravity(Gravity.CENTER);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        n.setPadding(0, Ui.dp(this, 6), 0, 0);
        t.addView(n, Ui.lp(-1, -2));
        t.setOnClickListener(v -> launch(pkg));
        t.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this).setTitle(Usage.name(this, pkg))
                    .setItems(new String[]{"Open", "Open via Settings", "Remove from list"}, (d, w) -> {
                        if (w == 0) launch(pkg);
                        else if (w == 1) viaSettings(pkg);
                        else { List<String> l = chosen(this); l.remove(pkg); save(l); rebuild(); }
                    }).show();
            return true;
        });
        return t;
    }

    private void launch(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) { viaSettings(pkg); return; }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); }
        catch (Exception e) { viaSettings(pkg); }
    }

    private void viaSettings(String pkg) {
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Exception ignored) {}
    }

    /** Pick apps from everything on the home screen. */
    private void pick() {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
        List<String[]> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : all) {
            String p = r.activityInfo.packageName;
            if (p.equals(getPackageName()) || !seen.add(p)) continue;
            items.add(new String[]{p, r.loadLabel(pm).toString()});
        }
        Collections.sort(items, (a, b) -> a[1].compareToIgnoreCase(b[1]));
        List<String> current = chosen(this);
        String[] labels = new String[items.size()];
        boolean[] checked = new boolean[items.size()];
        for (int i = 0; i < items.size(); i++) { labels[i] = items.get(i)[1]; checked[i] = current.contains(items.get(i)[0]); }
        new AlertDialog.Builder(this).setTitle("Apps in your launcher")
                .setMultiChoiceItems(labels, checked, (d, w, on) -> checked[w] = on)
                .setPositiveButton("Save", (d, w) -> {
                    List<String> keep = new ArrayList<>();
                    for (String p : current) {               // keep the existing order first
                        for (int i = 0; i < items.size(); i++) if (items.get(i)[0].equals(p) && checked[i]) keep.add(p);
                    }
                    for (int i = 0; i < items.size(); i++) if (checked[i] && !keep.contains(items.get(i)[0])) keep.add(items.get(i)[0]);
                    save(keep);
                    rebuild();
                })
                .setNegativeButton("Cancel", null).show();
    }

}
