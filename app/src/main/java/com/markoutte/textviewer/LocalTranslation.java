package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shows the local translation dialog and coordinates optional in-place replacement. */
final class LocalTranslation {
    interface ReplaceListener {
        void onReplace(String translatedText);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile int activeRequestId;

    private LocalTranslation() {
    }

    static void start(final Activity activity, final String selectedText,
                      final ReplaceListener replaceListener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        final String original = selectedText == null ? "" : selectedText.trim();
        if (original.isEmpty()) return;
        if (HyMtModel.isDownloading()) {
            PillNotifications.makeText(activity,
                    activity.getString(R.string.translation_model_downloading,
                            Math.max(0, HyMtModel.getPercent())),
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (!HyMtModel.isInstalled(activity)) {
            showMissingModelDialog(activity);
            return;
        }

        final boolean replaceAllowed = replaceListener != null;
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

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        LinearLayout textRow = new LinearLayout(activity);
        textRow.setOrientation(LinearLayout.HORIZONTAL);
        textRow.setGravity(Gravity.TOP);
        int rowPadH = dp(activity, 20);
        textRow.setPadding(rowPadH, dp(activity, 16), rowPadH, dp(activity, 8));

        final ImageButton switchButton = new ImageButton(activity);
        switchButton.setImageResource(R.drawable.ic_translation_switch);
        switchButton.setScaleType(ImageView.ScaleType.FIT_CENTER);
        switchButton.setColorFilter(activity.getColor(R.color.accent));
        int iconPad = dp(activity, 4);
        switchButton.setPadding(iconPad, iconPad, iconPad, iconPad);
        switchButton.setBackground(null);
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            switchButton.setBackgroundResource(ripple.resourceId);
        }
        switchButton.setContentDescription(activity.getString(
                R.string.translation_original_label));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                dp(activity, 26), dp(activity, 26));
        iconParams.topMargin = dp(activity, 1);
        iconParams.rightMargin = dp(activity, 4);
        textRow.addView(switchButton, iconParams);

        final TextView contentView = new TextView(activity);
        contentView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        contentView.setTextColor(activity.getColor(R.color.text_secondary));
        contentView.setLineSpacing(0f, 1.2f);
        contentView.setGravity(Gravity.START | Gravity.TOP);
        contentView.setTextIsSelectable(true);
        contentView.setText(progressContent(activity, original));
        contentView.setTextColor(activity.getColor(R.color.text_secondary));
        textRow.addView(contentView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        scroll.addView(textRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        int footerPadH = dp(activity, 12);
        footer.setPadding(footerPadH, dp(activity, 4),
                footerPadH, dp(activity, 8));

        final TextView replaceButton;
        if (replaceAllowed) {
            replaceButton = makeFooterButton(activity, R.string.translation_replace,
                    R.color.accent);
            replaceButton.setEnabled(false);
            replaceButton.setAlpha(0.35f);
            footer.addView(replaceButton, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            replaceButton = null;
        }
        footer.addView(new View(activity), new LinearLayout.LayoutParams(
                0, 1, 1f));
        TextView closeButton = makeFooterButton(activity, R.string.translation_close,
                R.color.accent);
        footer.addView(closeButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final boolean[] dismissed = {false};
        final boolean[] finished = {false};
        final boolean[] failed = {false};
        final boolean[] showingOriginal = {false};
        final String[] translatedRef = {null};
        final Runnable updateContent = () -> {
            if (showingOriginal[0]) {
                contentView.setText(original);
                contentView.setTextColor(activity.getColor(R.color.text_primary));
            } else if (translatedRef[0] != null) {
                contentView.setText(translatedRef[0]);
                contentView.setTextColor(activity.getColor(R.color.text_primary));
            } else if (failed[0]) {
                contentView.setText(R.string.translation_failed);
                contentView.setTextColor(activity.getColor(R.color.danger));
            } else {
                contentView.setText(progressContent(activity, original));
                contentView.setTextColor(activity.getColor(R.color.text_secondary));
            }
        };
        switchButton.setOnClickListener(v -> {
            showingOriginal[0] = !showingOriginal[0];
            switchButton.setContentDescription(activity.getString(showingOriginal[0]
                    ? R.string.translation_result_label
                    : R.string.translation_original_label));
            updateContent.run();
        });
        closeButton.setOnClickListener(v -> dialog.dismiss());
        if (replaceButton != null) {
            replaceButton.setOnClickListener(v -> {
                final String translated = translatedRef[0];
                if (translated == null || translated.trim().isEmpty()) return;
                finished[0] = true;
                dialog.dismiss();
                replaceListener.onReplace(translated);
            });
        }

        final int requestId = HyMtModel.beginTranslation();
        activeRequestId = requestId;
        dialog.setOnDismissListener(d -> {
            dismissed[0] = true;
            if (!finished[0] && activeRequestId == requestId) {
                activeRequestId = 0;
                HyMtModel.cancelGeneration(requestId);
            }
        });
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

        final android.content.Context appContext = activity.getApplicationContext();
        final String targetLanguage = HyMtModel.chooseTargetLanguage(activity, original);
        AppExecutors.io().execute(() -> {
            if (activeRequestId != requestId) return;
            String result = null;
            try {
                result = HyMtModel.translate(appContext, original, targetLanguage, requestId);
            } catch (Throwable failure) {
                AppLog.log("TRANSLATE", "dialog translation failed: " + failure);
            }
            final String translated = result == null ? null : result.trim();
            MAIN.post(() -> {
                if (dismissed[0] || !dialog.isShowing()
                        || activity.isFinishing() || activity.isDestroyed()
                        || activeRequestId != requestId) {
                    return;
                }
                finished[0] = true;
                if (translated == null || translated.isEmpty()) {
                    failed[0] = true;
                    updateContent.run();
                    return;
                }
                translatedRef[0] = translated;
                updateContent.run();
                if (replaceButton != null) {
                    replaceButton.setEnabled(true);
                    replaceButton.setAlpha(1f);
                }
            });
        });
    }

    private static String progressContent(Activity activity, String original) {
        return activity.getString(R.string.translation_in_progress, original);
    }

    private static TextView makeFooterButton(Activity activity, int textRes, int colorRes) {
        TextView button = new TextView(activity);
        button.setText(textRes);
        button.setTextColor(activity.getColor(colorRes));
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setClickable(true);
        button.setFocusable(true);
        int padH = dp(activity, 12);
        int padV = dp(activity, 10);
        button.setPadding(padH, padV, padH, padV);
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        return button;
    }

    static boolean translationSupported(TextView sourceView) {
        return sourceView instanceof EditText
                && sourceView.isEnabled()
                && sourceView.getEditableText() != null;
    }

    static void translateFromTextView(final Activity activity, final TextView sourceView,
                                      final boolean allowReplace) {
        if (activity == null || sourceView == null) return;
        CharSequence content = sourceView.getText();
        if (content == null) return;
        int selectionStart = sourceView.getSelectionStart();
        int selectionEnd = sourceView.getSelectionEnd();
        if (selectionStart < 0 || selectionEnd < 0) return;
        final int start = Math.min(selectionStart, selectionEnd);
        final int end = Math.max(selectionStart, selectionEnd);
        if (start >= end || end > content.length()) return;
        final String selected = content.subSequence(start, end).toString();
        if (selected.trim().isEmpty()) return;
        final ReplaceListener listener;
        if (allowReplace && translationSupported(sourceView)) {
            listener = translated -> replaceInTextView(sourceView, start, end, selected, translated);
        } else {
            listener = null;
        }
        start(activity, selected, listener);
    }

    static ActionMode.Callback createTextViewCallback(final Activity activity,
                                                      final TextView sourceView,
                                                      final boolean allowReplace) {
        return new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                Util.ensureActionAtEnd(menu, R.id.action_translate,
                        activity.getString(R.string.menu_local_translate));
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                Util.ensureActionAtEnd(menu, R.id.action_translate,
                        activity.getString(R.string.menu_local_translate));
                return true;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item.getItemId() == R.id.action_translate) {
                    translateFromTextView(activity, sourceView, allowReplace);
                    mode.finish();
                    return true;
                }
                return false;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
            }
        };
    }

    static void replaceInTextView(TextView sourceView, int start, int end,
                                  String original, String translated) {
        if (sourceView == null || translated == null) return;
        CharSequence content = sourceView.getText();
        if (!(content instanceof Editable)) return;
        Editable editable = (Editable) content;
        if (start < 0 || end < start || end > editable.length()
                || !editable.subSequence(start, end).toString().equals(original)) {
            PillNotifications.makeText(sourceView.getContext(),
                    R.string.translation_text_changed, PillNotifications.LENGTH_SHORT).show();
            return;
        }
        editable.replace(start, end, translated);
        if (sourceView instanceof EditText) {
            ((EditText) sourceView).setSelection(
                    Math.max(0, Math.min(editable.length(), start + translated.length())));
        }
    }

    static void showMissingModelDialog(final Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.translation_model_missing_title)
                .setMessage(R.string.translation_model_missing_message)
                .setPositiveButton(R.string.translation_open_models, (dialog, which) ->
                        WhisperModels.showManagerDialog(activity, null))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
