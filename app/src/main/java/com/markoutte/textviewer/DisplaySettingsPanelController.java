package com.markoutte.textviewer;

import android.app.Activity;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;

/** Builds the text display toggles shown above the document pill. */
final class DisplaySettingsPanelController {

    interface Host {
        boolean isOptionVisible(int actionId);
        boolean isOptionChecked(int actionId);
        void toggleOption(int actionId);
        int dp(int value);
        int color(int resourceId);
    }

    private static final int[] ACTIONS = {
            R.id.action_wrap, R.id.action_whitespace,
            R.id.action_line_numbers, R.id.action_syntax
    };
    private static final int[] ICONS = {
            R.drawable.ic_wrap_text, R.drawable.ic_pilcrow,
            R.drawable.ic_format_numbered_list, R.drawable.ic_format_code
    };
    private static final int[] DESCRIPTIONS = {
            R.string.menu_wrap, R.string.menu_whitespace,
            R.string.menu_line_numbers, R.string.menu_syntax
    };

    private final Activity activity;
    private final Host host;
    private final LinearLayout panel;
    private boolean attached;
    private boolean open;
    private final ImageButton[] buttons = new ImageButton[ACTIONS.length];
    private final View[] spacers = new View[ACTIONS.length - 1];

    DisplaySettingsPanelController(Activity activity, Host host, LinearLayout panel) {
        this.activity = activity;
        this.host = host;
        this.panel = panel;
    }

    boolean isOpen() {
        return open;
    }

    int minimumWidth() {
        int visible = 0;
        for (int action : ACTIONS) {
            if (host.isOptionVisible(action)) visible++;
        }
        if (visible <= 0) return 0;
        return visible * host.dp(44) + (visible - 1) * host.dp(8);
    }

    void attach() {
        if (attached || panel == null) return;
        attached = true;
        build();
        panel.setVisibility(View.GONE);
    }

    void show() {
        if (panel == null) return;
        if (!attached) attach();
        updateControls();
        panel.setAlpha(1f);
        panel.setVisibility(View.VISIBLE);
        open = true;
    }

    void hide() {
        if (panel == null) return;
        panel.setAlpha(1f);
        if (panel.getVisibility() != View.GONE) panel.setVisibility(View.GONE);
        open = false;
    }

    void updateControls() {
        if (buttons[0] == null) return;
        for (int i = 0; i < buttons.length; i++) {
            ImageButton button = buttons[i];
            boolean visible = host.isOptionVisible(ACTIONS[i]);
            button.setVisibility(visible ? View.VISIBLE : View.GONE);
            button.setColorFilter(host.color(host.isOptionChecked(ACTIONS[i])
                    ? R.color.accent : R.color.icon_inactive));
            button.setEnabled(true);
            button.setAlpha(1f);
        }
        for (int i = 0; i < spacers.length; i++) {
            boolean show = buttons[i].getVisibility() == View.VISIBLE
                    && buttons[i + 1].getVisibility() == View.VISIBLE;
            spacers[i].setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }

    private void build() {
        panel.removeAllViews();
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        TypedValue ripple = new TypedValue();
        boolean hasRipple = activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0;
        for (int i = 0; i < ACTIONS.length; i++) {
            if (i > 0) {
                View spacer = new View(activity);
                panel.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
                spacers[i - 1] = spacer;
            }
            final int action = ACTIONS[i];
            ImageButton button = new ImageButton(activity);
            button.setLayoutParams(new LinearLayout.LayoutParams(host.dp(44), host.dp(44)));
            if (hasRipple) button.setBackgroundResource(ripple.resourceId);
            button.setImageResource(ICONS[i]);
            int padding = host.dp(10);
            button.setPadding(padding, padding, padding, padding);
            button.setContentDescription(activity.getString(DESCRIPTIONS[i]));
            button.setClickable(true);
            button.setFocusable(true);
            button.setOnClickListener(v -> host.toggleOption(action));
            panel.addView(button);
            buttons[i] = button;
        }
        ButtonHints.install(panel);
    }
}
