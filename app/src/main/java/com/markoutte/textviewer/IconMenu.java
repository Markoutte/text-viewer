package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Alert-dialog list menu with icons and optional selected check marks. */
final class IconMenu {

    static final class Item {
        final CharSequence label;
        final int iconRes;
        final int colorRes;
        final Runnable action;

        Item(CharSequence label, int iconRes, int colorRes, Runnable action) {
            this.label = label;
            this.iconRes = iconRes;
            this.colorRes = colorRes;
            this.action = action;
        }
    }

    private IconMenu() {
    }

    static void showActions(Activity activity, CharSequence title, List<Item> actions) {
        show(activity, title, actions, false, -1, false);
    }

    static void showActionsWithCancel(Activity activity, CharSequence title,
                                      List<Item> actions) {
        show(activity, title, actions, true, -1, false);
    }

    static void showChoices(Activity activity, CharSequence title,
                            List<Item> choices, int checkedIndex) {
        show(activity, title, choices, true, checkedIndex, true);
    }

    private static void show(final Activity activity, CharSequence title,
                             final List<Item> actions, boolean showCancel,
                             final int checkedIndex, final boolean showCheck) {
        if (activity == null || actions == null || actions.isEmpty()) return;
        final Item[] items = actions.toArray(new Item[0]);
        BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return items.length;
            }

            @Override
            public Object getItem(int position) {
                return items[position];
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                Item item = items[position];
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(activity, 52));
                row.setPadding(dp(activity, 20), dp(activity, 12),
                        dp(activity, 20), dp(activity, 12));
                TypedValue ripple = new TypedValue();
                if (activity.getTheme().resolveAttribute(
                        android.R.attr.selectableItemBackground, ripple, true)) {
                    row.setBackgroundResource(ripple.resourceId);
                }
                ImageView icon = new ImageView(activity);
                icon.setImageResource(item.iconRes);
                icon.setColorFilter(color(activity, item.colorRes));
                row.addView(icon, new LinearLayout.LayoutParams(
                        dp(activity, 22), dp(activity, 22)));
                TextView label = new TextView(activity);
                label.setText(item.label);
                label.setTextColor(color(activity,
                        item.colorRes == R.color.danger
                                ? R.color.danger : R.color.text_primary));
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
                LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                labelParams.leftMargin = dp(activity, 16);
                row.addView(label, labelParams);
                if (showCheck) {
                    ImageView check = new ImageView(activity);
                    check.setImageResource(R.drawable.ic_canvas_done);
                    check.setColorFilter(color(activity, R.color.accent));
                    check.setVisibility(position == checkedIndex
                            ? View.VISIBLE : View.INVISIBLE);
                    LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(
                            dp(activity, 20), dp(activity, 20));
                    checkParams.leftMargin = dp(activity, 12);
                    row.addView(check, checkParams);
                }
                return row;
            }
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        if (title != null && title.length() > 0) builder.setTitle(title);
        builder.setAdapter(adapter, (dialog, which) -> {
            dialog.dismiss();
            items[which].action.run();
        });
        if (showCancel) builder.setNegativeButton(android.R.string.cancel, null);
        builder.show();
    }

    private static int color(Activity activity, int resId) {
        return activity.getResources().getColor(resId);
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
