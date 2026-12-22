package com.markoutte.textviewer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.io.File;

/** Handles reminder alarm delivery and the notification "Complete" action. */
public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        String path = intent.getStringExtra(ReminderScheduler.EXTRA_PATH);
        if (path == null) return;
        File file = new File(path);
        if (ReminderScheduler.ACTION_COMPLETE.equals(action)) {
            ReminderScheduler.cancel(context, file);
            if (file.isFile()) NoteStore.moveToTrash(context, file);
            return;
        }
        if (ReminderScheduler.ACTION_SNOOZE.equals(action)) {
            AppLog.log("NOTES", "reminder snooze action path=" + path
                    + " at=" + System.currentTimeMillis());
            ReminderScheduler.snooze(context, file);
            return;
        }
        if (ReminderScheduler.ACTION_REMIND.equals(action)) {
            AppLog.log("NOTES", "reminder fire path=" + path + " action=" + action
                    + " at=" + System.currentTimeMillis());
            ReminderScheduler.showNotification(context, file);
        }
    }
}
