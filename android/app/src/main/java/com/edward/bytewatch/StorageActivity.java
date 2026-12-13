package com.edward.bytewatch;

import android.app.AlertDialog;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Environment;
import android.os.Process;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Deep storage cleaner: what fills the phone, junk, big files, duplicates, WhatsApp media, app sizes, caches. */
public class StorageActivity extends ToolActivity {
    static final String[] CATS = {"Images", "Videos", "Audio", "Documents", "APK files", "Archives", "Other"};
    static final int[] CAT_COLORS = {0xFF3B82F6, 0xFF8B5CF6, 0xFF0EA5E9, 0xFF6366F1, 0xFFF59E0B, 0xFF14B8A6, 0xFF94A3B8};
    static final long BIG = 50L * 1024 * 1024;

    static final class F {
        final File file; final long size, time; final int cat;
        F(File f, long s, long t, int c) { file = f; size = s; time = t; cat = c; }
    }

    /** A list of files to review, with which ones start ticked. */
    static final class Review {
        String title, hint;
        final List<F> files = new ArrayList<>();
        final Set<File> selected = new HashSet<>();
        final List<File> emptyDirs = new ArrayList<>();
        boolean groups; // duplicates: show a divider between sets
        final List<Integer> groupStarts = new ArrayList<>();
    }

    // scan results (kept while the screen is open)
    private List<F> all;
    private final long[] catSize = new long[CATS.length];
    private final List<F> junkThumbs = new ArrayList<>(), junkTemp = new ArrayList<>(), junkApk = new ArrayList<>();
    private final List<File> emptyDirs = new ArrayList<>();
    private long scannedAt;
    private boolean scanning;
    private int scannedCount;
    private Review review; // non-null: showing a file list
    private List<List<F>> dupes;
    private boolean dupeRunning;
    private String dupeProgress = "";

    @Override protected String title() { return review != null ? review.title : "Storage"; }

    @Override public void onBackPressed() {
        if (review != null) { review = null; recreateFrame(); return; }
        super.onBackPressed();
    }

