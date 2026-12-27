package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Builds and updates the inline font settings row shown above the document pill. */
final class FontSettingsPanelController {

    interface Host {
        boolean supportsKind();
        void applyWithAnchor();
        int dp(int value);
        int color(int resourceId);
        Typeface monospaceTypeface();
    }

    private final Activity activity;
    private final FontSettingsStore store;
    private final Host host;
    private final LinearLayout panel;

    private boolean attached;
    private boolean open;
    private TextView[] familyButtons;
    private IconStepSliderView fontSizeControl;
    private IconStepSliderView lineSpacingControl;
    private IconStepSliderView marginControl;
    private final String[] familyValues = {"sans", "serif", "monospace"};

    FontSettingsPanelController(Activity activity, FontSettingsStore store,
                                Host host, LinearLayout panel) {
        this.activity = activity;
        this.store = store;
        this.host = host;
        this.panel = panel;
    }

    boolean isOpen() {
        return open;
    }

    int minimumWidth() {
        int controls = host.dp(26) * familyValues.length + host.dp(8)
                + host.dp(54) * 3 + host.dp(26);
        return controls + host.dp(8) * 4;
    }

    void attach() {
        if (attached || panel == null) return;
        attached = true;
        build();
        panel.setVisibility(View.GONE);
    }

    void show() {
        if (panel == null || !host.supportsKind()) return;
        if (!attached) attach();
        updateControls();
        panel.animate().cancel();
        panel.setAlpha(1f);
        panel.setVisibility(View.VISIBLE);
        open = true;
    }

    void hide() {
        if (panel == null) return;
        panel.animate().cancel();
        panel.setAlpha(1f);
        if (panel.getVisibility() != View.GONE) panel.setVisibility(View.GONE);
        open = false;
    }

    private void build() {
        panel.removeAllViews();
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);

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
        int groupPad = host.dp(4);
        familyGroup.setPadding(groupPad, groupPad, groupPad, groupPad);
        LinearLayout.LayoutParams familyGroupParams =
                new LinearLayout.LayoutParams(host.dp(26) * familyValues.length + host.dp(8),
                        host.dp(36));
        addPanelChild(familyGroup, familyGroupParams);
        addSpacer();

        familyButtons = new TextView[familyValues.length];
        for (int i = 0; i < familyValues.length; i++) {
            TextView option = makeTextButton("Aa", familyTypefaces[i],
                    14f, familyDescriptions[i]);
            option.setBackground(null);
            option.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams optionParams =
                    new LinearLayout.LayoutParams(host.dp(26),
                            ViewGroup.LayoutParams.MATCH_PARENT);
            familyGroup.addView(option, optionParams);
            familyButtons[i] = option;
        }

        fontSizeControl = new IconStepSliderView(activity);
        fontSizeControl.setIconResource(R.drawable.ic_font_settings);
        fontSizeControl.setContentDescription(
                activity.getString(R.string.font_size_label));
        fontSizeControl.setRange(FontSettingsStore.MIN_FONT_SIZE,
                FontSettingsStore.MAX_FONT_SIZE, 1);
        fontSizeControl.setValue(Math.round(store.fontSize()));
        fontSizeControl.setOnValueChangeListener(value -> {
            store.setFontSizeValue(value);
            store.save();
            host.applyWithAnchor();
        });
        addPanelChild(fontSizeControl,
                new LinearLayout.LayoutParams(host.dp(54), host.dp(48)));
        addSpacer();

        lineSpacingControl = new IconStepSliderView(activity);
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
        addPanelChild(lineSpacingControl,
                new LinearLayout.LayoutParams(host.dp(54), host.dp(48)));
        addSpacer();

        marginControl = new IconStepSliderView(activity);
        marginControl.setIconResource(R.drawable.ic_margin_decrease);
        marginControl.setContentDescription(
                activity.getString(R.string.font_margin_label));
        marginControl.setRange(FontSettingsStore.MIN_PAGE_MARGIN,
                FontSettingsStore.MAX_PAGE_MARGIN, FontSettingsStore.PAGE_MARGIN_STEP);
        marginControl.setValue(store.pageMarginDp() > 0
                ? store.pageMarginDp() : FontSettingsStore.BASE_PAGE_MARGIN);
        marginControl.setOnValueChangeListener(value -> {
            store.setPageMarginValue(value);
            store.save();
            host.applyWithAnchor();
        });
        addPanelChild(marginControl,
                new LinearLayout.LayoutParams(host.dp(54), host.dp(48)));
        addSpacer();

        final View resetButton = new View(activity);
        resetButton.setBackgroundResource(R.drawable.reset_circle_background);
        resetButton.setClickable(true);
        resetButton.setFocusable(true);
        resetButton.setContentDescription(
                activity.getString(R.string.font_settings_reset));
        addPanelChild(resetButton,
                new LinearLayout.LayoutParams(host.dp(26), host.dp(26)));
        resetButton.setOnClickListener(v -> new AlertDialog.Builder(activity)
                .setTitle(R.string.font_settings_reset)
                .setMessage(R.string.font_settings_reset_message)
                .setPositiveButton(R.string.font_settings_reset_action,
                        (confirmDialog, which) -> {
                            store.resetDefaults();
                            updateControls();
                            store.save();
                            host.applyWithAnchor();
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        for (int i = 0; i < familyButtons.length; i++) {
            final int index = i;
            familyButtons[i].setOnClickListener(v -> {
                String value = familyValues[index];
                if (value.equals(store.fontFamily())) return;
                store.setFontFamily(value);
                store.save();
                host.applyWithAnchor();
                updateControls();
            });
        }
        ButtonHints.install(panel);
    }

    private void addPanelChild(View child, LinearLayout.LayoutParams params) {
        panel.addView(child, params);
    }

    private void addSpacer() {
        View spacer = new View(activity);
        panel.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
    }

    private void updateControls() {
        if (fontSizeControl == null || lineSpacingControl == null
                || marginControl == null || familyButtons == null) {
            return;
        }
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
}
