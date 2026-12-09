package com.rideez.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Ongoing status notification with a Start/Stop action, plus a heads-up when a ride is taken. */
public final class Notifier {
    private static final String CH_STATUS = "status";
    private static final String CH_RIDES = "ride_alerts";
    private static final int ID_STATUS = 1;
    private static final int ID_RIDE = 2;
    public static final String ACTION_TOGGLE = "com.rideez.app.TOGGLE";
    public static final String ACTION_SPLIT = "com.rideez.app.SPLIT";

    private Notifier() {}

    private static NotificationManager nm(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private static void channels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager m = nm(c);
        NotificationChannel s = new NotificationChannel(CH_STATUS, "Watcher status", NotificationManager.IMPORTANCE_LOW);
        s.setShowBadge(false);
        m.createNotificationChannel(s);
        if (m.getNotificationChannel("rides") != null) m.deleteNotificationChannel("rides"); // v2.0 channel
        NotificationChannel r = new NotificationChannel(CH_RIDES, "Ride alerts", NotificationManager.IMPORTANCE_HIGH);
        r.setDescription("Beeps and shows the ride when Ride Ez opens one or sends an offer");
        r.setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION),
                new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        r.enableVibration(true);
        r.setVibrationPattern(new long[]{0, 180, 90, 180});
        r.enableLights(true);
        r.setLightColor(Ui.LANE);
        m.createNotificationChannel(r);
    }

    private static Notification.Builder builder(Context c, String ch) {
        return Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, ch) : new Notification.Builder(c);
    }

    private static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    public static void status(Context c, boolean serviceOn) {
        try {
            if (!serviceOn) { nm(c).cancel(ID_STATUS); return; }
            channels(c);
            boolean on = Prefs.enabled(c);
            boolean visible = RideWatcherService.inDriveVisible();
            String areas = android.text.TextUtils.join(", ", Prefs.keywordsDisplay(c));
            Intent sp = new Intent(c, ToggleReceiver.class).setAction(ACTION_SPLIT);
            PendingIntent split = PendingIntent.getBroadcast(c, 2, sp, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            String text = !on ? "Tap Start to watch InDrive"
                    : !visible ? "InDrive isn't on screen, so it can't be read. Tap Split screen to use another app alongside it."
                    : RideWatcherService.inDriveSplit() ? "Watching InDrive in split screen. Use the other half freely."
                    : "Keep InDrive open on the request list, or use split screen";
            Intent t = new Intent(c, ToggleReceiver.class).setAction(ACTION_TOGGLE);
            PendingIntent toggle = PendingIntent.getBroadcast(c, 1, t, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = builder(c, CH_STATUS)
                    .setSmallIcon(R.drawable.ic_tile)
                    .setContentTitle(!on ? "Ride Ez is paused" : visible ? "Watching for " + areas : "Waiting: InDrive not on screen")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setColor(Ui.SIGN)
                    .setContentIntent(openApp(c))
                    .addAction(new Notification.Action.Builder(null, on ? "Stop" : "Start", toggle).build())
                    .addAction(new Notification.Action.Builder(null, "Split screen", split).build())
                    .build();
            nm(c).notify(ID_STATUS, n);
        } catch (Exception ignored) {
            // Notifications denied: the app still works.
        }
    }

    /** True when a ride notification can actually make a sound (else the service beeps itself). */
    public static boolean canAlert(Context c) {
        try {
            NotificationManager m = nm(c);
            if (!m.areNotificationsEnabled()) return false;
            if (Build.VERSION.SDK_INT >= 26) {
                channels(c);
                NotificationChannel ch = m.getNotificationChannel(CH_RIDES);
                return ch != null && ch.getImportance() >= NotificationManager.IMPORTANCE_DEFAULT;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static final int STAGE_OPENED = 0, STAGE_SENT = 1, STAGE_NO_ACCEPT = 2, STAGE_MATCH_ONLY = 3;

    /**
     * Heads-up ride notification with sound. Same id for one ride, so "opened" becomes
     * "offer sent" in place (and beeps again).
     */
    public static void ride(Context c, int stage, RideWatcherService.MatchInfo m, boolean autoAccept) {
        try {
            channels(c);
            String fare = m.fare >= 0 ? "PKR " + m.fare : "fare not shown";
            String title;
            String next;
            switch (stage) {
                case STAGE_SENT:
                    title = "Offer sent: " + m.area + " · " + fare;
                    next = "Accept was pressed. Waiting for the passenger in InDrive.";
                    break;
                case STAGE_NO_ACCEPT:
                    title = "Opened, but no Accept button: " + m.area;
                    next = "The ride may be gone. Check InDrive.";
                    break;
                case STAGE_MATCH_ONLY:
                    title = "Ride to " + m.area + " · " + fare;
                    next = "Opening rides is off. Tap it yourself in InDrive.";
                    break;
                default:
                    title = "Opened ride to " + m.area + " · " + fare;
                    next = autoAccept ? "Pressing Accept…" : "Accept it yourself in InDrive.";
            }
            StringBuilder big = new StringBuilder();
            if (m.pickup != null) big.append("From: ").append(m.pickup).append('\n');
            if (m.destination != null) big.append("To: ").append(m.destination).append('\n');
            if (m.meta != null) big.append(m.meta).append('\n');
            big.append("Matched “").append(m.area).append("”\n");
            big.append(next);
            String line = m.pickup != null && m.destination != null
                    ? m.pickup + " → " + m.destination
                    : (m.destination != null ? m.destination : next);

            Notification.Builder b = builder(c, CH_RIDES)
                    .setSmallIcon(R.drawable.ic_tile)
                    .setContentTitle(title)
                    .setContentText(line)
                    .setStyle(new Notification.BigTextStyle().bigText(big.toString()))
                    .setAutoCancel(true)
                    .setColor(Ui.LANE)
                    .setCategory(Notification.CATEGORY_EVENT)
                    .setShowWhen(true)
                    .setContentIntent(openApp(c));
            if (Build.VERSION.SDK_INT < 26) {
                b.setPriority(Notification.PRIORITY_HIGH)
                        .setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE);
            }
            nm(c).notify(ID_RIDE, b.build());
        } catch (Exception ignored) {}
    }

    /** Receives the notification's Start/Stop action. */
    public static class ToggleReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            if (ACTION_SPLIT.equals(i.getAction())) {
                if (!RideWatcherService.splitWithInDrive(c)) Store.log("InDrive not found for split screen.");
                return;
            }
            if (!ACTION_TOGGLE.equals(i.getAction())) return;
            boolean on = !Prefs.enabled(c);
            Prefs.setEnabled(c, on);
            Store.log("Watching " + (on ? "ON" : "OFF") + " (notification)");
            Store.emit(Store.EV_STATE, null);
            ToggleTileService.refresh(c);
            status(c, RideWatcherService.isRunning());
        }
    }
}