    private void recreateFrame() {
        build(); // the title changes between the overview and a list
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    @Override protected void onResume() {
        super.onResume();
        if (all == null && !scanning && Environment.isExternalStorageManager()) scan();
        else if (review == null) rebuild();
    }

    @Override protected void fill() {
        if (review != null) { fillReview(); return; }

        // ---- phone storage ----
        LinearLayout c = card();
        StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
        long total = fs.getTotalBytes(), free = fs.getAvailableBytes(), used = total - free;
        heading(c, Ui.bytes(used) + " used of " + Ui.bytes(total));
        note(c, Ui.bytes(free) + " free");
        c.addView(bar(used, total, Ui.DOWN), Ui.margins(Ui.lp(-1, Ui.dp(this, 10)), this, 0, 12, 0, 4));

        if (!Environment.isExternalStorageManager()) {
            LinearLayout p = card();
            heading(p, "Allow access to all files");
            note(p, "To find junk, big files and duplicates anywhere on the phone, Android needs you to allow \"All files access\" for ByteWatch. Nothing is deleted without you choosing it.");
            button(p, "Allow", true, v -> {
                try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
            });
            appSection();
            return;
        }

        if (scanning || all == null) {
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setIndeterminate(true);
            c.addView(pb, Ui.margins(Ui.lp(-1, -2), this, 0, 8, 0, 0));
            note(c, "Looking through your files… " + scannedCount + " so far");
            return;
        }

        // categories
        long sum = 0;
        for (long s : catSize) sum += s;
        LinearLayout stack = Ui.hbox(this);
        for (int i = 0; i < CATS.length; i++) {
            if (catSize[i] <= 0) continue;
            View seg = new View(this);
            seg.setBackgroundColor(CAT_COLORS[i]);
            stack.addView(seg, Ui.lp(0, -1, Math.max(0.01f, catSize[i] / (float) Math.max(1, sum))));
        }
        stack.setClipToOutline(true);
        stack.setBackground(Ui.round(this, Ui.CARD2, 5));
        c.addView(stack, Ui.margins(Ui.lp(-1, Ui.dp(this, 10)), this, 0, 14, 0, 6));
        for (int i = 0; i < CATS.length; i++) {
            final int cat = i;
            LinearLayout r = row(null, CATS[i], null, Ui.bytes(catSize[i]), null, 0);
            ((TextView) ((LinearLayout) r.getChildAt(1)).getChildAt(0)).setTextColor(Ui.TEXT);
            View dot = r.getChildAt(0);
            dot.setBackground(Ui.round(this, CAT_COLORS[i], 6));
            ((TextView) dot).setText("");
            r.setOnClickListener(v -> openCategory(cat));
            c.addView(r);
        }
        note(c, "Tap a type to see its biggest files. Scanned " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(scannedAt)) + ".");
        LinearLayout rr = buttons(c);
        inRow(rr, "Scan again", false, v -> scan());

        // ---- junk ----
        section("Clean up");
        long junk = sizeOf(junkThumbs) + sizeOf(junkTemp) + sizeOf(junkApk);
        LinearLayout j = card();
        heading(j, "Junk files: " + Ui.bytes(junk));
        note(j, "Thumbnail caches " + Ui.bytes(sizeOf(junkThumbs)) + " · temporary & log files " + Ui.bytes(sizeOf(junkTemp))
                + " · installer (APK) files " + Ui.bytes(sizeOf(junkApk)) + " · " + emptyDirs.size() + " empty folders");
        button(j, "Review & clean", true, v -> openJunk());

        LinearLayout big = card();
        List<F> bigs = new ArrayList<>();
        for (F f : all) if (f.size >= BIG) bigs.add(f);
        heading(big, "Big files: " + bigs.size() + " (" + Ui.bytes(sizeOf(bigs)) + ")");
        note(big, "Files over 50 MB, biggest first. Old videos and downloads are usually here.");
        button(big, "Review", false, v -> openList("Big files", "Files over 50 MB", bigs, false));

        LinearLayout du = card();
        if (dupes == null) {
            heading(du, "Duplicate files");
            note(du, dupeRunning ? dupeProgress : "Finds exact copies (same content, byte for byte), e.g. photos saved twice or files downloaded again.");
            if (!dupeRunning) button(du, "Find duplicates", false, v -> findDupes());
        } else {
            long waste = 0;
            int n = 0;
            for (List<F> g : dupes) { for (int i = 1; i < g.size(); i++) { waste += g.get(i).size; n++; } }
            heading(du, "Duplicates: " + n + " extra copies (" + Ui.bytes(waste) + ")");
            note(du, "Keeps the oldest copy of each file ticked off; the extra copies are ticked for deleting.");
            button(du, "Review", false, v -> openDupes());
        }

        whatsAppSection();
        appSection();
        deepSection();
    }

    private View bar(long part, long whole, int color) {
        LinearLayout b = Ui.hbox(this);
        b.setBackground(Ui.round(this, Ui.CARD2, 5));
        b.setClipToOutline(true);
        View f = new View(this);
        f.setBackground(Ui.round(this, color, 5));
        b.addView(f, Ui.lp(0, -1, Math.max(0.001f, part / (float) Math.max(1, whole))));
        View rest = new View(this);
        b.addView(rest, Ui.lp(0, -1, Math.max(0.001f, 1 - part / (float) Math.max(1, whole))));
        return b;
    }

    static long sizeOf(List<F> l) { long s = 0; for (F f : l) s += f.size; return s; }

    // ------------------------------------------------------------ scanning

    private static int category(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        switch (ext) {
            case "jpg": case "jpeg": case "png": case "webp": case "gif": case "heic": case "heif": case "bmp": case "dng": return 0;
            case "mp4": case "mkv": case "3gp": case "avi": case "mov": case "webm": case "m4v": case "ts": return 1;
            case "mp3": case "m4a": case "aac": case "opus": case "ogg": case "wav": case "flac": case "amr": case "3ga": return 2;
            case "pdf": case "doc": case "docx": case "xls": case "xlsx": case "ppt": case "pptx": case "txt": case "csv": case "odt": case "rtf": case "epub": return 3;
            case "apk": case "apks": case "xapk": case "apkm": return 4;
            case "zip": case "rar": case "7z": case "tar": case "gz": case "obb": return 5;
            default: return 6;
        }
    }

    private static final Set<String> KEEP_DIRS = new HashSet<>(Arrays.asList(
            "dcim", "download", "pictures", "music", "movies", "documents", "android", "alarms", "notifications",
            "podcasts", "ringtones", "audiobooks", "recordings"));

