package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

import java.text.DateFormatSymbols;
import java.util.Calendar;
import java.util.Locale;

/** Five-column non-cyclic date/time drum in YYYY.MM.DD HH:MM format. */
final class DrumDateTimePicker extends View {
    private static final int COLUMN_COUNT = 5;
    private static final int DASH_INDEX = 0;
    private static final float[] COLUMN_WEIGHTS = {1.45f, 1.25f, 1f, 1f, 1f};
    private final String[][] columns = new String[COLUMN_COUNT][];
    private final int[] selected = new int[COLUMN_COUNT];
    private final float[] positions = new float[COLUMN_COUNT];
    private final Paint centerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint separatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bandRect = new RectF();
    private final float density;
    private final float scaledDensity;
    private final float rowHeight;
    private final int touchSlop;

    private int activeColumn = -1;
    private int dragFeedbackIndex = -1;
    private boolean dateOnly;
    private float dragStartY;
    private float dragStartPosition;
    private float downX;
    private float downY;
    private boolean moved;
    private final ValueAnimator[] snapAnimators = new ValueAnimator[COLUMN_COUNT];
    private VelocityTracker velocityTracker;
    private OverScroller flingScroller;
    private int flingColumn = -1;
    private final Runnable flingRunnable = new Runnable() {
        @Override
        public void run() {
            if (flingColumn < 0 || flingScroller == null) return;
            if (flingScroller.computeScrollOffset()) {
                int column = flingColumn;
                float position = flingScroller.getCurrY() / rowHeight;
                int max = maxForColumn(column);
                positions[column] = Math.max(0f, Math.min(max, position));
                updateSelectedFromPosition(column);
                invalidate();
                postOnAnimation(this);
            } else {
                int column = flingColumn;
                flingColumn = -1;
                int max = maxForColumn(column);
                int target = Math.max(0, Math.min(max, Math.round(positions[column])));
                selected[column] = target;
                if (column == 0 || column == 1) rebuildDayColumn(true);
                syncOtherTimeColumn(column, target);
                animateColumnTo(column, target);
            }
        }
    };

    DrumDateTimePicker(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        rowHeight = 44f * density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        int primary = context.getResources().getColor(R.color.text_primary);
        int secondary = context.getResources().getColor(R.color.text_secondary);
        centerPaint.setColor(primary);
        centerPaint.setTextAlign(Paint.Align.CENTER);
        centerPaint.setTextSize(19f * scaledDensity);
        centerPaint.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        sidePaint.setColor(secondary);
        sidePaint.setTextAlign(Paint.Align.CENTER);
        sidePaint.setTextSize(19f * scaledDensity);
        separatorPaint.setColor(secondary);
        separatorPaint.setTextAlign(Paint.Align.CENTER);
        separatorPaint.setTextSize(19f * scaledDensity);
        separatorPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        bandPaint.setColor(context.getResources().getColor(R.color.code_bg));
        bandPaint.setStyle(Paint.Style.FILL);
        setFocusable(true);
        setClickable(true);

        columns[0] = new String[100];
        for (int i = 0; i < 100; i++) {
            columns[0][i] = String.format(Locale.US, "%04d", 2000 + i);
        }
        DateFormatSymbols symbols = DateFormatSymbols.getInstance(Locale.getDefault());
        String[] shortMonths = symbols.getShortMonths();
        columns[1] = new String[12];
        for (int i = 0; i < 12; i++) {
            String month = i < shortMonths.length ? shortMonths[i] : null;
            if (month == null || month.trim().isEmpty()) month = format2(i + 1);
            columns[1][i] = month.replace(".", "").trim();
        }
        columns[3] = timeValues(24);
        columns[4] = timeValues(60);

        Calendar now = Calendar.getInstance();
        selected[0] = Math.max(0, Math.min(99, now.get(Calendar.YEAR) - 2000));
        selected[1] = now.get(Calendar.MONTH);
        selected[2] = now.get(Calendar.DAY_OF_MONTH) - 1;
        selected[3] = DASH_INDEX;
        selected[4] = DASH_INDEX;
        rebuildDayColumn(false);
        for (int i = 0; i < COLUMN_COUNT; i++) positions[i] = selected[i];
    }

