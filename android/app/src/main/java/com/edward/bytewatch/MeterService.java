package com.edward.bytewatch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.time.LocalDate;
import java.util.Locale;

/** The live speed in the status bar (like Xiaomi/Redmi phones). Runs only while the user has it switched on. */
public class MeterService extends Service {
    private static final int ID = 7;
    private static final String CHANNEL = "meter";
    private final Handler h = new Handler(Looper.getMainLooper());
    private long lastRx = -1, lastTx = -1;
    private String lastShown = "";
    private volatile String todayLine = "Today: counting…";
    private long lastTotals;
    private boolean screenOn = true;

    public static boolean isOn(Context c) { return Prefs.sp(c).getBoolean("meter", false); }

    public static void setOn(Context c, boolean on) {
        Prefs.sp(c).edit().putBoolean("meter", on).apply();
        Intent i = new Intent(c, MeterService.class);
        if (on) c.startForegroundService(i); else c.stopService(i);
    }

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            screenOn = Intent.ACTION_SCREEN_ON.equals(i.getAction());
            h.removeCallbacks(tick);
            if (screenOn) { lastRx = -1; h.post(tick); } // asleep: no updates, no battery used
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update();
            if (screenOn) h.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Speed meter", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("The live internet speed in the status bar");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screen, f);
        PowerManager pm = getSystemService(PowerManager.class);
        screenOn = pm == null || pm.isInteractive();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isOn(this)) { stopSelf(); return START_NOT_STICKY; }
        Notification n = build("0", "KB/s", "↓ 0 KB/s   ↑ 0 KB/s");
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(ID, n);
        h.removeCallbacks(tick);
        lastRx = -1;
        h.post(tick);
        return START_STICKY;
    }

    @Override public void onDestroy() {
        h.removeCallbacks(tick);
        try { unregisterReceiver(screen); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private void update() {
        long rx = TrafficStats.getTotalRxBytes(), tx = TrafficStats.getTotalTxBytes();
        if (lastRx >= 0 && rx >= lastRx && tx >= lastTx) {
            long d = rx - lastRx, u = tx - lastTx;
            String[] big = compact(d + u);
            String title = "↓ " + Ui.speed(d) + "   ↑ " + Ui.speed(u);
            String key = big[0] + big[1] + title + todayLine;
            if (!key.equals(lastShown)) {
                lastShown = key;
                getSystemService(NotificationManager.class).notify(ID, build(big[0], big[1], title));
            }
        }
        lastRx = rx;
        lastTx = tx;
        long now = System.currentTimeMillis();
        if (now - lastTotals > 60_000 && Usage.hasAccess(this)) {
            lastTotals = now;
            Context app = getApplicationContext();
            new Thread(() -> {
                long[] t = Usage.device(app, Usage.startOf(LocalDate.now()), System.currentTimeMillis());
                todayLine = "Today: Mobile " + Ui.bytes(t[0] + t[1]) + "  ·  Wi-Fi " + Ui.bytes(t[2] + t[3]);
            }, "meter-totals").start();
        }
    }

    /** "1.2" + "MB/s": short enough to read in the status bar. */
    static String[] compact(long bps) {
        double kb = bps / 1024.0;
        if (kb < 1000) return new String[]{kb < 10 && kb > 0 ? String.format(Locale.US, "%.1f", kb) : String.valueOf(Math.round(kb)), "KB/s"};
        double mb = kb / 1024.0;
        return new String[]{mb < 100 ? String.format(Locale.US, "%.1f", mb) : String.valueOf(Math.round(mb)), "MB/s"};
    }

    private Notification build(String num, String unit, String title) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(Icon.createWithBitmap(textIcon(num, unit)))
                .setContentTitle(title)
                .setContentText(todayLine)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(open)
                .build();
    }

    private final Paint numPaint = new Paint(Paint.ANTI_ALIAS_FLAG), unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Draws the number over the unit, white on transparent (Android tints it to match the status bar). */
    private Bitmap textIcon(String num, String unit) {
        int s = 96;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        numPaint.setColor(0xFFFFFFFF);
        numPaint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        numPaint.setTextAlign(Paint.Align.CENTER);
        float size = 58;
        numPaint.setTextSize(size);
        while (numPaint.measureText(num) > s - 2 && size > 20) numPaint.setTextSize(size -= 2);
        unitPaint.setColor(0xFFFFFFFF);
        unitPaint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        unitPaint.setTextAlign(Paint.Align.CENTER);
        unitPaint.setTextSize(38);
        c.drawText(num, s / 2f, 52, numPaint);
        c.drawText(unit, s / 2f, 92, unitPaint);
        return b;
    }
}
