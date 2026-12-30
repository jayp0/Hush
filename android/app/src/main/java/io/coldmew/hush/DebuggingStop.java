package io.coldmew.hush;

import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import java.util.UUID;
import java.util.function.Consumer;

// A request belongs to one stop. An old notification cannot change debugging after Hush restarts.
final class DebuggingStop {
    static final String ACTION_DISABLE = "io.coldmew.hush.DISABLE_DEBUGGING";
    static final String ACTION_KEEP = "io.coldmew.hush.KEEP_DEBUGGING";
    private static final int NOTIFICATION = 5;
    private static String checking;
    private static volatile String changing;

    private DebuggingStop() {}

    static void stop(Context context, Consumer<String> prompt) {
        Context c = context.getApplicationContext();
        Prefs p = new Prefs(c);
        if (!p.enabled()) return;
        Hush.setEnabled(c, false);
        if (!p.askToTurnOffDebugging()) return;
        String request = UUID.randomUUID().toString();
        checking = request;
        HelperControl.checkDebugging(c, on -> {
            if (!request.equals(checking) || p.enabled() || !p.askToTurnOffDebugging()) return;
            checking = null;
            if (!on) return;
            p.debuggingStopRequest(request);
            prompt.accept(request);
        });
    }

    static void stopInBackground(Context c) {
        stop(c, request -> {
            if (canNotify(c)) notifyChoice(c, request);
        });
    }

    static AlertDialog confirmation(Context c, String request, Consumer<Boolean> finished) {
        return new AlertDialog.Builder(c)
                .setTitle(R.string.debug_stop_title)
                .setMessage(R.string.debug_stop_question)
                .setNegativeButton(R.string.debug_stop_keep, (d, w) -> answer(c, request, false, finished))
                .setPositiveButton(R.string.debug_stop_disable, (d, w) -> answer(c, request, true, finished))
                .setOnCancelListener(d -> answer(c, request, false, finished))
                .create();
    }

    private static void notifyChoice(Context c, String request) {
        PendingIntent keep = action(c, ACTION_KEEP, request);
        Notification.Action.Builder disable = new Notification.Action.Builder(null,
                c.getString(R.string.debug_stop_disable), action(c, ACTION_DISABLE, request));
        if (Build.VERSION.SDK_INT >= 31) disable.setAuthenticationRequired(true);
        manager(c).notify(NOTIFICATION, notification(c)
                .setContentTitle(c.getString(R.string.debug_stop_title))
                .setContentText(c.getString(R.string.debug_stop_question))
                .setDeleteIntent(keep)
                .addAction(disable.build())
                .addAction(new Notification.Action.Builder(null,
                        c.getString(R.string.debug_stop_keep), keep).build())
                .build());
    }

    static boolean canNotify(Context c) {
        NotificationManager nm = manager(c);
        NotificationChannel channel = nm.getNotificationChannel(Hush.CH_STATUS);
        return nm.areNotificationsEnabled() && channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void cancel(Context c) {
        checking = null;
        changing = null;
        new Prefs(c).debuggingStopRequest(null);
        manager(c).cancel(NOTIFICATION);
    }

    static boolean current(Context c, String request) {
        Prefs p = new Prefs(c);
        return request != null && !p.enabled() && p.askToTurnOffDebugging() && request.equals(p.debuggingStopRequest());
    }

    // A null result means the request was dismissed or became stale.
    static void answer(Context context, String request, boolean disable, Consumer<Boolean> finished) {
        Context c = context.getApplicationContext();
        if (!current(c, request)) { finished.accept(null); return; }
        cancel(c);
        if (!disable) { finished.accept(null); return; }
        changing = request;
        Hush.afterStopAudio(c, () -> HelperControl.disableDebugging(c,
                () -> request.equals(changing) && !new Prefs(c).enabled(), result -> {
            if (!request.equals(changing) || new Prefs(c).enabled()) {
                finished.accept(null);
                return;
            }
            changing = null;
            finished.accept(result);
        }));
    }

    static void notifyResult(Context c, boolean disabled) {
        Notification.Builder notice = notification(c).setAutoCancel(true);
        if (disabled) notice.setContentTitle(c.getString(R.string.debug_stop_disabled));
        else {
            Intent settings = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            notice.setContentTitle(c.getString(R.string.debug_stop_manual_title))
                    .setContentText(c.getString(R.string.debug_stop_manual))
                    .setContentIntent(PendingIntent.getActivity(c, NOTIFICATION, settings, PendingIntent.FLAG_IMMUTABLE));
        }
        manager(c).notify(NOTIFICATION, notice.build());
    }

    private static Notification.Builder notification(Context c) {
        return new Notification.Builder(c, Hush.CH_STATUS)
                .setSmallIcon(R.drawable.ic_stat_hush)
                .setColor(c.getColor(R.color.accent))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setShowWhen(false);
    }

    private static NotificationManager manager(Context c) {
        return c.getSystemService(NotificationManager.class);
    }

    private static PendingIntent action(Context c, String action, String request) {
        Intent i = new Intent(c, Hush.Receiver.class).setAction(action)
                .setData(Uri.fromParts("hush-debugging", request, null));
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE);
    }
}