    private static String format2(int value) {
        return String.format(Locale.US, "%02d", value);
    }

    /** Values run from "--" at the bottom through 00, 01..max upwards. */
    private static String[] timeValues(int max) {
        String[] result = new String[max + 1];
        result[0] = "--";
        result[1] = "00";
        for (int i = 1; i < max; i++) result[i + 1] = format2(i);
        return result;
    }

    void setDateOnly(boolean value) {
        if (dateOnly == value) return;
        dateOnly = value;
        cancelSnap();
        cancelFling();
        activeColumn = -1;
        dragFeedbackIndex = -1;
        requestLayout();
        invalidate();
    }

    private int visibleColumnCount() {
        return dateOnly ? 3 : COLUMN_COUNT;
    }

    void setDateTime(int year, int month, int day, boolean hasTime, int hour, int minute) {
        cancelSnap();
        cancelFling();
        activeColumn = -1;
        selected[0] = Math.max(0, Math.min(99, year - 2000));
        selected[1] = Math.max(0, Math.min(11, month - 1));
        updateDayValues();
        selected[2] = Math.max(0, Math.min(columns[2].length - 1, day - 1));
        if (hasTime) {
            selected[3] = indexOfTimeValue(columns[3], hour);
            selected[4] = indexOfTimeValue(columns[4], minute);
            if (selected[3] == DASH_INDEX) selected[3] = indexOfTimeValue(columns[3], 0);
            if (selected[4] == DASH_INDEX) selected[4] = indexOfTimeValue(columns[4], 0);
        } else {
            selected[3] = DASH_INDEX;
            selected[4] = DASH_INDEX;
        }
        for (int i = 0; i < COLUMN_COUNT; i++) positions[i] = selected[i];
        invalidate();
    }

    void setToday() {
        cancelFling();
        activeColumn = -1;
        Calendar now = Calendar.getInstance();
        int year = Math.max(0, Math.min(99, now.get(Calendar.YEAR) - 2000));
        int month = Math.max(0, Math.min(11, now.get(Calendar.MONTH)));
        selected[0] = year;
        selected[1] = month;
        updateDayValues();
        int max = dayLimit();
        int day = Math.max(0, Math.min(max, now.get(Calendar.DAY_OF_MONTH) - 1));
        selected[2] = day;
        animateColumnTo(0, year);
        animateColumnTo(1, month);
        if (positions[2] > max + 0.01f) positions[2] = max + 1f;
        animateColumnTo(2, day);
        invalidate();
    }

    private int indexOfTimeValue(String[] values, int number) {
        String target = format2(Math.max(0, number));
        for (int i = 0; i < values.length; i++) {
            if (target.equals(values[i])) return i;
        }
        return DASH_INDEX;
    }

    int getYear() {
        return 2000 + selected[0];
    }

    int getMonth() {
        return selected[1] + 1;
    }

    int getDay() {
        return selected[2] + 1;
    }

    int getHour() {
        return parseTimeValue(columns[3], selected[3]);
    }

    int getMinute() {
        return parseTimeValue(columns[4], selected[4]);
    }

    boolean hasTime() {
        return !"--".equals(columns[3][selected[3]])
                && !"--".equals(columns[4][selected[4]]);
    }

    private static int parseTimeValue(String[] values, int index) {
        try {
            return Integer.parseInt(values[index]);
        } catch (Exception ignored) {
            return 0;
        }
    }

    private void cancelSnap() {
        for (int i = 0; i < COLUMN_COUNT; i++) cancelColumnSnap(i);
    }

    private void cancelColumnSnap(int column) {
        if (snapAnimators[column] != null) {
            snapAnimators[column].cancel();
            snapAnimators[column] = null;
        }
    }

