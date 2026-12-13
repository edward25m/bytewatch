package com.edward.bytewatch;

import android.app.Activity;
import android.app.AlertDialog;

/** Step-by-step setup for Shizuku on a Samsung phone. */
final class ShizukuGuide {
    private ShizukuGuide() {}

    static void show(Activity a) {
        String steps =
                "Once (about 3 minutes):\n\n" +
                "1. Install Shizuku from the Play Store (tap \"Get Shizuku\").\n\n" +
                "2. Connect to any Wi-Fi (your home Wi-Fi is fine). This works without internet.\n\n" +
                "3. Turn on Developer options: Settings › About phone › Software information › tap \"Build number\" 7 times.\n\n" +
                "4. Open Shizuku › \"Start via Wireless debugging\" › Pairing. Follow its steps: in Developer options turn on " +
                "Wireless debugging, tap \"Pair device with pairing code\", then type the code into Shizuku's notification.\n\n" +
                "5. Back in Shizuku, tap Start.\n\n" +
                "6. Come back to ByteWatch, tap Connect and choose Allow.\n\n" +
                "After restarting your phone:\n" +
                "Connect to Wi-Fi, open Shizuku and tap Start. That's all.";
        new AlertDialog.Builder(a).setTitle("Setting up Shizuku").setMessage(steps)
                .setPositiveButton("OK", null)
                .setNeutralButton(Sh.nextLabel(a), (d, w) -> Sh.nextStep(a))
                .show();
    }
}
