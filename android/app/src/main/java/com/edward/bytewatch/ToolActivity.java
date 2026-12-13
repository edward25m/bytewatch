package com.edward.bytewatch;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/** Shared frame for every tool: a title bar with a back arrow, and a scrolling column of cards. */
public abstract class ToolActivity extends Activity {
    protected final Handler ui = new Handler(Looper.getMainLooper());
    protected final ExecutorService bg = Executors.newFixedThreadPool(2);
    protected LinearLayout col, actions;
    protected ScrollView scroll;
    private final Shizuku.OnRequestPermissionResultListener shizukuResult = (code, result) -> ui.post(this::onShizukuChanged);
    private final Shizuku.OnBinderReceivedListener binderIn = () -> ui.post(this::onShizukuChanged);
    private final Shizuku.OnBinderDeadListener binderOut = () -> ui.post(this::onShizukuChanged);

    protected abstract String title();
    protected abstract void fill();

    /** Override to rebuild parts that depend on Shizuku. */
    protected void onShizukuChanged() { rebuild(); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            Shizuku.addRequestPermissionResultListener(shizukuResult);
            Shizuku.addBinderReceivedListener(binderIn);
            Shizuku.addBinderDeadListener(binderOut);
        } catch (Throwable ignored) {}
        build();
    }

    @Override protected void onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuResult);
            Shizuku.removeBinderReceivedListener(binderIn);
            Shizuku.removeBinderDeadListener(binderOut);
        } catch (Throwable ignored) {}
        bg.shutdownNow();
        super.onDestroy();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    protected void build() {
        Ui.load(this);
        Ui.styleBars(this);
        LinearLayout root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);
        root.setFitsSystemWindows(true);

        LinearLayout bar = Ui.hbox(this);
        bar.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 2));
        TextView back = Ui.bold(this, "←", 22, Ui.TEXT);
        back.setGravity(Gravity.CENTER);
        Ui.clickable(back, Ui.BG, 22);
        back.setOnClickListener(v -> finish());
        bar.addView(back, Ui.lp(Ui.dp(this, 46), Ui.dp(this, 46)));
        TextView t = Ui.bold(this, title(), 20, Ui.TEXT);
        t.setPadding(Ui.dp(this, 6), 0, 0, 0);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(t, Ui.lp(0, -2, 1));
        actions = Ui.hbox(this);
        bar.addView(actions);
        root.addView(bar);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        col = Ui.vbox(this);
        int p = Ui.dp(this, 16);
        col.setPadding(p, Ui.dp(this, 6), p, p);
        scroll.addView(col, new ViewGroup.LayoutParams(-1, -2));
        root.addView(scroll, Ui.lp(-1, 0, 1));
        setContentView(root);
        fill();
    }

    protected void rebuild() {
        int y = scroll == null ? 0 : scroll.getScrollY();
        col.removeAllViews();
        actions.removeAllViews();
        fill();
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    // ---------------- building blocks ----------------

    protected LinearLayout card(LinearLayout parent) {
        LinearLayout c = Ui.vbox(this);
        c.setBackground(Ui.card(this));
        int p = Ui.dp(this, 16);
        c.setPadding(p, p, p, p);
        parent.addView(c, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 12));
        return c;
    }

    protected LinearLayout card() { return card(col); }

    protected TextView heading(LinearLayout c, String s) {
        TextView t = Ui.bold(this, s, 17, Ui.TEXT);
        c.addView(t);
        return t;
    }

    protected TextView note(LinearLayout c, String s) {
        TextView t = Ui.text(this, s, 13, Ui.MUTED);
        t.setLineSpacing(0, 1.2f);
        t.setPadding(0, Ui.dp(this, 6), 0, 0);
        c.addView(t);
        return t;
    }

    protected void section(String s) {
        TextView t = Ui.bold(this, s.toUpperCase(Locale.ROOT), 12, Ui.MUTED);
        t.setLetterSpacing(0.06f);
        col.addView(t, Ui.margins(Ui.lp(-1, -2), this, 6, 8, 0, 8));
    }

    protected TextView button(LinearLayout c, String label, boolean primary, View.OnClickListener l) {
        TextView b = Ui.button(this, label, primary, l);
        c.addView(b, Ui.margins(Ui.lp(-2, -2), this, 0, 12, 0, 0));
        return b;
    }

    protected LinearLayout buttons(LinearLayout c) {
        LinearLayout row = Ui.hbox(this);
        c.addView(row, Ui.margins(Ui.lp(-1, -2), this, 0, 12, 0, 0));
        return row;
    }

    protected TextView inRow(LinearLayout row, String label, boolean primary, View.OnClickListener l) {
        TextView b = Ui.button(this, label, primary, l);
        row.addView(b, Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        return b;
    }

    protected Switch toggle(boolean on, android.widget.CompoundButton.OnCheckedChangeListener l) {
        Switch sw = new Switch(this);
        sw.setChecked(on);
        sw.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        sw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Ui.DOWN, Ui.dark ? 0xFF33405C : 0xFFCBD5E1}));
        sw.setOnCheckedChangeListener(l);
        return sw;
    }

    protected CheckBox check(boolean on) {
        CheckBox cb = new CheckBox(this);
        cb.setChecked(on);
        cb.setButtonTintList(ColorStateList.valueOf(Ui.DOWN));
        return cb;
    }

    /** A list row: icon (or letter), two lines of text, and a value on the right. */
    protected LinearLayout row(Drawable icon, String main, String sub, String right, String rightSub, int rightSubColor) {
        LinearLayout row = Ui.hbox(this);
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9));
        Ui.clickable(row, Ui.CARD, 12);
        if (icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(icon);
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
        n.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        mid.addView(n);
        if (sub != null && !sub.isEmpty()) {
            TextView s = Ui.text(this, sub, 12, Ui.MUTED);
            s.setPadding(0, Ui.dp(this, 4), 0, 0);
            s.setMaxLines(2);
            s.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(s);
        }
        row.addView(mid, Ui.lp(0, -2, 1));
        if (right != null || rightSub != null) {
            LinearLayout r = Ui.vbox(this);
            r.setGravity(Gravity.END);
            if (right != null) r.addView(Ui.bold(this, right, 14, Ui.TEXT));
            if (rightSub != null) {
                TextView rs = Ui.bold(this, rightSub, 11, rightSubColor);
                rs.setPadding(0, Ui.dp(this, 4), 0, 0);
                r.addView(rs);
            }
            row.addView(r);
        }
        return row;
    }

    /** A card telling the user how to get Shizuku going, with one button for the next step. */
    protected void shizukuCard(String why) {
        if (Sh.ready()) return;
        LinearLayout c = card();
        c.setBackground(Ui.round(this, Ui.dark ? 0xFF1A2440 : 0xFFEAF1FE, 18));
        heading(c, "Unlock with Shizuku");
        note(c, why + "\n\n" + Sh.status(this));
        LinearLayout r = buttons(c);
        inRow(r, Sh.nextLabel(this), true, v -> Sh.nextStep(this));
        inRow(r, "How to set up", false, v -> ShizukuGuide.show(this));
    }

    protected void toast(String s) { Ui.toast(this, s); }

    protected TextView loading(LinearLayout c, String s) {
        TextView t = Ui.text(this, s, 14, Ui.MUTED);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), 0, Ui.dp(this, 8));
        c.addView(t);
        return t;
    }

    protected Context app() { return getApplicationContext(); }
}
