package com.markoutte.textviewer;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

/** Installs app-wide UI helpers such as description hints for buttons. */
public class EspApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.init(this);
        installCrashHandler();
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                ButtonHints.install(activity);
            }

            @Override
            public void onActivityStarted(Activity activity) {
                ButtonHints.install(activity);
            }

            @Override
            public void onActivityResumed(Activity activity) {
                ButtonHints.install(activity);
                PillNotifications.onActivityResumed(activity);
            }

            @Override
            public void onActivityPaused(Activity activity) {
                ButtonHints.dismissHint();
                PillNotifications.onActivityPaused(activity);
            }

            @Override
            public void onActivityStopped(Activity activity) {
                ButtonHints.dismissHint();
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                ButtonHints.dismissHint();
                PillNotifications.onActivityDestroyed(activity);
            }
        });
    }

    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                AppLog.logCrash(error);
            } catch (Throwable ignored) {
                // Crash reporting must never mask the original failure.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }
}
