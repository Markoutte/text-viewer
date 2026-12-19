package com.markoutte.textviewer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restores reminder alarms after the device restarts. */
public class ReminderBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            ReminderScheduler.rescheduleAll(context);
        }
    }
}
