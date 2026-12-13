package com.edward.bytewatch;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

/** Every notification of the last 30 days: find deleted WhatsApp messages or something you swiped away. */
public class NotifHistoryActivity extends ToolActivity {
    private String app;      // filter: one app, or null
    private String search = "";
    private LinearLayout listBox;
    private EditText box;

    @Override protected String title() { return "Notification history"; }

    private boolean enabled() {
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(new ComponentName(this, NotifListener.class).flattenToString());
    }

    @Override protected void onResume() {
        super.onResume();
        rebuild();
    }

    @Override protected void fill() {
        if (!enabled()) {
            LinearLayout c = card();
            heading(c, "Turn on notification access");
            note(c, "ByteWatch saves each notification as it arrives, so you can read it later, even if the sender deletes the message or you swipe it away. "
                    + "Everything stays on this phone and is kept for 30 days.\n\nOnly notifications that arrive after you turn this on are saved.");
            button(c, "Turn on", true, v -> {
                try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); } catch (Exception ignored) {}
            });
            return;
        }
        TextView clear = Ui.bold(this, "Clear", 14, Ui.MUTED);
        clear.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
        clear.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Clear history?").setMessage("Deletes every saved notification.")
                .setPositiveButton("Clear", (d, w) -> { NotifStore.get(this).clear(); rebuild(); }).setNegativeButton("Cancel", null).show());
        actions.addView(clear);

        box = new EditText(this);
        box.setHint("Search messages");
        box.setSingleLine(true);
        box.setText(search);
        box.setTextColor(Ui.TEXT);
        box.setHintTextColor(Ui.MUTED);
        box.setBackground(Ui.round(this, Ui.CARD, 14));
        box.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        box.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { search = s.toString(); drawList(); }
        });
        col.addView(box, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 10));

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = Ui.hbox(this);
        chips.addView(Ui.chip(this, "All apps", app == null, v -> { app = null; rebuild(); }), Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        for (String[] a : NotifStore.get(this).apps()) {
            String pkg = a[0];
            chips.addView(Ui.chip(this, label(pkg), pkg.equals(app), v -> { app = pkg; rebuild(); }), Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        }
        hs.addView(chips);
        col.addView(hs, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 12));

        listBox = Ui.vbox(this);
        col.addView(listBox);
        drawList();
    }

    private final java.util.Map<String, String> labels = new java.util.HashMap<>();

    private String label(String pkg) {
        String l = labels.get(pkg);
        if (l == null) {
            try { l = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString(); }
            catch (Exception e) { l = pkg; }
            labels.put(pkg, l);
        }
        return l;
    }

    private void drawList() {
        if (listBox == null) return;
        listBox.removeAllViews();
        List<NotifStore.Item> items = NotifStore.get(this).list(app, search, 300);
        if (items.isEmpty()) {
            LinearLayout c = card(listBox);
            loading(c, search.isEmpty() ? "Nothing saved yet. New notifications will appear here." : "No notifications match \"" + search + "\".");
            return;
        }
        DateFormat time = DateFormat.getTimeInstance(DateFormat.SHORT), day = DateFormat.getDateInstance(DateFormat.FULL);
        String lastDay = "";
        LinearLayout c = null;
        for (NotifStore.Item it : items) {
            String d = dayLabel(it.time, day);
            if (!d.equals(lastDay)) {
                lastDay = d;
                TextView h = Ui.bold(this, d.toUpperCase(), 12, Ui.MUTED);
                h.setLetterSpacing(0.06f);
                listBox.addView(h, Ui.margins(Ui.lp(-1, -2), this, 6, 6, 0, 8));
                c = card(listBox);
            }
            android.graphics.drawable.Drawable icon = null;
            try { icon = getPackageManager().getApplicationIcon(it.pkg); } catch (Exception ignored) {}
            LinearLayout row = row(icon, it.title.isEmpty() ? label(it.pkg) : it.title, it.text, time.format(new Date(it.time)),
                    it.removed ? "swiped away" : null, Ui.MUTED);
            row.setOnClickListener(v -> open(it));
            c.addView(row);
        }
    }

    private static String dayLabel(long t, DateFormat day) {
        Calendar now = Calendar.getInstance(), c = Calendar.getInstance();
        c.setTimeInMillis(t);
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)) return "Today";
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)) return "Yesterday";
        return day.format(new Date(t));
    }

    private void open(NotifStore.Item it) {
        String when = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(it.time));
        new AlertDialog.Builder(this).setTitle(it.title.isEmpty() ? label(it.pkg) : it.title)
                .setMessage(it.text + "\n\n" + label(it.pkg) + " · " + when)
                .setPositiveButton("Copy text", (d, w) -> {
                    ClipboardManager cm = getSystemService(ClipboardManager.class);
                    cm.setPrimaryClip(ClipData.newPlainText("notification", it.text));
                    toast("Copied");
                })
                .setNeutralButton("Open app", (d, w) -> {
                    Intent i = getPackageManager().getLaunchIntentForPackage(it.pkg);
                    if (i != null) startActivity(i);
                })
                .setNegativeButton("Close", null).show();
    }
}