    private void scan() {
        if (scanning) return;
        scanning = true;
        scannedCount = 0;
        dupes = null;
        rebuild();
        bg.execute(() -> {
            File root = Environment.getExternalStorageDirectory();
            List<F> found = new ArrayList<>();
            long[] cs = new long[CATS.length];
            List<F> thumbs = new ArrayList<>(), temp = new ArrayList<>(), apk = new ArrayList<>();
            List<File> empty = new ArrayList<>();
            ArrayDeque<File> stack = new ArrayDeque<>();
            stack.push(root);
            String rootPath = root.getAbsolutePath();
            long lastUi = 0;
            while (!stack.isEmpty()) {
                File dir = stack.pop();
                String rel = dir.getAbsolutePath().substring(rootPath.length());
                if (rel.equalsIgnoreCase("/Android/data") || rel.equalsIgnoreCase("/Android/obb")) continue;
                File[] kids = dir.listFiles();
                if (kids == null) continue;
                if (kids.length == 0 && !dir.equals(root)) {
                    String parent = dir.getParentFile() == null ? "" : dir.getParentFile().getAbsolutePath();
                    if (!(parent.equals(rootPath) && KEEP_DIRS.contains(dir.getName().toLowerCase(Locale.ROOT)))) empty.add(dir);
                    continue;
                }
                boolean thumbDir = dir.getName().equalsIgnoreCase(".thumbnails");
                for (File k : kids) {
                    if (k.isDirectory()) { stack.push(k); continue; }
                    long len = k.length();
                    String name = k.getName();
                    int cat = category(name);
                    F f = new F(k, len, k.lastModified(), cat);
                    found.add(f);
                    cs[cat] += len;
                    String low = name.toLowerCase(Locale.ROOT);
                    if (thumbDir) thumbs.add(f);
                    else if (low.endsWith(".tmp") || low.endsWith(".temp") || low.endsWith(".log") || low.endsWith(".crdownload")
                            || low.endsWith(".part") || low.endsWith(".partial")) temp.add(f);
                    else if (cat == 4) apk.add(f);
                    scannedCount++;
                }
                long now = System.currentTimeMillis();
                if (now - lastUi > 400) { lastUi = now; ui.post(() -> { if (review == null && scanning) rebuild(); }); }
            }
            Collections.sort(found, (a, b) -> Long.compare(b.size, a.size));
            ui.post(() -> {
                all = found;
                System.arraycopy(cs, 0, catSize, 0, cs.length);
                junkThumbs.clear(); junkThumbs.addAll(thumbs);
                junkTemp.clear(); junkTemp.addAll(temp);
                junkApk.clear(); junkApk.addAll(apk);
                emptyDirs.clear(); emptyDirs.addAll(empty);
                scannedAt = System.currentTimeMillis();
                scanning = false;
                if (review == null) rebuild();
            });
        });
    }

    // ------------------------------------------------------------ reviews

    private void show(Review r) {
        review = r;
        recreateFrame();
    }

    private void openCategory(int cat) {
        List<F> l = new ArrayList<>();
        for (F f : all) if (f.cat == cat) l.add(f);
        openList(CATS[cat], "Biggest first. Tick what you want to delete.", l, false);
    }

    private void openList(String title, String hint, List<F> files, boolean selectAll) {
        Review r = new Review();
        r.title = title;
        r.hint = hint;
        r.files.addAll(files);
        if (selectAll) for (F f : files) r.selected.add(f.file);
        show(r);
    }

    private void openJunk() {
        Review r = new Review();
        r.title = "Junk files";
        r.hint = "Ticked items are safe to delete. Installer (APK) files aren't ticked, in case you want to keep one.";
        r.files.addAll(junkThumbs);
        r.files.addAll(junkTemp);
        for (F f : junkThumbs) r.selected.add(f.file);
        for (F f : junkTemp) r.selected.add(f.file);
        r.files.addAll(junkApk);
        r.emptyDirs.addAll(emptyDirs);
        show(r);
    }

