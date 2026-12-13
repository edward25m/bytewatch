package com.edward.bytewatch;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private Prefs() {}

    public static SharedPreferences sp(Context c) { return c.getSharedPreferences("bytewatch", Context.MODE_PRIVATE); }

    /** system | light | dark */
    public static String theme(Context c) { return sp(c).getString("theme", "system"); }
    public static void theme(Context c, String v) { sp(c).edit().putString("theme", v).apply(); }

    public static boolean autoUpdate(Context c) { return sp(c).getBoolean("autoUpdate", true); }
    public static void autoUpdate(Context c, boolean v) { sp(c).edit().putBoolean("autoUpdate", v).apply(); }

    public static long lastUpdateCheck(Context c) { return sp(c).getLong("lastUpdateCheck", 0); }
    public static void lastUpdateCheck(Context c, long v) { sp(c).edit().putLong("lastUpdateCheck", v).apply(); }
}