    private void cancelFling() {
        flingColumn = -1;
        if (flingScroller != null) {
            flingScroller.forceFinished(true);
            flingScroller = null;
        }
    }

    private void updateSelectedFromPosition(int column) {
        int max = maxForColumn(column);
        int index = Math.max(0, Math.min(max, Math.round(positions[column])));
        if (selected[column] != index) {
            selected[column] = index;
            performSelectionHaptic();
            if (column == 0 || column == 1) rebuildDayColumn(true);
            else if (column == 3 || column == 4) syncOtherTimeColumn(column, index);
        }
    }

    private void performSelectionHaptic() {
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    private int daysInCurrentMonth() {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.YEAR, 2000 + selected[0]);
        calendar.set(Calendar.MONTH, selected[1]);
        calendar.set(Calendar.DAY_OF_MONTH, 1);
        return calendar.getActualMaximum(Calendar.DAY_OF_MONTH);
    }

    private int dayLimit() {
        return Math.max(0, columns[2].length - 1);
    }

    private int maxForColumn(int column) {
        if (column == 2) return dayLimit();
        return columns[column].length - 1;
    }

    private void updateDayValues() {
        int days = Math.max(1, daysInCurrentMonth());
        String[] values = new String[days];
        for (int i = 0; i < days; i++) values[i] = format2(i + 1);
        columns[2] = values;
    }

    private void rebuildDayColumn(boolean animate) {
        updateDayValues();
        int max = dayLimit();
        int target = Math.max(0, Math.min(max, selected[2]));
        boolean changed = target != selected[2];
        selected[2] = target;
        if (animate) {
            if (Math.abs(positions[2] - target) < 0.01f) return;
            if (positions[2] > max + 0.01f) positions[2] = max + 1f;
            animateColumnTo(2, target);
        } else {
            positions[2] = target;
        }
    }

    private void syncOtherTimeColumn(int column, int targetIndex) {
        if (column != 3 && column != 4) return;
        int otherColumn = column == 3 ? 4 : 3;
        if (targetIndex == DASH_INDEX) {
            // Both time fields become "--" together.
            animateColumnSelection(otherColumn, DASH_INDEX);
            return;
        }
        // If the other field is still "--", make it numeric too, whenever this field
        // ended up on any numeric value (including after interrupted scrolling).
        if (selected[otherColumn] != DASH_INDEX) return;
        if (column == 3) {
            animateColumnSelection(4, indexOfTimeValue(columns[4], 0));
        } else {
            animateColumnSelection(3, indexOfTimeValue(columns[3], 12));
        }
    }

    private void animateColumnSelection(int column, int target) {
        if (selected[column] == target && Math.abs(positions[column] - target) < 0.01f) {
            return;
        }
        selected[column] = target;
        animateColumnTo(column, target);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredWidth = Math.round((dateOnly ? 230f : 280f) * density);
        int desiredHeight = Math.round(rowHeight * 3f);
        setMeasuredDimension(
                resolveSize(desiredWidth, widthMeasureSpec),
                resolveSize(desiredHeight, heightMeasureSpec));
    }

    private float contentLeft() {
        return getPaddingLeft() + 4f * density;
    }

    private float contentWidth() {
        return Math.max(1f, getWidth() - getPaddingLeft() - getPaddingRight() - 8f * density);
    }

    private float totalWeight() {
        float total = 0f;
        int count = visibleColumnCount();
        for (int i = 0; i < count; i++) total += COLUMN_WEIGHTS[i];
        return total;
    }

    private float columnLeft(float contentLeft, float width, int column) {
        float unit = width / totalWeight();
        float offset = 0f;
        for (int i = 0; i < column; i++) offset += COLUMN_WEIGHTS[i] * unit;
        return contentLeft + offset;
    }

    private float columnCenter(float contentLeft, float width, int column) {
        float unit = width / totalWeight();
        return columnLeft(contentLeft, width, column) + COLUMN_WEIGHTS[column] * unit / 2f;
    }

