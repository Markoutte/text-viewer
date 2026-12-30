package com.markoutte.textviewer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Manages built-in and downloadable whisper.cpp speech recognition models. */
final class WhisperModels {
    private static final String PREFS = "whisper_models";
    private static final String KEY_DEFAULT = "default_model";
    private static final String KEY_FIRST_USE = "first_use_seen";
    private static final String KEY_LANGUAGE = "transcription_language";
    private static final String DEFAULT_LANGUAGE = "ru";
    private static final String MODEL_DIR = "whisper";
    private static final String MODEL_BASE_URL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/";
    static final String DOWNLOAD_CHANNEL_ID = "whisper_downloads";
    private static final int DOWNLOAD_NOTIFICATION_BASE_ID = 8100;
    private static final int NOTIFICATION_PERMISSION_REQUEST = 8123;

    static final class Model {
        final String id;
        final String fileName;
        final String url;
        final String assetPath;
        final boolean embedded;
        final long expectedBytes;
        final int nameRes;
        final int descRes;

        Model(String id, String fileName, String url, String assetPath,
              boolean embedded, long expectedBytes, int nameRes, int descRes) {
            this.id = id;
            this.fileName = fileName;
            this.url = url;
            this.assetPath = assetPath;
            this.embedded = embedded;
            this.expectedBytes = expectedBytes;
            this.nameRes = nameRes;
            this.descRes = descRes;
        }
    }

    static final Model TINY = new Model(
            "tiny", "ggml-tiny-q5_1.bin", null,
            "models/ggml-tiny-q5_1.bin", true, 32152673L,
            R.string.whisper_model_tiny_name, R.string.whisper_model_tiny_desc);
    static final Model SMALL = new Model(
            "small", "ggml-small-q5_1.bin",
            MODEL_BASE_URL + "ggml-small-q5_1.bin", null, false, 190085487L,
            R.string.whisper_model_small_name, R.string.whisper_model_small_desc);

    // Recommended downloadable model first; the embedded fallback is last.
    static final Model[] MODELS = {SMALL, TINY};

    static final class DownloadState {
        volatile boolean active;
        volatile int percent;
    }

    interface Listener {
        void onModelsChanged();
    }

    interface DownloadCallback {
        void onFinished(boolean success);
    }

    private static final Object MODEL_LOCK = new Object();
    private static final Map<String, DownloadState> DOWNLOADS = new ConcurrentHashMap<>();
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private WhisperModels() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean hasSeenFirstUse(Context context) {
        return prefs(context).getBoolean(KEY_FIRST_USE, false);
    }

    static void markFirstUseSeen(Context context) {
        prefs(context).edit().putBoolean(KEY_FIRST_USE, true).apply();
    }

    static Model getConfiguredDefaultModel(Context context) {
        String id = prefs(context).getString(KEY_DEFAULT, TINY.id);
        for (Model model : MODELS) {
            if (model.id.equals(id)) return model;
        }
        return TINY;
    }

    static boolean isDefaultModel(Context context, Model model) {
        return model != null
                && model.id.equals(getConfiguredDefaultModel(context).id);
    }

    static void setDefaultModel(Context context, Model model) {
        if (model == null) return;
        prefs(context).edit()
                .putString(KEY_DEFAULT, model.id)
                .putBoolean(KEY_FIRST_USE, true)
                .apply();
        notifyModelsChanged();
    }

