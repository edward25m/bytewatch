package com.edward.bytewatch;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Every few hours: copies finished days from Android's counters into ByteWatch's own history. */
public class SaveJob extends JobService {
    private static final int ID = 4201;

    public static void schedule(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js.getPendingJob(ID) != null) return;
            js.schedule(new JobInfo.Builder(ID, new ComponentName(c, SaveJob.class))
                    .setPeriodic(6 * 3600_000L)
                    .setPersisted(true)
                    .build());
        } catch (Exception ignored) {}
    }

    @Override public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            try { Usage.catchUp(getApplicationContext()); } catch (Exception ignored) {}
            jobFinished(p, false);
        }, "save-days").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return true; }
}
