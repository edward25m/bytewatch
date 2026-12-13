package com.edward.bytewatch;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

import rikka.shizuku.Shizuku;

/**
 * Shizuku: a free helper app that lets ByteWatch run commands with the same powers as a computer cable (ADB),
 * without root. Used for clearing every app's cache, removing bloatware, data saver and Private DNS.
 */
public final class Sh {
    public static final String PKG = "moe.shizuku.privileged.api";
    private Sh() {}

    public static final class Result {
        public int code = -1;
        public String out = "", err = "";
        public boolean ok() { return code == 0; }
    }

    public static boolean installed(android.content.Context c) {
        try { c.getPackageManager().getPackageInfo(PKG, 0); return true; } catch (Exception e) { return false; }
    }

    public static boolean running() {
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }

    public static boolean ready() {
        try { return running() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (Throwable t) { return false; }
    }

    public static void ask(int code) {
        try { Shizuku.requestPermission(code); } catch (Throwable ignored) {}
    }

    /** Runs a shell command through Shizuku. Call from a background thread. */
    public static Result run(String cmd) {
        Result r = new Result();
        try {
            Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            Process p = (Process) m.invoke(null, new String[]{"sh", "-c", cmd}, null, null);
            r.out = read(p.getInputStream());
            r.err = read(p.getErrorStream());
            r.code = p.waitFor();
        } catch (Throwable t) {
            r.err = t.getMessage() == null ? t.toString() : t.getMessage();
        }
        return r;
    }

    private static String read(java.io.InputStream in) throws java.io.IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString().trim();
    }

    /** Short status line for the screens that use Shizuku. */
    public static String status(android.content.Context c) {
        if (ready()) return "Shizuku is connected.";
        if (running()) return "Shizuku is running. Tap Connect and allow ByteWatch.";
        if (installed(c)) return "Shizuku is installed but not started. Open it and tap Start (via Wireless debugging).";
        return "Install Shizuku (free) to unlock this. It's set up once and restarted after each phone reboot.";
    }

    /** One button that does the next step: install, open, or connect. */
    public static void nextStep(Activity a) {
        if (ready()) return;
        if (running()) { ask(42); return; }
        if (installed(a)) {
            Intent i = a.getPackageManager().getLaunchIntentForPackage(PKG);
            if (i != null) a.startActivity(i);
            return;
        }
        try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + PKG))); }
        catch (Exception e) {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))); } catch (Exception ignored) {}
        }
    }

    public static String nextLabel(android.content.Context c) {
        if (ready()) return "Connected";
        if (running()) return "Connect";
        if (installed(c)) return "Open Shizuku";
        return "Get Shizuku";
    }

    /** Safe single-quoting for shell commands. */
    public static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }
}