    private void openDupes() {
        Review r = new Review();
        r.title = "Duplicates";
        r.hint = "Each set is the same file saved more than once. The oldest copy is kept (not ticked).";
        r.groups = true;
        for (List<F> g : dupes) {
            r.groupStarts.add(r.files.size());
            List<F> sorted = new ArrayList<>(g);
            Collections.sort(sorted, (a, b) -> Long.compare(a.time, b.time));
            for (int i = 0; i < sorted.size(); i++) {
                r.files.add(sorted.get(i));
                if (i > 0) r.selected.add(sorted.get(i).file);
            }
        }
        show(r);
    }

    private TextView deleteBtn;

    private void fillReview() {
        Review r = review;
        LinearLayout top = card();
        note(top, r.hint).setPadding(0, 0, 0, 0);
        LinearLayout br = buttons(top);
        inRow(br, "Tick all", false, v -> { for (F f : r.files) r.selected.add(f.file); rebuild(); });
        inRow(br, "Untick all", false, v -> { r.selected.clear(); rebuild(); });
        if (r.title.startsWith("WhatsApp"))
            inRow(br, "Older than 30 days", false, v -> {
                r.selected.clear();
                long cut = System.currentTimeMillis() - 30L * 86400_000L;
                for (F f : r.files) if (f.time < cut) r.selected.add(f.file);
                rebuild();
            });
        deleteBtn = button(top, "", true, v -> confirmDelete(r));
        updateDeleteLabel(r);

        LinearLayout list = card();
        if (r.files.isEmpty() && r.emptyDirs.isEmpty()) { loading(list, "Nothing here. Nice and clean."); return; }
        int limit = Math.min(r.files.size(), 400);
        DateFormat df = DateFormat.getDateInstance(DateFormat.MEDIUM);
        for (int i = 0; i < limit; i++) {
            if (r.groups && r.groupStarts.contains(i) && i > 0) {
                View div = new View(this);
                div.setBackgroundColor(Ui.BORDER);
                list.addView(div, Ui.margins(Ui.lp(-1, Ui.dp(this, 1)), this, 0, 6, 0, 6));
            }
            F f = r.files.get(i);
            String folder = f.file.getParent() == null ? "" : f.file.getParent().replace(Environment.getExternalStorageDirectory().getAbsolutePath(), "Phone");
            LinearLayout row = Ui.hbox(this);
            CheckBox cb = check(r.selected.contains(f.file));
            cb.setClickable(false);
            row.addView(cb);
            LinearLayout inner = row(null, f.file.getName(), df.format(new Date(f.time)) + " · " + folder, Ui.bytes(f.size), null, 0);
            ((TextView) inner.getChildAt(0)).setText(String.valueOf(CATS[f.cat].charAt(0)));
            inner.getChildAt(0).setBackground(Ui.round(this, (CAT_COLORS[f.cat] & 0x00FFFFFF) | 0x33000000, 10));
            row.addView(inner, Ui.lp(0, -2, 1));
            View.OnClickListener toggle = v -> {
                if (r.selected.contains(f.file)) r.selected.remove(f.file); else r.selected.add(f.file);
                cb.setChecked(r.selected.contains(f.file));
                updateDeleteLabel(r);
            };
            row.setOnClickListener(toggle);
            inner.setOnClickListener(toggle);
            list.addView(row);
        }
        if (r.files.size() > limit) note(list, "Showing the first " + limit + " of " + r.files.size() + " files.");
        if (!r.emptyDirs.isEmpty()) note(list, r.emptyDirs.size() + " empty folders will also be removed.");
    }

    private void updateDeleteLabel(Review r) {
        long s = 0;
        int n = 0;
        for (F f : r.files) if (r.selected.contains(f.file)) { s += f.size; n++; }
        int extra = r.emptyDirs.size();
        deleteBtn.setText(n + extra == 0 ? "Nothing ticked" : "Delete " + n + " files (" + Ui.bytes(s) + ")" + (extra > 0 ? " + " + extra + " empty folders" : ""));
        deleteBtn.setAlpha(n + extra == 0 ? 0.5f : 1f);
    }

