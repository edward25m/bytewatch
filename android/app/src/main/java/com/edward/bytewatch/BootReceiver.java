package com.edward.bytewatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After a restart (or an update) the speed meter comes back if it was switched on. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        SaveJob.schedule(c);
        if (MeterService.isOn(c)) {
            try { c.startForegroundService(new Intent(c, MeterService.class)); } catch (Exception ignored) {}
        }
    }
}