    private float boundaryX(float contentLeft, float width, int boundaryIndex) {
        float unit = width / totalWeight();
        float offset = 0f;
        for (int i = 0; i <= boundaryIndex; i++) offset += COLUMN_WEIGHTS[i] * unit;
        return contentLeft + offset;
    }

    private int columnAt(float x) {
        float left = contentLeft();
        float width = contentWidth();
        if (x < left - 12f * density || x > left + width + 12f * density) return -1;
        int count = visibleColumnCount();
        for (int i = 0; i < count; i++) {
            float start = columnLeft(left, width, i);
            float unit = width / totalWeight();
            float end = start + COLUMN_WEIGHTS[i] * unit;
            if (x >= start && x <= end) return i;
        }
        return x < left ? 0 : count - 1;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                cancelSnap();
                cancelFling();
                int column = columnAt(event.getX());
                if (column < 0) return false;
                activeColumn = column;
                dragFeedbackIndex = Math.max(0, Math.min(maxForColumn(column),
                        Math.round(positions[column])));
                dragStartY = event.getY();
                dragStartPosition = positions[column];
                downX = event.getX();
                downY = event.getY();
                moved = false;
                if (velocityTracker != null) velocityTracker.recycle();
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(event);
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (activeColumn < 0) return false;
                if (velocityTracker != null) velocityTracker.addMovement(event);
                if (Math.abs(event.getX() - downX) > touchSlop
                        || Math.abs(event.getY() - downY) > touchSlop) {
                    moved = true;
                }
                // Higher rows contain the next values, so dragging down advances values.
                float delta = event.getY() - dragStartY;
                float position = dragStartPosition + delta / rowHeight;
                int max = maxForColumn(activeColumn);
                positions[activeColumn] = Math.max(0f, Math.min(max, position));
                int feedbackIndex = Math.max(0, Math.min(max,
                        Math.round(positions[activeColumn])));
                if (feedbackIndex != dragFeedbackIndex) {
                    dragFeedbackIndex = feedbackIndex;
                    performSelectionHaptic();
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (activeColumn < 0) return false;
                int column = activeColumn;
                activeColumn = -1;
                dragFeedbackIndex = -1;
                float velocityY = 0f;
                if (velocityTracker != null) {
                    velocityTracker.addMovement(event);
                    velocityTracker.computeCurrentVelocity(1000);
                    velocityY = velocityTracker.getYVelocity();
                    velocityTracker.recycle();
                    velocityTracker = null;
                }
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    positions[column] = selected[column];
                    invalidate();
                    return true;
                }
                int max = maxForColumn(column);
                int target = Math.max(0, Math.min(max, Math.round(positions[column])));
                selected[column] = target;
                if (column == 0 || column == 1) rebuildDayColumn(true);
                if (Math.abs(velocityY) > 1f) {
                    startFling(column, velocityY);
                } else {
                    syncOtherTimeColumn(column, target);
                    animateColumnTo(column, target);
                }
                return true;
            }
            default:
                return super.onTouchEvent(event);
        }
    }

    private void startFling(final int column, float velocityY) {
        cancelColumnSnap(column);
        cancelFling();
        int max = maxForColumn(column);
        if (max <= 0) {
            animateColumnTo(column, 0);
            return;
        }
        int startPx = Math.round(positions[column] * rowHeight);
        int maxPx = Math.round(max * rowHeight);
        // Finger moving down (positive velocityY) advances to the values shown above.
        int velocityPx = Math.round(velocityY);
        if (Math.abs(velocityPx) < Math.round(180f * density)) {
            int target = Math.max(0, Math.min(max, Math.round(positions[column])));
            selected[column] = target;
            if (column == 0 || column == 1) rebuildDayColumn(true);
            syncOtherTimeColumn(column, target);
            animateColumnTo(column, target);
            return;
        }
        flingScroller = new OverScroller(getContext());
        flingScroller.fling(0, startPx, 0, velocityPx, 0, 0, 0, maxPx);
        flingColumn = column;
        postOnAnimation(flingRunnable);
    }

    private void animateColumnTo(final int column, final int target) {
        if (snapAnimators[column] != null) {
            snapAnimators[column].cancel();
            snapAnimators[column] = null;
        }
        float from = positions[column];
        if (Math.abs(from - target) < 0.01f) {
            positions[column] = target;
            invalidate();
            return;
        }
        final ValueAnimator animator = ValueAnimator.ofFloat(from, target);
        animator.setDuration(180L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            if (activeColumn == column) return;
            positions[column] = (Float) animation.getAnimatedValue();
            invalidate();
        });
        snapAnimators[column] = animator;
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelSnap();
        cancelFling();
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        float left = contentLeft();
        float contentWidth = contentWidth();
        float centerY = height / 2f;

        bandRect.set(left, centerY - rowHeight / 2f,
                left + contentWidth, centerY + rowHeight / 2f);
        canvas.drawRoundRect(bandRect, 12f * density, 12f * density, bandPaint);

        centerPaint.setTextSize(19f * scaledDensity);
        sidePaint.setTextSize(19f * scaledDensity);
        int visibleColumns = visibleColumnCount();
        for (int column = 0; column < visibleColumns; column++) {
            float x = columnCenter(left, contentWidth, column);
            String[] values = columns[column];
            float position = positions[column];
            int from = Math.max(0, (int) Math.floor(position) - 2);
            int to = Math.min(values.length - 1, (int) Math.ceil(position) + 2);
            for (int i = from; i <= to; i++) {
                float distance = Math.abs(i - position);
                if (distance > 1.45f) continue;
                // Larger indices are above the selected row.
                float y = centerY + (position - i) * rowHeight;
                Paint paint;
                int alpha;
                if (distance < 0.5f) {
                    paint = centerPaint;
                    alpha = 255;
                } else {
                    paint = sidePaint;
                    alpha = (int) (175f * Math.max(0.35f, 1f - distance * 0.5f));
                }
                if (column == 0) {
                    drawYear(canvas, values[i], x, y, paint, alpha);
                } else {
                    CanvasText.draw(canvas, values[i], x, y, paint, alpha);
                }
            }
        }

        String[] separators = dateOnly
                ? new String[]{".", "."}
                : new String[]{".", ".", " ", ":"};
        for (int i = 0; i < separators.length; i++) {
            if (separators[i].trim().isEmpty()) continue;
            float x = boundaryX(left, contentWidth, i);
            CanvasText.draw(canvas, separators[i], x, centerY, separatorPaint, 255);
        }
    }

    private void drawYear(Canvas canvas, String text, float x, float centerY,
                          Paint paint, int alpha) {
        if (text == null || text.length() != 4) {
            CanvasText.draw(canvas, text, x, centerY, paint, alpha);
            return;
        }
        String prefix = text.substring(0, 2);
        String suffix = text.substring(2);
        Paint.Align oldAlign = paint.getTextAlign();
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setAlpha(alpha);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
        float prefixWidth = paint.measureText(prefix);
        float suffixWidth = paint.measureText(suffix);
        float startX = x - (prefixWidth + suffixWidth) / 2f;
        paint.setAlpha(Math.round(alpha * 0.3f));
        canvas.drawText(prefix, startX, baseline, paint);
        paint.setAlpha(alpha);
        canvas.drawText(suffix, startX + prefixWidth, baseline, paint);
        paint.setTextAlign(oldAlign);
    }

    private static final class CanvasText {
        static void draw(Canvas canvas, String text, float x, float centerY,
                         Paint paint, int alpha) {
            paint.setAlpha(alpha);
            Paint.FontMetrics metrics = paint.getFontMetrics();
            float baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
            canvas.drawText(text, x, baseline, paint);
        }
    }
}