    private void confirmDelete(Review r) {
        List<F> chosen = new ArrayList<>();
        for (F f : r.files) if (r.selected.contains(f.file)) chosen.add(f);
        if (chosen.isEmpty() && r.emptyDirs.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle("Delete for good?")
                .setMessage(chosen.size() + " files (" + Ui.bytes(sizeOf(chosen)) + ") will be deleted. This can't be undone.")
                .setPositiveButton("Delete", (d, w) -> bg.execute(() -> {
                    int ok = 0;
                    long freed = 0;
                    Set<File> gone = new HashSet<>();
                    for (F f : chosen) if (f.file.delete()) { ok++; freed += f.size; gone.add(f.file); }
                    for (File dir : r.emptyDirs) dir.delete();
                    final int okF = ok;
                    final long freedF = freed;
                    ui.post(() -> {
                        toast("Deleted " + okF + " files, freed " + Ui.bytes(freedF));
                        forget(gone);
                        r.files.removeIf(f -> gone.contains(f.file));
                        r.selected.removeAll(gone);
                        r.emptyDirs.clear();
                        if (emptyDirsCleared(r)) emptyDirs.clear();
                        rebuild();
                    });
                }))
                .setNegativeButton("Cancel", null).show();
    }

    private boolean emptyDirsCleared(Review r) { return "Junk files".equals(r.title); }

    /** Removes deleted files from the scan results so the overview stays right. */
    private void forget(Set<File> gone) {
        if (all == null) return;
        List<F> keep = new ArrayList<>();
        Arrays.fill(catSize, 0);
        for (F f : all) if (!gone.contains(f.file)) { keep.add(f); catSize[f.cat] += f.size; }
        all = keep;
        junkThumbs.removeIf(f -> gone.contains(f.file));
        junkTemp.removeIf(f -> gone.contains(f.file));
        junkApk.removeIf(f -> gone.contains(f.file));
        if (dupes != null) {
            List<List<F>> left = new ArrayList<>();
            for (List<F> g : dupes) {
                List<F> ng = new ArrayList<>();
                for (F f : g) if (!gone.contains(f.file)) ng.add(f);
                if (ng.size() > 1) left.add(ng);
            }
            dupes = left;
        }
    }

    // ------------------------------------------------------------ duplicates

    private void findDupes() {
        if (all == null || dupeRunning) return;
        dupeRunning = true;
        dupeProgress = "Comparing files…";
        rebuild();
        List<F> files = new ArrayList<>(all);
        bg.execute(() -> {
            Map<Long, List<F>> bySize = new HashMap<>();
            for (F f : files) {
                if (f.size < 16 * 1024 || f.file.getPath().contains("/.thumbnails/")) continue;
                List<F> l = bySize.get(f.size);
                if (l == null) bySize.put(f.size, l = new ArrayList<>());
                l.add(f);
            }
            List<List<F>> candidates = new ArrayList<>();
            for (List<F> l : bySize.values()) if (l.size() > 1) candidates.add(l);
            List<List<F>> result = new ArrayList<>();
            int done = 0;
            for (List<F> l : candidates) {
                Map<String, List<F>> byQuick = new HashMap<>();
                for (F f : l) {
                    String h = quickHash(f.file, f.size);
                    if (h == null) continue;
                    List<F> g = byQuick.get(h);
                    if (g == null) byQuick.put(h, g = new ArrayList<>());
                    g.add(f);
                }
                for (List<F> g : byQuick.values()) {
                    if (g.size() < 2) continue;
                    Map<String, List<F>> byFull = new LinkedHashMap<>();
                    for (F f : g) {
                        String h = fullHash(f.file);
                        if (h == null) continue;
                        List<F> gg = byFull.get(h);
                        if (gg == null) byFull.put(h, gg = new ArrayList<>());
                        gg.add(f);
                    }
                    for (List<F> gg : byFull.values()) if (gg.size() > 1) result.add(gg);
                }
                done++;
                if (done % 20 == 0) {
                    final String p = "Comparing files… " + done + " of " + candidates.size() + " size groups";
                    ui.post(() -> { dupeProgress = p; if (review == null) rebuild(); });
                }
            }
            Collections.sort(result, (a, b) -> Long.compare(b.get(0).size * (b.size() - 1), a.get(0).size * (a.size() - 1)));
            ui.post(() -> { dupes = result; dupeRunning = false; if (review == null) rebuild(); });
        });
    }

    private static String quickHash(File f, long size) {
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[(int) Math.min(65536, size)];
            raf.readFully(buf);
            md.update(buf);
            if (size > 65536) {
                raf.seek(size - buf.length);
                raf.readFully(buf);
                md.update(buf);
            }
            return hex(md.digest());
        } catch (Exception e) { return null; }
    }

