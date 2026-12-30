package com.markoutte.textviewer;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.io.File;

/** Schedules reminder alarms and builds reminder notifications. */
final class ReminderScheduler {
    static final String CHANNEL_ID = "reminders";
    static final String ACTION_REMIND =
            "com.markoutte.textviewer.action.REMINDER_REMIND";
    static final String ACTION_COMPLETE =
            "com.markoutte.textviewer.action.REMINDER_COMPLETE";
    static final String ACTION_SNOOZE =
            "com.markoutte.textviewer.action.REMINDER_SNOOZE";
    static final String EXTRA_PATH = "reminder_path";
    private static final long SNOOZE_DELAY_MS = 20L * 60L * 1000L;

    private ReminderScheduler() {
    }

    static void rescheduleAll(Context context) {
        if (context == null) return;
        File root = NoteStore.root(context);
        rescheduleDirectory(context, root);
    }

    private static void rescheduleDirectory(Context context, File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file == null || file.getName().startsWith(".")) continue;
            if (file.isDirectory()) {
                rescheduleDirectory(context, file);
            } else if (Reminder.isReminderFile(file)) {
                schedule(context, file);
            }
        }
    }

    static void schedule(Context context, File file) {
        if (context == null || file == null) return;
        Reminder reminder = Reminder.parse(file);
        if (reminder == null) return;
        long triggerAt = Reminder.alarmMillis(reminder);
        if (triggerAt > 0L) cancelAlarm(context, file);
        long now = System.currentTimeMillis();
        if (triggerAt <= now) {
            cancelNotification(context, file);
            return;
        }
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        PendingIntent pending = alarmPendingIntent(context, file, file.getAbsolutePath());
        boolean scheduled = false;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && !manager.canScheduleExactAlarms()) {
                try {
                    PendingIntent showPending = alarmShowPendingIntent(context, file);
                    manager.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerAt, showPending),
                            pending);
                    scheduled = true;
                } catch (SecurityException ignoredExact) {
                    // Fall back to an inexact idle-safe alarm below.
                }
            }
            if (!scheduled) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending);
                } else {
                    manager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pending);
                }
                scheduled = true;
            }
        } catch (SecurityException ignored) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending);
                } else {
                    manager.set(AlarmManager.RTC_WAKEUP, triggerAt, pending);
                }
                scheduled = true;
            } catch (Throwable ignoredToo) {
                // Reminder scheduling is best effort.
            }
        } catch (Throwable ignored) {
            // Reminder scheduling is best effort.
        }
        AppLog.log("NOTES", "reminder scheduled=" + scheduled + " path="
                + file.getAbsolutePath() + " at=" + triggerAt
                + " exact=" + (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || manager.canScheduleExactAlarms()));
    }

    static void snooze(Context context, File file) {
        if (context == null || file == null) return;
        Reminder reminder = Reminder.parse(file);
        if (reminder == null || !file.isFile() || NoteStore.isInTrash(context, file)) return;
        cancel(context, file);
        java.util.Calendar target = java.util.Calendar.getInstance();
        target.setTimeInMillis(System.currentTimeMillis() + SNOOZE_DELAY_MS);
        if (target.get(java.util.Calendar.SECOND) > 0
                || target.get(java.util.Calendar.MILLISECOND) > 0) {
            target.add(java.util.Calendar.MINUTE, 1);
        }
        String date = new java.text.SimpleDateFormat("yyyy-MM-dd",
                java.util.Locale.US).format(target.getTime());
        String time = new java.text.SimpleDateFormat("HH:mm",
                java.util.Locale.US).format(target.getTime());
        if (!NoteStore.write(file, Reminder.content(reminder.text, date, time))) {
            AppLog.log("NOTES", "reminder snooze save failed path="
                    + file.getAbsolutePath());
            return;
        }
        File scheduledFile = NoteStore.renameTo(file, reminder.text);
        if (scheduledFile == null || !scheduledFile.isFile()) scheduledFile = file;
        schedule(context, scheduledFile);
        Reminder updated = Reminder.parse(scheduledFile);
        AppLog.log("NOTES", "reminder snoozed path=" + scheduledFile.getAbsolutePath()
                + " until=" + date + " " + time
                + " at=" + (updated == null ? 0L : Reminder.alarmMillis(updated)));
    }

    static void cancel(Context context, File file) {
        if (context == null || file == null) return;
        cancelAlarm(context, file);
        cancelNotification(context, file);
    }

    static void cancelAlarm(Context context, File file) {
        if (context == null || file == null) return;
        try {
            AlarmManager manager = (AlarmManager) context.getSystemService(
                    Context.ALARM_SERVICE);
            if (manager == null) return;
            Intent cancelIntent = new Intent(context, ReminderReceiver.class);
            cancelIntent.setAction(ACTION_REMIND);
            PendingIntent pending = PendingIntent.getBroadcast(context,
                    requestCode(file), cancelIntent,
                    flags(PendingIntent.FLAG_NO_CREATE));
            if (pending != null) {
                manager.cancel(pending);
                pending.cancel();
            }
        } catch (Throwable ignored) {
            // Best effort cleanup.
        }
    }

    static void cancelNotification(Context context, File file) {
        if (context == null || file == null) return;
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(notificationId(file));
        } catch (Throwable ignored) {
            // Best effort cleanup.
        }
    }

    static void showNotification(Context context, File file) {
        Reminder reminder = Reminder.parse(file);
        if (context == null || reminder == null || file == null) return;
        if (!file.isFile() || NoteStore.isInTrash(context, file)) return;
        ensureChannel(context);
        NotificationManager manager = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        int notificationId = notificationId(file);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                for (android.service.notification.StatusBarNotification active
                        : manager.getActiveNotifications()) {
                    if (active != null && active.getId() == notificationId) {
                        AppLog.log("NOTES", "reminder notification duplicate skipped path="
                                + file.getAbsolutePath() + " id=" + notificationId);
                        return;
                    }
                }
            } catch (Throwable ignored) {
                // Best effort duplicate check.
            }
        }

        Intent openIntent = new Intent(context, AppEntry.mainActivity());
        openIntent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPending = PendingIntent.getActivity(context,
                requestCode(file), openIntent,
                flags(PendingIntent.FLAG_UPDATE_CURRENT));

        Intent completeIntent = new Intent(context, ReminderReceiver.class);
        completeIntent.setAction(ACTION_COMPLETE);
        completeIntent.putExtra(EXTRA_PATH, file.getAbsolutePath());
        PendingIntent completePending = PendingIntent.getBroadcast(context,
                requestCode(file) + 1, completeIntent,
                flags(PendingIntent.FLAG_UPDATE_CURRENT));

        Intent snoozeIntent = new Intent(context, ReminderReceiver.class);
        snoozeIntent.setAction(ACTION_SNOOZE);
        snoozeIntent.putExtra(EXTRA_PATH, file.getAbsolutePath());
        PendingIntent snoozePending = PendingIntent.getBroadcast(context,
                requestCode(file) + 2, snoozeIntent,
                flags(PendingIntent.FLAG_UPDATE_CURRENT));

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        builder.setSmallIcon(R.drawable.ic_reminder)
                .setPriority(Notification.PRIORITY_HIGH)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentTitle(context.getString(R.string.reminder_notification_title))
                .setContentText(reminder.text)
                .setStyle(new Notification.BigTextStyle().bigText(
                        reminder.text + "\n" + Reminder.formatDue(reminder)))
                .setContentIntent(openPending)
                .setAutoCancel(true)
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_canvas_done,
                        context.getString(R.string.reminder_complete),
                        completePending).build())
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_reminder,
                        context.getString(R.string.reminder_snooze_20),
                        snoozePending).build());
        manager.notify(notificationId, builder.build());
        AppLog.log("NOTES", "reminder notification shown path=" + file.getAbsolutePath()
                + " id=" + notificationId);
    }

    static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.reminder_notification_channel),
                NotificationManager.IMPORTANCE_HIGH);
        manager.createNotificationChannel(channel);
    }

    private static PendingIntent alarmPendingIntent(Context context, File file, String path) {
        Intent intent = new Intent(context, ReminderReceiver.class);
        intent.setAction(ACTION_REMIND);
        intent.putExtra(EXTRA_PATH, path);
        return PendingIntent.getBroadcast(context, requestCode(file), intent,
                flags(PendingIntent.FLAG_UPDATE_CURRENT));
    }

    private static PendingIntent alarmShowPendingIntent(Context context, File file) {
        Intent intent = new Intent(context, AppEntry.mainActivity());
        intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, requestCode(file), intent,
                flags(PendingIntent.FLAG_UPDATE_CURRENT));
    }

    private static int flags(int base) {
        int result = base;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            result |= PendingIntent.FLAG_IMMUTABLE;
        }
        return result;
    }

    private static int requestCode(File file) {
        return (file.getAbsolutePath() + "#reminder").hashCode();
    }

    private static int notificationId(File file) {
        return requestCode(file);
    }
}
