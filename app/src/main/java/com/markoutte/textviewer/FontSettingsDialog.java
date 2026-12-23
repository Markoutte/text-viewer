package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Bottom dialog for changing reading font family, size, spacing and margins. */
final class FontSettingsDialog {

    interface Host {
        boolean isEditing();
        boolean supportsKind();
        boolean isDestroyed();
        boolean isFinishing();
        void hideHeader();
        void showHeader();
        void applyWithAnchor();
        int dp(int value);
        int color(int resourceId);
        Typeface monospaceTypeface();
    }

    private final Activity activity;
    private final FontSettingsStore store;
    private final Host host;

    FontSettingsDialog(Activity activity, FontSettingsStore store, Host host) {
        this.activity = activity;
        this.store = store;
        this.host = host;
    }

    void show() {
        if (host.isEditing() || !host.supportsKind()) return;
        host.hideHeader();
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundResource(R.drawable.dialog_background);
        container.setPadding(0, host.dp(10), 0, host.dp(10));

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        addSpacer(row);

        final String[] familyValues = {"sans", "serif", "monospace"};
        final int[] familyDescriptions = {
                R.string.font_family_sans, R.string.font_family_serif,
                R.string.font_family_monospace
        };
        final Typeface[] familyTypefaces = {
                Typeface.SANS_SERIF, Typeface.SERIF, host.monospaceTypeface()
        };
        LinearLayout familyGroup = new LinearLayout(activity);
        familyGroup.setOrientation(LinearLayout.HORIZONTAL);
        familyGroup.setBackgroundResource(R.drawable.font_family_group_background);
        familyGroup.setPadding(host.dp(4), host.dp(4), host.dp(4), host.dp(4));
        LinearLayout.LayoutParams familyGroupParams =
                new LinearLayout.LayoutParams(0, host.dp(36));
        familyGroupParams.width = host.dp(28) * familyValues.length + host.dp(8);
        row.addView(familyGroup, familyGroupParams);
        addSpacer(row);

        final TextView[] familyButtons = new TextView[familyValues.length];
        for (int i = 0; i < familyValues.length; i++) {
            TextView option = makeTextButton("Aa", familyTypefaces[i],
                    15f, familyDescriptions[i]);
            option.setBackground(null);
            option.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams optionParams =
                    new LinearLayout.LayoutParams(host.dp(28),
                            ViewGroup.LayoutParams.MATCH_PARENT);
            familyGroup.addView(option, optionParams);
            familyButtons[i] = option;
        }

        final IconStepSliderView fontSizeControl = new IconStepSliderView(activity);
        fontSizeControl.setIconResource(R.drawable.ic_font_settings);
        fontSizeControl.setRange(FontSettingsStore.MIN_FONT_SIZE,
                FontSettingsStore.MAX_FONT_SIZE, 1);
        fontSizeControl.setValue(Math.round(store.fontSize()));
        fontSizeControl.setOnValueChangeListener(value -> {
            store.setFontSizeValue(value);
            store.save();
            host.applyWithAnchor();
        });
        LinearLayout.LayoutParams fontSizeParams =
                new LinearLayout.LayoutParams(host.dp(54), host.dp(48));
        row.addView(fontSizeControl, fontSizeParams);
        addSpacer(row);

        final IconStepSliderView lineSpacingControl = new IconStepSliderView(activity);
        lineSpacingControl.setIconResource(R.drawable.ic_line_spacing_decrease);
        lineSpacingControl.setContentDescription(
                activity.getString(R.string.font_line_spacing_label));
        lineSpacingControl.setRange(FontSettingsStore.MIN_LINE_SPACING,
                FontSettingsStore.MAX_LINE_SPACING,
                FontSettingsStore.LINE_SPACING_STEP);
        lineSpacingControl.setValue(store.lineSpacingPercent() > 0
                ? store.lineSpacingPercent() : FontSettingsStore.BASE_LINE_SPACING);
        lineSpacingControl.setOnValueChangeListener(value -> {
            store.setLineSpacingValue(value);
            store.save();
            host.applyWithAnchor();
        });
        LinearLayout.LayoutParams lineParams =
                new LinearLayout.LayoutParams(host.dp(54), host.dp(48));
        row.addView(lineSpacingControl, lineParams);
        addSpacer(row);

        final IconStepSliderView marginControl = new IconStepSliderView(activity);
        marginControl.setIconResource(R.drawable.ic_margin_decrease);
        marginControl.setContentDescription(activity.getString(R.string.font_margin_label));
        marginControl.setRange(FontSettingsStore.MIN_PAGE_MARGIN,
                FontSettingsStore.MAX_PAGE_MARGIN, FontSettingsStore.PAGE_MARGIN_STEP);
        marginControl.setValue(store.pageMarginDp() > 0
                ? store.pageMarginDp() : FontSettingsStore.BASE_PAGE_MARGIN);
        marginControl.setOnValueChangeListener(value -> {
            store.setPageMarginValue(value);
            store.save();
            host.applyWithAnchor();
        });
        LinearLayout.LayoutParams marginParams =
                new LinearLayout.LayoutParams(host.dp(54), host.dp(48));
        row.addView(marginControl, marginParams);
        addSpacer(row);

        final View resetButton = new View(activity);
        resetButton.setBackgroundResource(R.drawable.reset_circle_background);
        resetButton.setClickable(true);
        resetButton.setFocusable(true);
        resetButton.setContentDescription(
                activity.getString(R.string.font_settings_reset));
        LinearLayout.LayoutParams resetParams =
                new LinearLayout.LayoutParams(host.dp(28), host.dp(28));
        row.addView(resetButton, resetParams);
        addSpacer(row);

        container.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, host.dp(52)));

        final Runnable updateFontControls = new Runnable() {
            @Override
            public void run() {
                fontSizeControl.setValue(Math.round(store.fontSize()));
                lineSpacingControl.setValue(store.lineSpacingPercent() > 0
                        ? store.lineSpacingPercent() : FontSettingsStore.BASE_LINE_SPACING);
                marginControl.setValue(store.pageMarginDp() > 0
                        ? store.pageMarginDp() : FontSettingsStore.BASE_PAGE_MARGIN);

                int activeFamily = -1;
                for (int i = 0; i < familyValues.length; i++) {
                    if (familyValues[i].equals(store.fontFamily())) activeFamily = i;
                }
                for (int i = 0; i < familyButtons.length; i++) {
                    boolean selected = i == activeFamily;
                    familyButtons[i].setTextColor(host.color(selected
                            ? R.color.surface : R.color.text_secondary));
                    familyButtons[i].setBackgroundResource(selected
                            ? R.drawable.font_family_selected_background : 0);
                }
            }
        };
        for (int i = 0; i < familyButtons.length; i++) {
            final int index = i;
            familyButtons[i].setOnClickListener(v -> {
                String value = familyValues[index];
                if (value.equals(store.fontFamily())) return;
                store.setFontFamily(value);
                store.save();
                host.applyWithAnchor();
                updateFontControls.run();
            });
        }
        updateFontControls.run();
        resetButton.setOnClickListener(v -> new AlertDialog.Builder(activity)
                .setTitle(R.string.font_settings_reset)
                .setMessage(R.string.font_settings_reset_message)
                .setPositiveButton(R.string.font_settings_reset_action,
                        (confirmDialog, which) -> {
                            store.resetDefaults();
                            updateFontControls.run();
                            store.save();
                            host.applyWithAnchor();
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        dialog.setContentView(container);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.25f);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(d -> {
            if (!host.isDestroyed() && !host.isFinishing()) host.showHeader();
        });
        dialog.show();
        ButtonHints.install(dialog);
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
        }
        container.setTranslationY(host.dp(90));
        container.animate()
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private TextView makeTextButton(CharSequence text, Typeface typeface,
                                    float sizeSp, int descriptionRes) {
        TextView button = new TextView(activity);
        button.setText(text);
        button.setTypeface(typeface);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        button.setTextColor(host.color(R.color.text_primary));
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setContentDescription(activity.getString(descriptionRes));
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private void addSpacer(LinearLayout row) {
        View spacer = new View(activity);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
    }
}