    private static String fullHash(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (Exception e) { return null; }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    // ------------------------------------------------------------ WhatsApp

    private void whatsAppSection() {
        File base = new File(Environment.getExternalStorageDirectory(), "Android/media/com.whatsapp/WhatsApp/Media");
        File biz = new File(Environment.getExternalStorageDirectory(), "Android/media/com.whatsapp.w4b/WhatsApp Business/Media");
        if (!base.exists() && !biz.exists()) return;
        section("WhatsApp");
        for (File m : new File[]{base, biz}) {
            if (!m.exists()) continue;
            boolean isBiz = m == biz;
            LinearLayout c = card();
            String prefix = m.getAbsolutePath() + "/";
            Map<String, List<F>> groups = new LinkedHashMap<>();
            String[][] kinds = {{"WhatsApp Images", "Photos"}, {"WhatsApp Video", "Videos"}, {"WhatsApp Voice Notes", "Voice notes"},
                    {"WhatsApp Audio", "Audio"}, {"WhatsApp Documents", "Documents"}, {"WhatsApp Animated Gifs", "GIFs"},
                    {"WhatsApp Stickers", "Stickers"}, {"WhatsApp Video Notes", "Video notes"}};
            for (String[] k : kinds) groups.put(k[1], new ArrayList<>());
            long total = 0;
            for (F f : all) {
                String p = f.file.getAbsolutePath();
                if (!p.startsWith(prefix)) continue;
                total += f.size;
                for (String[] k : kinds)
                    if (p.startsWith(prefix + (isBiz ? k[0].replace("WhatsApp", "WhatsApp Business") : k[0]) + "/")) { groups.get(k[1]).add(f); break; }
            }
            heading(c, (isBiz ? "WhatsApp Business media: " : "WhatsApp media: ") + Ui.bytes(total));
            note(c, "Includes photos and videos people sent you, and \"Sent\" copies of what you sent.");
            for (Map.Entry<String, List<F>> e : groups.entrySet()) {
                if (e.getValue().isEmpty()) continue;
                List<F> l = e.getValue();
                Collections.sort(l, (a, b) -> Long.compare(a.time, b.time));
                LinearLayout r = row(null, e.getKey(), l.size() + " files", Ui.bytes(sizeOf(l)), null, 0);
                String t = (isBiz ? "WhatsApp Business " : "WhatsApp ") + e.getKey().toLowerCase(Locale.ROOT);
                r.setOnClickListener(v -> openList(t, "Oldest first. \"Older than 30 days\" ticks the old ones.", l, false));
                c.addView(r);
            }
        }
    }

    // ------------------------------------------------------------ apps

    private void appSection() {
        section("Apps");
        LinearLayout c = card();
        heading(c, "Space used by each app");
        if (!Usage.hasAccess(this)) {
            note(c, "Needs Usage access (the same permission as the data counter). Turn it on from ByteWatch's Live page.");
            return;
        }
        note(c, "App, its data and its cache. Tap an app to open its settings (Clear cache / Clear storage).");
        button(c, "Show app sizes", false, v -> {
            v.setEnabled(false);
            ((TextView) v).setText("Measuring…");
            bg.execute(() -> {
                List<Object[]> rows = appSizes();
                ui.post(() -> showAppSizes(c, rows, v));
            });
        });
    }

    private List<Object[]> appSizes() {
        List<Object[]> out = new ArrayList<>();
        try {
            StorageStatsManager ssm = getSystemService(StorageStatsManager.class);
            PackageManager pm = getPackageManager();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                try {
                    StorageStats st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, Process.myUserHandle());
                    long tot = st.getAppBytes() + st.getDataBytes();
                    if (tot < 1024 * 1024) continue;
                    out.add(new Object[]{ai.packageName, pm.getApplicationLabel(ai).toString(), st.getAppBytes(), st.getDataBytes(), st.getCacheBytes()});
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        Collections.sort(out, (a, b) -> Long.compare((long) b[2] + (long) b[3], (long) a[2] + (long) a[3]));
        return out;
    }

    private void showAppSizes(LinearLayout c, List<Object[]> rows, View btn) {
        c.removeView(btn);
        long cache = 0;
        for (Object[] r : rows) cache += (long) r[4];
        note(c, "All apps' caches together: " + Ui.bytes(cache) + (Sh.ready() ? " (clear them all below)" : ""));
        int n = 0;
        for (Object[] r : rows) {
            if (n++ >= 60) break;
            String pkg = (String) r[0];
            long app = (long) r[2], data = (long) r[3], cch = (long) r[4];
            android.graphics.drawable.Drawable icon = null;
            try { icon = getPackageManager().getApplicationIcon(pkg); } catch (Exception ignored) {}
            LinearLayout row = row(icon, (String) r[1], "App " + Ui.bytes(app) + " · data " + Ui.bytes(data) + " · cache " + Ui.bytes(cch),
                    Ui.bytes(app + data), null, 0);
            row.setOnClickListener(v -> {
                try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))); } catch (Exception ignored) {}
            });
            c.addView(row);
        }
    }

    // ------------------------------------------------------------ Shizuku powers

    private void deepSection() {
        section("Deep clean");
        if (!Sh.ready()) {
            shizukuCard("Clear every app's cache in one tap, and find folders left behind by apps you already uninstalled (inside Android/data, which normal apps can't open).");
            return;
        }
        LinearLayout c = card();
        heading(c, "Clear all app caches");
        note(c, "Deletes temporary files every app keeps. Apps stay logged in and keep their data; they rebuild caches as needed.");
        button(c, "Clear all caches", true, v -> {
            v.setEnabled(false);
            ((TextView) v).setText("Clearing…");
            bg.execute(() -> {
                long before = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
                Sh.Result r = Sh.run("pm trim-caches 999G");
                long after = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
                ui.post(() -> {
                    toast(r.ok() ? "Freed " + Ui.bytes(Math.max(0, after - before)) : "Couldn't clear caches: " + r.err);
                    rebuild();
                });
            });
        });

        LinearLayout l = card();
        heading(l, "Leftovers from removed apps");
        note(l, "Folders in Android/data and Android/obb that belong to apps no longer installed.");
        button(l, "Look for leftovers", false, v -> {
            v.setEnabled(false);
            ((TextView) v).setText("Looking…");
            bg.execute(() -> {
                List<String[]> left = leftovers();
                ui.post(() -> showLeftovers(l, v, left));
            });
        });
    }

    private List<String[]> leftovers() {
        Set<String> installed = new HashSet<>();
        for (ApplicationInfo ai : getPackageManager().getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES))
            installed.add(ai.packageName);
        List<String[]> out = new ArrayList<>();
        for (String area : new String[]{"data", "obb"}) {
            Sh.Result r = Sh.run("ls /sdcard/Android/" + area);
            if (!r.ok()) continue;
            for (String name : r.out.split("\n")) {
                name = name.trim();
                if (name.isEmpty() || name.startsWith(".") || installed.contains(name)) continue;
                String path = "/sdcard/Android/" + area + "/" + name;
                Sh.Result du = Sh.run("du -sk " + Sh.q(path));
                long kb = 0;
                try { kb = Long.parseLong(du.out.split("\\s+")[0]); } catch (Exception ignored) {}
                out.add(new String[]{path, String.valueOf(kb * 1024)});
            }
        }
        return out;
    }

    private void showLeftovers(LinearLayout c, View btn, List<String[]> left) {
        c.removeView(btn);
        if (left.isEmpty()) { note(c, "None found. Nothing left behind."); return; }
        long total = 0;
        for (String[] s : left) {
            total += Long.parseLong(s[1]);
            c.addView(row(null, s[0].substring(s[0].lastIndexOf('/') + 1), s[0].replace("/sdcard", "Phone"), Ui.bytes(Long.parseLong(s[1])), null, 0));
        }
        long t = total;
        button(c, "Delete all leftovers (" + Ui.bytes(total) + ")", true, v -> new AlertDialog.Builder(this)
                .setTitle("Delete leftovers?").setMessage(left.size() + " folders (" + Ui.bytes(t) + ") from uninstalled apps will be deleted.")
                .setPositiveButton("Delete", (d, w) -> bg.execute(() -> {
                    for (String[] s : left) Sh.run("rm -rf " + Sh.q(s[0]));
                    ui.post(() -> { toast("Leftovers deleted"); rebuild(); });
                }))
                .setNegativeButton("Cancel", null).show());
    }
}
