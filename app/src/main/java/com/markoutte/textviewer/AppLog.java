package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Asynchronous event log stored inside the app's private files directory. */
final class AppLog {

    private static final long MAX_FILE_BYTES = 512L * 1024L;
    private static final long TRIM_KEEP_BYTES = 256L * 1024L;
    private static final int MAX_QUEUED_LINES = 4000;
    private static final int MAX_DISPLAY_CHARS = 60_000;
    private static final String PREFS_NAME = "app_log";
    private static final String PREF_ENABLED = "enabled";

    private static final ConcurrentLinkedQueue<String> QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicBoolean SCHEDULED = new AtomicBoolean(false);
    private static final Object FILE_LOCK = new Object();
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "app-log");
        thread.setDaemon(true);
        return thread;
    });
    private static final ThreadLocal<SimpleDateFormat> TIME_FORMAT = ThreadLocal.withInitial(
            () -> new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US));
    private static volatile Context appContext;
    private static volatile boolean enabled;
    private static volatile boolean prefsLoaded;

    private AppLog() {
    }

    static synchronized void init(Context context) {
        if (context == null) return;
        appContext = context.getApplicationContext();
        if (!prefsLoaded && appContext != null) {
            enabled = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(PREF_ENABLED, false);
            prefsLoaded = true;
        }
    }

    static synchronized boolean isEnabled(Context context) {
        if (appContext == null || !prefsLoaded) init(context);
        return enabled;
    }

    static synchronized void setEnabled(Context context, boolean value) {
        if (appContext == null || !prefsLoaded) init(context);
        if (appContext == null) return;
        if (context != null) appContext = context.getApplicationContext();
        enabled = value;
        prefsLoaded = true;
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_ENABLED, value).apply();
    }

    static void log(String tag, String message) {
        if (appContext == null || !enabled || message == null) return;
        if (QUEUE.size() >= MAX_QUEUED_LINES) return;
        String timestamp = TIME_FORMAT.get().format(new Date());
        String safeTag = tag == null || tag.isEmpty() ? "APP" : tag;
        String safeMessage = message.replace('\n', ' ').replace('\r', ' ');
        QUEUE.offer(timestamp + " " + safeTag + ": " + safeMessage);
        scheduleDrain();
    }

    static void event(String tag, String message) {
        log(tag, message);
    }

    /** Writes a log line synchronously, so it survives an immediate crash. */
    static void logSync(String tag, String message) {
        if (appContext == null || !enabled || message == null) return;
        log(tag, message);
        drainQueue();
    }

    static void logCrash(Throwable error) {
        if (error == null) return;
        String stack = android.util.Log.getStackTraceString(error);
        if (stack.length() > 16_000) stack = stack.substring(0, 16_000);
        log("CRASH", stack);
        drainQueue();
    }

    private static void scheduleDrain() {
        if (!SCHEDULED.compareAndSet(false, true)) return;
        try {
            EXECUTOR.execute(() -> {
                try {
                    drainQueue();
                } finally {
                    SCHEDULED.set(false);
                    if (!QUEUE.isEmpty()) scheduleDrain();
                }
            });
        } catch (Throwable ignored) {
            SCHEDULED.set(false);
        }
    }

    private static void drainQueue() {
        if (appContext == null) {
            QUEUE.clear();
            return;
        }
        File file = logFile(appContext);
        synchronized (FILE_LOCK) {
            List<String> lines = new ArrayList<>();
            String line;
            while (lines.size() < 500 && (line = QUEUE.poll()) != null) {
                lines.add(line);
            }
            if (lines.isEmpty()) return;
            try {
                trimIfNeeded(file);
                try (FileOutputStream out = new FileOutputStream(file, true)) {
                    StringBuilder builder = new StringBuilder();
                    for (String entry : lines) builder.append(entry).append('\n');
                    out.write(builder.toString().getBytes());
                    out.flush();
                }
            } catch (Throwable ignored) {
                // Logging must never break the app.
            }
        }
    }

    private static File logFile(Context context) {
        File dir = new File(context.getFilesDir(), "logs");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return new File(dir, "events.log");
    }

    private static void trimIfNeeded(File file) throws IOException {
        if (!file.isFile() || file.length() <= MAX_FILE_BYTES) return;
        byte[] bytes = readFileBytes(file);
        if (bytes.length <= TRIM_KEEP_BYTES) return;
        int keep = (int) TRIM_KEEP_BYTES;
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(bytes, bytes.length - keep, keep);
            out.flush();
        }
    }

    private static byte[] readFileBytes(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    static String read(Context context) {
        Context target = context == null ? appContext : context.getApplicationContext();
        if (target == null) return "";
        // Flush pending entries synchronously so the dialog shows the latest events.
        drainQueue();
        File file = logFile(target);
        synchronized (FILE_LOCK) {
            try {
                if (!file.isFile()) return "";
                return new String(readFileBytes(file), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
                return "";
            }
        }
    }

    static void clear(Context context) {
        Context target = context == null ? appContext : context.getApplicationContext();
        if (target == null) return;
        synchronized (FILE_LOCK) {
            QUEUE.clear();
            File file = logFile(target);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static ImageButton createLogActionButton(Activity activity, int iconRes,
                                                     int descriptionRes, int tintColorRes) {
        ImageButton button = new ImageButton(activity);
        int size = dp(activity, 40);
        button.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        button.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        int padding = dp(activity, 9);
        button.setPadding(padding, padding, padding, padding);
        button.setImageResource(iconRes);
        if (tintColorRes != 0) {
            button.setColorFilter(activity.getColor(tintColorRes));
        }
        button.setContentDescription(activity.getString(descriptionRes));
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            button.setBackgroundResource(ripple.resourceId);
        }
        return button;
    }

    static void showDialog(final Activity activity) {
        if (activity == null) return;
        final String fullText = read(activity);
        String displayText = fullText;
        boolean truncated = false;
        if (displayText.length() > MAX_DISPLAY_CHARS) {
            displayText = displayText.substring(displayText.length() - MAX_DISPLAY_CHARS);
            truncated = true;
        }
        if (displayText.isEmpty()) displayText = activity.getString(R.string.event_log_empty);
        if (truncated) {
            displayText = activity.getString(R.string.event_log_truncated) + "\n\n" + displayText;
        }
        final String[] contentForCopy = new String[]{
                fullText.isEmpty() ? activity.getString(R.string.event_log_empty) : fullText
        };

        int padding = dp(activity, 16);

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.VERTICAL);
        int headerHorizontalPadding = dp(activity, 20);
        header.setPadding(headerHorizontalPadding, dp(activity, 6),
                headerHorizontalPadding, dp(activity, 2));
        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView titleView = new TextView(activity);
        titleView.setText(R.string.event_log_title);
        titleView.setTextColor(activity.getColor(R.color.text_primary));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(titleView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        CheckBox enabledCheck = new CheckBox(activity);
        enabledCheck.setContentDescription(activity.getString(R.string.event_log_enabled));
        enabledCheck.setChecked(isEnabled(activity));
        enabledCheck.setPadding(dp(activity, 4), dp(activity, 8),
                dp(activity, 4), dp(activity, 8));
        titleRow.addView(enabledCheck, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 40)));
        ImageButton copyButton = createLogActionButton(activity, R.drawable.ic_copy,
                R.string.event_log_copy, R.color.accent);
        titleRow.addView(copyButton);
        ImageButton shareButton = createLogActionButton(activity, R.drawable.ic_share,
                R.string.event_log_share, R.color.accent);
        titleRow.addView(shareButton);
        ImageButton clearButton = createLogActionButton(activity, R.drawable.ic_delete,
                R.string.event_log_clear, R.color.danger);
        titleRow.addView(clearButton);
        ImageButton closeButton = createLogActionButton(activity, R.drawable.ic_close,
                R.string.event_log_close, R.color.text_secondary);
        titleRow.addView(closeButton);
        header.addView(titleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView textView = new TextView(activity);
        textView.setText(displayText);
        textView.setTextIsSelectable(true);
        textView.setTypeface(Typeface.MONOSPACE);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        textView.setTextColor(activity.getColor(R.color.text_primary));
        textView.setPadding(padding, padding, padding, padding);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(textView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setCustomTitle(header)
                .setView(scroll)
                .create();

        copyButton.setOnClickListener(v -> {
            try {
                ClipboardManager clipboard = (ClipboardManager)
                        activity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText(
                            activity.getString(R.string.event_log_title),
                            contentForCopy[0]));
                    PillNotifications.makeText(activity, R.string.event_log_copied,
                            PillNotifications.LENGTH_SHORT).show();
                }
            } catch (Throwable ignored) {
                // Clipboard may be unavailable.
            }
        });
        shareButton.setOnClickListener(v -> {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, contentForCopy[0]);
            try {
                activity.startActivity(Intent.createChooser(send,
                        activity.getString(R.string.event_log_share)));
            } catch (Throwable ignored) {
                // Sharing is optional.
            }
        });
        clearButton.setOnClickListener(v -> {
            clear(activity);
            String empty = activity.getString(R.string.event_log_empty);
            contentForCopy[0] = empty;
            textView.setText(empty);
            PillNotifications.makeText(activity, R.string.event_log_cleared,
                    PillNotifications.LENGTH_SHORT).show();
        });
        closeButton.setOnClickListener(v -> dialog.dismiss());
        enabledCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            setEnabled(activity, isChecked);
            if (isChecked) log("UI", "event log enabled");
        });

        dialog.show();
        ButtonHints.install(dialog);
        Window window = dialog.getWindow();
        if (window != null) {
            WindowManager.LayoutParams params = window.getAttributes();
            int width = Math.min(Math.round(WindowSize.width(activity) * 0.94f),
                    dp(activity, 560));
            params.width = width;
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            window.setAttributes(params);
        }
    }
}