    static File modelsDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), MODEL_DIR);
    }

    static File modelFile(Context context, Model model) {
        return new File(modelsDir(context), model.fileName);
    }

    static boolean isInstalled(Context context, Model model) {
        if (model == null) return false;
        if (model.embedded) return true;
        File file = modelFile(context, model);
        long minSize = Math.max(1L, model.expectedBytes * 95L / 100L);
        return file.isFile() && file.length() >= minSize;
    }

    static Model getActiveModel(Context context) {
        Model configured = getConfiguredDefaultModel(context);
        if (isInstalled(context, configured)) return configured;
        for (Model model : MODELS) {
            if (isInstalled(context, model)) return model;
        }
        return TINY;
    }

    static File getActiveModelFile(Context context) throws IOException {
        Model active = getActiveModel(context);
        return ensureModelFile(context, active);
    }

    private static File ensureModelFile(Context context, Model model) throws IOException {
        if (model == null) return null;
        File dir = modelsDir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Could not create model directory");
        }
        File target = modelFile(context, model);
        if (!model.embedded) {
            if (isInstalled(context, model)) return target;
            throw new IOException("Speech recognition model is not downloaded");
        }
        synchronized (MODEL_LOCK) {
            if (target.isFile() && target.length() == model.expectedBytes) {
                return target;
            }
            File temp = new File(dir, model.fileName + ".tmp");
            try (InputStream input = context.getAssets().open(model.assetPath);
                 OutputStream output = new FileOutputStream(temp)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
            }
            if (target.exists() && !target.delete()) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                throw new IOException("Could not replace model");
            }
            if (!temp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                throw new IOException("Could not install model");
            }
            return target;
        }
    }

    static String getTranscriptionLanguage(Context context) {
        String code = prefs(context).getString(KEY_LANGUAGE, DEFAULT_LANGUAGE);
        if ("auto".equals(code) || "en".equals(code) || "ru".equals(code)
                || "ch".equals(code)) {
            return code;
        }
        return DEFAULT_LANGUAGE;
    }

    static void setTranscriptionLanguage(Context context, String code) {
        if (!"auto".equals(code) && !"en".equals(code) && !"ru".equals(code)
                && !"ch".equals(code)) {
            return;
        }
        prefs(context).edit().putString(KEY_LANGUAGE, code).apply();
        notifyModelsChanged();
    }

    static String getWhisperLanguageCode(Context context) {
        String code = getTranscriptionLanguage(context);
        // whisper.cpp uses the ISO code "zh" for Chinese.
        return "ch".equals(code) ? "zh" : code;
    }

    static void promptFirstUse(final Activity activity, final Runnable onReady) {
        if (activity == null || activity.isFinishing()) return;
        if (hasSeenFirstUse(activity)) {
            if (onReady != null) onReady.run();
            return;
        }
        showModelsDialog(activity, onReady, true);
    }

    static void showManagerDialog(final Activity activity, final Runnable onReady) {
        showModelsDialog(activity, onReady, false);
    }

    private static void showModelsDialog(final Activity activity, final Runnable onReady,
                                         final boolean firstUse) {
        if (activity == null || activity.isFinishing()) return;
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout dialogRoot = new FrameLayout(activity);
        int outerMargin = dp(activity, 12);
        dialogRoot.setPadding(outerMargin, outerMargin, outerMargin, outerMargin);
        dialogRoot.setClipChildren(false);
        dialogRoot.setClipToPadding(false);
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.dialog_background);
        card.setElevation(dp(activity, 10));
        card.setClipChildren(true);
        card.setClipToPadding(true);
        dialogRoot.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        if (firstUse) {
            TextView message = new TextView(activity);
            message.setText(R.string.whisper_models_need_download_message);
            message.setTextColor(color(activity, R.color.text_secondary));
            message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            message.setLineSpacing(0f, 1.15f);
            int messagePadH = dp(activity, 18);
            message.setPadding(messagePadH, dp(activity, 18), messagePadH, 0);
            card.addView(message, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        final LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 18);
        container.setPadding(pad, pad, pad, pad);
        final ScrollView scroll = new ScrollView(activity);
        scroll.addView(container, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        int footerPadH = dp(activity, 12);
        footer.setPadding(footerPadH, dp(activity, 4),
                footerPadH, dp(activity, 8));
        if (firstUse) {
            TextView useBuiltin = makeActionButton(activity,
                    R.string.whisper_models_use_builtin, R.color.accent);
            useBuiltin.setOnClickListener(v -> {
                markFirstUseSeen(activity);
                dialog.dismiss();
                if (onReady != null) onReady.run();
            });
            footer.addView(useBuiltin, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        footer.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView closeButton = makeFooterButton(activity,
                R.string.whisper_models_close, R.color.accent);
        closeButton.setOnClickListener(v -> dialog.dismiss());
        footer.addView(closeButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final boolean[] dismissed = {false};
        final Runnable[] refreshRef = new Runnable[1];
        final Listener listener = () -> {
            if (!dismissed[0] && dialog.isShowing() && refreshRef[0] != null) {
                refreshRef[0].run();
            }
        };
        refreshRef[0] = () -> {
            if (dismissed[0]) return;
            container.removeAllViews();
            for (final Model model : MODELS) {
                boolean installed = isInstalled(activity, model);
                boolean downloading = isDownloading(model);
                int percent = getDownloadPercent(model);
                boolean isDefault = installed && isDefaultModel(activity, model);
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackgroundResource(isDefault
                        ? R.drawable.whisper_model_selected_background
                        : R.drawable.dialog_input_background);
                int rowPadH = dp(activity, 12);
                row.setPadding(rowPadH, dp(activity, 10), rowPadH, dp(activity, 10));
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rowParams.bottomMargin = dp(activity, 10);

                TextView title = new TextView(activity);
                title.setText(activity.getString(model.nameRes)
                        + " · " + Util.formatBytes(model.expectedBytes));
                title.setTextColor(color(activity, isDefault
                        ? R.color.accent : R.color.text_primary));
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
                title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                row.addView(title, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

                TextView status = new TextView(activity);
                StringBuilder statusText = new StringBuilder();
                if (downloading) {
                    statusText.append(activity.getString(
                            R.string.whisper_models_downloading, Math.max(0, percent)));
                } else {
                    if (installed) {
                        statusText.append(activity.getString(model.embedded
                                ? R.string.whisper_models_builtin_status
                                : R.string.whisper_models_downloaded_status));
                        if (isDefault) {
                            statusText.append(" · ").append(activity.getString(
                                    R.string.whisper_models_default_status));
                        }
                        statusText.append(" · ");
                    }
                    statusText.append(activity.getString(model.descRes));
                }
                status.setText(statusText.toString());
                status.setTextColor(color(activity, downloading || isDefault
                        ? R.color.accent : R.color.text_secondary));
                status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                statusParams.topMargin = dp(activity, 3);
                row.addView(status, statusParams);

                final Runnable selectAction = () -> {
                    if (!isDefaultModel(activity, model)) {
                        setDefaultModel(activity, model);
                    }
                    if (onReady != null) {
                        if (dialog.isShowing()) dialog.dismiss();
                        onReady.run();
                    }
                };
                if (installed && !downloading) {
                    row.setClickable(true);
                    row.setFocusable(true);
                    row.setOnClickListener(v -> selectAction.run());
                }

                if (!downloading) {
                    LinearLayout actions = new LinearLayout(activity);
                    actions.setOrientation(LinearLayout.HORIZONTAL);
                    actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                    if (!installed) {
                        TextView download = makeActionButton(activity,
                                R.string.whisper_models_download, R.color.accent);
                        download.setOnClickListener(v -> {
                            if (firstUse || onReady != null) {
                                startDownload(activity, model, success -> {
                                    if (success && !dismissed[0]) {
                                        setDefaultModel(activity, model);
                                        if (dialog.isShowing()) dialog.dismiss();
                                        if (onReady != null) onReady.run();
                                    }
                                });
                            } else {
                                startDownload(activity, model, null);
                            }
                        });
                        actions.addView(download);
                    } else {
                        if (!model.embedded) {
                            TextView delete = makeActionButton(activity,
                                    R.string.whisper_models_delete, R.color.danger);
                            delete.setOnClickListener(v -> new AlertDialog.Builder(activity)
                                    .setMessage(activity.getString(
                                            R.string.whisper_models_delete_confirm,
                                            activity.getString(model.nameRes)))
                                    .setPositiveButton(R.string.whisper_models_delete,
                                            (confirm, which) -> deleteModel(activity, model))
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .show());
                            actions.addView(delete);
                        }
                    }
                    if (actions.getChildCount() > 0) {
                        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                        actionParams.topMargin = dp(activity, 4);
                        row.addView(actions, actionParams);
                    }
                }
                container.addView(row, rowParams);
            }
            container.addView(buildLanguageSelector(activity, container));
            addGroupPurposeAndSeparator(activity, container,
                    R.string.whisper_models_purpose);
            container.addView(buildQwenModelRow(activity), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            addGroupPurposeAndSeparator(activity, container,
                    R.string.qwen_model_purpose);
            container.addView(buildHyMtModelRow(activity), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            addGroupPurposeAndSeparator(activity, container,
                    R.string.translation_model_purpose);
        };
        registerListener(listener);
        dialog.setOnDismissListener(d -> {
            dismissed[0] = true;
            unregisterListener(listener);
        });
        refreshRef[0].run();
        dialog.setContentView(dialogRoot, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.3f);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            window.setGravity(Gravity.CENTER);
        }
    }

    private static TextView makeFooterButton(Activity activity, int textRes, int colorRes) {
        TextView button = makeActionButton(activity, textRes, colorRes);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        int padH = dp(activity, 12);
        int padV = dp(activity, 10);
        button.setPadding(padH, padV, padH, padV);
        return button;
    }

    private static void addGroupPurposeAndSeparator(final Activity activity,
                                                    final LinearLayout container,
                                                    int purposeRes) {
        TextView purpose = new TextView(activity);
        purpose.setText(purposeRes);
        purpose.setTextColor(color(activity, R.color.text_secondary));
        purpose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        purpose.setLineSpacing(0f, 1.15f);
        LinearLayout.LayoutParams purposeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        purposeParams.leftMargin = dp(activity, 4);
        purposeParams.rightMargin = dp(activity, 4);
        purposeParams.bottomMargin = dp(activity, 2);
        container.addView(purpose, purposeParams);

        WaveLineView wave = new WaveLineView(activity,
                color(activity, R.color.text_secondary));
        LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 18));
        waveParams.leftMargin = dp(activity, 4);
        waveParams.rightMargin = dp(activity, 4);
        waveParams.topMargin = dp(activity, 2);
        waveParams.bottomMargin = dp(activity, 10);
        container.addView(wave, waveParams);
    }

    private static LinearLayout buildQwenModelRow(final Activity activity) {
        boolean installed = QwenModel.isInstalled(activity);
        boolean downloading = QwenModel.isDownloading();
        int percent = QwenModel.getPercent();
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundResource(R.drawable.dialog_input_background);
        int rowPadH = dp(activity, 12);
        row.setPadding(rowPadH, dp(activity, 10), rowPadH, dp(activity, 10));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = dp(activity, 10);

        TextView title = new TextView(activity);
        title.setText(activity.getString(R.string.qwen_model_name)
                + " · " + Util.formatBytes(QwenModel.EXPECTED_BYTES));
        title.setTextColor(color(activity, R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView status = new TextView(activity);
        StringBuilder statusText = new StringBuilder();
        if (downloading) {
            statusText.append(activity.getString(
                    R.string.whisper_models_downloading, Math.max(0, percent)));
        } else {
            if (installed) {
                statusText.append(activity.getString(
                        R.string.whisper_models_downloaded_status)).append(" · ");
            }
            statusText.append(activity.getString(R.string.qwen_model_desc));
        }
        status.setText(statusText.toString());
        status.setTextColor(color(activity, downloading
                ? R.color.accent : R.color.text_secondary));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(activity, 3);
        row.addView(status, statusParams);

        if (!downloading) {
            LinearLayout actions = new LinearLayout(activity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            if (!installed) {
                TextView download = makeActionButton(activity,
                        R.string.whisper_models_download, R.color.accent);
                download.setOnClickListener(v -> QwenModel.startDownload(activity,
                        new QwenModel.Listener() {
                            @Override
                            public void onProgress(int progress) {
                                // Progress refreshes through WhisperModels listeners.
                            }

                            @Override
                            public void onFinished(boolean success) {
                                PillNotifications.makeText(activity,
                                        success ? R.string.qwen_model_downloaded
                                                : R.string.rss_qwen_download_failed,
                                        PillNotifications.LENGTH_SHORT).show();
                            }
                        }));
                actions.addView(download);
            } else {
                TextView delete = makeActionButton(activity,
                        R.string.whisper_models_delete, R.color.danger);
                delete.setOnClickListener(v -> new AlertDialog.Builder(activity)
                        .setMessage(activity.getString(
                                R.string.whisper_models_delete_confirm,
                                activity.getString(R.string.qwen_model_name)))
                        .setPositiveButton(R.string.whisper_models_delete,
                                (confirm, which) -> QwenModel.deleteModel(activity))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show());
                actions.addView(delete);
            }
            if (actions.getChildCount() > 0) {
                LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                actionParams.topMargin = dp(activity, 4);
                row.addView(actions, actionParams);
            }
        }
        return row;
    }

    private static LinearLayout buildHyMtModelRow(final Activity activity) {
        boolean installed = HyMtModel.isInstalled(activity);
        boolean downloading = HyMtModel.isDownloading();
        int percent = HyMtModel.getPercent();
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundResource(R.drawable.dialog_input_background);
        int rowPadH = dp(activity, 12);
        row.setPadding(rowPadH, dp(activity, 10), rowPadH, dp(activity, 10));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = dp(activity, 10);

        TextView title = new TextView(activity);
        title.setText(activity.getString(R.string.translation_model_name)
                + " · " + Util.formatBytes(HyMtModel.EXPECTED_BYTES));
        title.setTextColor(color(activity, R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView status = new TextView(activity);
        StringBuilder statusText = new StringBuilder();
        if (downloading) {
            statusText.append(activity.getString(
                    R.string.whisper_models_downloading, Math.max(0, percent)));
        } else {
            if (installed) {
                statusText.append(activity.getString(
                        R.string.whisper_models_downloaded_status)).append(" · ");
            }
            statusText.append(activity.getString(R.string.translation_model_desc));
        }
        status.setText(statusText.toString());
        status.setTextColor(color(activity, downloading
                ? R.color.accent : R.color.text_secondary));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(activity, 3);
        row.addView(status, statusParams);

        if (!downloading) {
            LinearLayout actions = new LinearLayout(activity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            if (!installed) {
                TextView download = makeActionButton(activity,
                        R.string.whisper_models_download, R.color.accent);
                download.setOnClickListener(v -> HyMtModel.startDownload(activity,
                        new HyMtModel.Listener() {
                            @Override
                            public void onProgress(int progress) {
                                // Progress refreshes through WhisperModels listeners.
                            }

                            @Override
                            public void onFinished(boolean success) {
                                PillNotifications.makeText(activity,
                                        success ? R.string.translation_model_downloaded
                                                : R.string.translation_model_download_failed,
                                        PillNotifications.LENGTH_SHORT).show();
                            }
                        }));
                actions.addView(download);
            } else {
                TextView delete = makeActionButton(activity,
                        R.string.whisper_models_delete, R.color.danger);
                delete.setOnClickListener(v -> new AlertDialog.Builder(activity)
                        .setMessage(activity.getString(
                                R.string.whisper_models_delete_confirm,
                                activity.getString(R.string.translation_model_name)))
                        .setPositiveButton(R.string.whisper_models_delete,
                                (confirm, which) -> HyMtModel.deleteModel(activity))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show());
                actions.addView(delete);
            }
            if (actions.getChildCount() > 0) {
                LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                actionParams.topMargin = dp(activity, 4);
                row.addView(actions, actionParams);
            }
        }
        return row;
    }

    private static TextView makeActionButton(Activity activity, int textRes, int colorRes) {
        TextView button = new TextView(activity);
        button.setText(textRes);
        button.setTextColor(color(activity, colorRes));
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        int padH = dp(activity, 10);
        int padV = dp(activity, 7);
        button.setPadding(padH, padV, padH, padV);
        button.setClickable(true);
        button.setFocusable(true);
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        return button;
    }

    private static LinearLayout buildLanguageSelector(final Activity activity,
                                                       final LinearLayout container) {
        LinearLayout block = new LinearLayout(activity);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blockParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blockParams.bottomMargin = dp(activity, 12);
        block.setLayoutParams(blockParams);

        LinearLayout options = new LinearLayout(activity);
        options.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams optionsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        block.addView(options, optionsParams);

        String selected = getTranscriptionLanguage(activity);
        String[] codes = {"auto", "en", "ru", "ch"};
        int[] labels = {R.string.whisper_language_auto, R.string.whisper_language_en,
                R.string.whisper_language_ru, R.string.whisper_language_ch};
        for (int i = 0; i < codes.length; i++) {
            final String code = codes[i];
            boolean active = code.equals(selected);
            TextView option = new TextView(activity);
            option.setText(labels[i]);
            option.setGravity(Gravity.CENTER);
            option.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            option.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            option.setTextColor(active ? 0xFFFFFFFF : color(activity, R.color.text_primary));
            option.setBackgroundResource(active
                    ? R.drawable.whisper_language_selected
                    : R.drawable.whisper_language_normal);
            option.setClickable(true);
            option.setFocusable(true);
            option.setPadding(0, dp(activity, 8), 0, dp(activity, 8));
            option.setOnClickListener(v -> setTranscriptionLanguage(activity, code));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) params.leftMargin = dp(activity, 6);
            options.addView(option, params);
        }
        return block;
    }

    static boolean isDownloading(Model model) {
        DownloadState state = model == null ? null : DOWNLOADS.get(model.id);
        return state != null && state.active;
    }

    static int getDownloadPercent(Model model) {
        DownloadState state = model == null ? null : DOWNLOADS.get(model.id);
        return state != null && state.active ? state.percent : -1;
    }

    private static int notificationId(Model model) {
        for (int i = 0; i < MODELS.length; i++) {
            if (MODELS[i].id.equals(model.id)) {
                return DOWNLOAD_NOTIFICATION_BASE_ID + i;
            }
        }
        return DOWNLOAD_NOTIFICATION_BASE_ID;
    }

    static void ensureDownloadChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                DOWNLOAD_CHANNEL_ID,
                context.getString(R.string.whisper_download_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        manager.createNotificationChannel(channel);
    }

    private static void showDownloadNotification(Context context, Model model,
                                                 int percent, boolean complete,
                                                 boolean failed) {
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            ensureDownloadChannel(context);
            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder = new Notification.Builder(context, DOWNLOAD_CHANNEL_ID);
            } else {
                //noinspection deprecation
                builder = new Notification.Builder(context);
            }
            Intent open = new Intent(context, AppEntry.mainActivity());
            open.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getActivity(context, 0, open, flags);
            builder.setSmallIcon(R.drawable.ic_download)
                    .setContentTitle(context.getString(model.nameRes))
                    .setContentIntent(pending);
            if (complete) {
                builder.setContentText(context.getString(R.string.whisper_models_downloaded))
                        .setOngoing(false)
                        .setAutoCancel(true)
                        .setProgress(0, 0, false);
            } else if (failed) {
                builder.setContentText(context.getString(R.string.whisper_models_download_failed))
                        .setOngoing(false)
                        .setAutoCancel(true)
                        .setProgress(0, 0, false);
            } else {
                builder.setContentText(context.getString(
                                R.string.whisper_models_downloading, Math.max(0, percent)))
                        .setOngoing(true)
                        .setAutoCancel(false)
                        .setProgress(100, Math.max(0, Math.min(100, percent)), false);
            }
            manager.notify(notificationId(model), builder.build());
        } catch (Throwable ignored) {
            // Notifications are optional; the download still continues.
        }
    }

    private static void startDownloadService(Context context) {
        try {
            Intent intent = new Intent(context, WhisperDownloadService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable failure) {
            AppLog.log("WHISPER", "foreground service start failed: " + failure);
        }
    }

    private static void stopDownloadServiceIfIdle(Context context) {
        for (DownloadState state : DOWNLOADS.values()) {
            if (state != null && state.active) return;
        }
        try {
            context.stopService(new Intent(context, WhisperDownloadService.class));
        } catch (Throwable ignored) {
            // Service may not be running.
        }
    }

    static void startDownload(final Context context, final Model model,
                              final DownloadCallback callback) {
        if (context == null || model == null || model.embedded || model.url == null) return;
        final Context appContext = context.getApplicationContext();
        DownloadState existing = DOWNLOADS.get(model.id);
        if (existing != null && existing.active) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context instanceof Activity) {
            Activity activity = (Activity) context;
            if (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                try {
                    activity.requestPermissions(new String[]{
                            Manifest.permission.POST_NOTIFICATIONS},
                            NOTIFICATION_PERMISSION_REQUEST);
                } catch (Exception ignored) {
                    // Continue without notification permission.
                }
            }
        }
        final DownloadState state = new DownloadState();
        state.active = true;
        state.percent = 0;
        DOWNLOADS.put(model.id, state);
        startDownloadService(appContext);
        notifyModelsChanged();
        MAIN_HANDLER.post(() -> PillNotifications.makeText(appContext,
                R.string.whisper_models_downloading_background,
                PillNotifications.LENGTH_SHORT).show());
        AppLog.log("WHISPER", "download start model=" + model.id + " url=" + model.url);
        showDownloadNotification(appContext, model, 0, false, false);
        AppExecutors.io().execute(() -> {
            boolean success = false;
            String error = null;
            File dir = modelsDir(appContext);
            File temp = new File(dir, model.fileName + ".tmp");
            File target = modelFile(appContext, model);
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    throw new IOException("Could not create model directory");
                }
                if (isInstalled(appContext, model)) {
                    success = true;
                    state.percent = 100;
                } else {
                    final long expected = model.expectedBytes;
                    long total = expected;
                    long written = temp.isFile() ? temp.length() : 0L;
                    if (written > expected) {
                        //noinspection ResultOfMethodCallIgnored
                        temp.delete();
                        written = 0L;
                    }
                    final int maxAttempts = 24;
                    int attempts = 0;
                    while (!success && attempts < maxAttempts) {
                        boolean retryable = true;
                        HttpURLConnection connection = null;
                        InputStream input = null;
                        OutputStream output = null;
                        try {
                            connection = openConnection(model.url, written);
                            int code = connection.getResponseCode();
                            if (code == 416) {
                                if (written >= expected) {
                                    success = true;
                                    break;
                                }
                                //noinspection ResultOfMethodCallIgnored
                                temp.delete();
                                written = 0L;
                                attempts++;
                                retryable = false;
                                continue;
                            }
                            if (code == 206) {
                                long start = parseContentRangeStart(
                                        connection.getHeaderField("Content-Range"));
                                if (start >= 0 && start != written) {
                                    //noinspection ResultOfMethodCallIgnored
                                    temp.delete();
                                    written = 0L;
                                    attempts++;
                                    retryable = false;
                                    continue;
                                }
                            } else if (code == 200) {
                                written = 0L;
                            } else {
                                if (code >= 400 && code < 500 && code != 408 && code != 429) {
                                    retryable = false;
                                }
                                throw new IOException("HTTP " + code);
                            }
                            String contentRange = connection.getHeaderField("Content-Range");
                            long rangeTotal = parseContentRangeTotal(contentRange);
                            if (rangeTotal > 0) total = rangeTotal;
                            long contentLength = parseLongHeader(
                                    connection.getHeaderField("Content-Length"));
                            if (code == 200 && contentLength > 0) total = contentLength;
                            if (total <= 0) total = expected;
                            long usable = dir.getUsableSpace();
                            if (usable > 0 && usable < Math.max(0L, total - written)
                                    + 8L * 1024 * 1024) {
                                retryable = false;
                                throw new IOException("Not enough free space");
                            }
                            input = connection.getInputStream();
                            output = new FileOutputStream(temp, written > 0);
                            byte[] buffer = new byte[128 * 1024];
                            int lastPercent = total > 0
                                    ? (int) Math.max(0, Math.min(99, written * 100 / total)) : 0;
                            long lastNotify = 0L;
                            long lastNotification = 0L;
                            state.percent = lastPercent;
                            notifyModelsChanged();
                            int read;
                            while ((read = input.read(buffer)) != -1) {
                                output.write(buffer, 0, read);
                                written += read;
                                int percent = total > 0
                                        ? (int) Math.max(0, Math.min(99,
                                        written * 100 / total)) : 0;
                                long now = SystemClock.uptimeMillis();
                                if (percent != lastPercent
                                        && (now - lastNotify >= 150 || percent >= 99)) {
                                    lastPercent = percent;
                                    lastNotify = now;
                                    state.percent = percent;
                                    notifyModelsChanged();
                                    if (now - lastNotification >= 500 || percent >= 99) {
                                        lastNotification = now;
                                        showDownloadNotification(appContext, model, percent,
                                                false, false);
                                    }
                                }
                            }
                            output.flush();
                            closeQuietly(output);
                            output = null;
                            closeQuietly(input);
                            input = null;
                            if (total > 0 && written < total) {
                                throw new IOException("Incomplete download");
                            }
                            if (written < expected * 95L / 100L) {
                                throw new IOException("Unexpected model size");
                            }
                            success = true;
                        } catch (Throwable failure) {
                            error = failure.getMessage();
                            if (error == null || error.trim().isEmpty()) {
                                error = failure.getClass().getSimpleName();
                            }
                            AppLog.log("WHISPER", "download attempt failed model="
                                    + model.id + " attempt=" + (attempts + 1)
                                    + " written=" + written + " error=" + error);
                            if (!retryable) break;
                            attempts++;
                            if (attempts >= maxAttempts) break;
                        } finally {
                            closeQuietly(output);
                            closeQuietly(input);
                            if (connection != null) connection.disconnect();
                        }
                        if (!success) {
                            long onDisk = temp.isFile() ? temp.length() : 0L;
                            if (onDisk > expected) {
                                //noinspection ResultOfMethodCallIgnored
                                temp.delete();
                                onDisk = 0L;
                            }
                            written = onDisk;
                            long delay = Math.min(15000L,
                                    1000L * (1L << Math.min(4, Math.max(0, attempts - 1))));
                            AppLog.log("WHISPER", "download retry model=" + model.id
                                    + " in " + delay + "ms written=" + written);
                            try {
                                Thread.sleep(delay);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                    }
                    if (success) {
                        if (target.exists() && !target.delete()) {
                            throw new IOException("Could not replace model");
                        }
                        if (!temp.renameTo(target)) {
                            throw new IOException("Could not save model");
                        }
                        state.percent = 100;
                        AppLog.log("WHISPER", "download complete model=" + model.id
                                + " bytes=" + written);
                    } else {
                        if (error == null || error.trim().isEmpty()) {
                            error = "Download failed";
                        }
                        throw new IOException(error);
                    }
                }
            } catch (Throwable failure) {
                error = failure.getMessage();
                if (error == null || error.trim().isEmpty()) {
                    error = failure.getClass().getSimpleName();
                }
                AppLog.log("WHISPER", "download failed model=" + model.id
                        + " error=" + error);
            }
            state.active = false;
            if (success) {
                markFirstUseSeen(appContext);
                showDownloadNotification(appContext, model, 100, true, false);
            } else {
                showDownloadNotification(appContext, model, 0, false, true);
            }
            final boolean ok = success;
            final String failure = error;
            MAIN_HANDLER.post(() -> {
                stopDownloadServiceIfIdle(appContext);
                notifyModelsChanged();
                if (!ok) {
                    String message = appContext.getString(R.string.whisper_models_download_failed);
                    if (failure != null && !failure.trim().isEmpty()) {
                        message += ": " + failure;
                    }
                    PillNotifications.makeText(appContext, message, PillNotifications.LENGTH_LONG).show();
                } else if (callback == null) {
                    PillNotifications.makeText(appContext, R.string.whisper_models_downloaded,
                            PillNotifications.LENGTH_SHORT).show();
                }
                if (callback != null) callback.onFinished(ok);
            });
        });
    }

    private static HttpURLConnection openConnection(String urlText, long rangeStart)
            throws IOException {
        URL current = new URL(urlText);
        for (int redirect = 0; redirect < 8; redirect++) {
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("User-Agent", "ESPm/1.10 (Android)");
            connection.setRequestProperty("Accept", "*/*");
            connection.setRequestProperty("Connection", "close");
            if (rangeStart > 0) {
                connection.setRequestProperty("Range", "bytes=" + rangeStart + "-");
            }
            connection.connect();
            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new IOException("Redirect without location");
                }
                current = new URL(current, location);
                continue;
            }
            if (code >= 200 && code < 300) return connection;
            connection.disconnect();
            throw new IOException("HTTP " + code);
        }
        throw new IOException("Too many redirects");
    }

    private static long parseLongHeader(String value) {
        if (value == null) return -1L;
        try {
            return Long.parseLong(value.trim());
        } catch (Exception ignored) {
            return -1L;
        }
    }

    private static long parseContentRangeStart(String header) {
        if (header == null) return -1L;
        int space = header.indexOf(' ');
        int dash = header.indexOf('-', space + 1);
        if (space < 0 || dash <= space + 1) return -1L;
        try {
            return Long.parseLong(header.substring(space + 1, dash).trim());
        } catch (Exception ignored) {
            return -1L;
        }
    }

    private static long parseContentRangeTotal(String header) {
        if (header == null) return -1L;
        int slash = header.lastIndexOf('/');
        if (slash < 0 || slash >= header.length() - 1) return -1L;
        String total = header.substring(slash + 1).trim();
        if ("*".equals(total)) return -1L;
        try {
            long value = Long.parseLong(total);
            return value > 0 ? value : -1L;
        } catch (Exception ignored) {
            return -1L;
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Ignore close failures.
        }
    }

    static boolean deleteModel(Context context, Model model) {
        if (context == null || model == null || model.embedded) return false;
        if (isDownloading(model)) return false;
        File file = modelFile(context, model);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        File temp = new File(modelsDir(context), model.fileName + ".tmp");
        //noinspection ResultOfMethodCallIgnored
        temp.delete();
        if (isDefaultModel(context, model)) {
            Model replacement = TINY;
            for (Model candidate : MODELS) {
                if (candidate != model && isInstalled(context, candidate)) {
                    replacement = candidate;
                    break;
                }
            }
            prefs(context).edit().putString(KEY_DEFAULT, replacement.id).apply();
        }
        PillNotifications.makeText(context.getApplicationContext(),
                R.string.whisper_models_deleted, PillNotifications.LENGTH_SHORT).show();
        notifyModelsChanged();
        return true;
    }

    static void registerListener(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) LISTENERS.add(listener);
    }

    static void unregisterListener(Listener listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    static void notifyModelsChanged() {
        MAIN_HANDLER.post(() -> {
            for (Listener listener : LISTENERS) {
                try {
                    listener.onModelsChanged();
                } catch (Exception ignored) {
                    // A dismissed dialog must not break model management.
                }
            }
        });
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static int color(Activity activity, int resId) {
        return activity.getColor(resId);
    }
}
