package com.edward.bytewatch;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Saves every notification so you can read it later, even if it was swiped away or the message was deleted. */
public class NotifListener extends NotificationListenerService {
    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (sbn.getPackageName().equals(getPackageName())) return;
            Notification n = sbn.getNotification();
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) return; // music players, downloads, calls in progress
            Bundle e = n.extras;
            String title = str(e.getCharSequence(Notification.EXTRA_TITLE));
            String text = str(e.getCharSequence(Notification.EXTRA_BIG_TEXT));
            if (text.isEmpty()) text = str(e.getCharSequence(Notification.EXTRA_TEXT));
            // chat apps: take the newest message
            Parcelable[] msgs = e.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (msgs != null && msgs.length > 0 && msgs[msgs.length - 1] instanceof Bundle) {
                Bundle m = (Bundle) msgs[msgs.length - 1];
                String t = str(m.getCharSequence("text"));
                String who = str(m.getCharSequence("sender"));
                if (!t.isEmpty()) {
                    text = t;
                    if (!who.isEmpty() && !title.contains(who)) title = title.isEmpty() ? who : title + " · " + who;
                }
            }
            if (title.isEmpty() && text.isEmpty()) return;
            NotifStore.get(this).add(sbn.getPackageName(), title, text, sbn.getPostTime(), sbn.getKey());
        } catch (Exception ignored) {}
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        try { NotifStore.get(this).removed(sbn.getKey()); } catch (Exception ignored) {}
    }

    private static String str(CharSequence c) { return c == null ? "" : c.toString().trim(); }
}
