package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * A compact horizontal step control with a square draggable button.
 *
 * <p>The round button sits in the middle of a rounded line that is about a
 * quarter of the button height. The line protrudes a quarter of the button
 * diameter on each side of the opaque button. Dragging the button left
 * decreases the value and right increases it. Reaching an end changes the
 * value immediately; keeping the button at the end repeats the change after a
 * short delay, and returning to the centre allows another step.</p>
 */
public class IconStepSliderView extends View {

    public interface OnValueChangeListener {
        void onValueChanged(int value);
    }

    public interface OnDragStateListener {
        void onDragStateChanged(boolean dragging);
    }

    public interface OnVerticalActionListener {
        void onVerticalAction();
    }

    private static final long HOLD_DELAY_MS = 250L;
    private static final long REPEAT_INTERVAL_MS = 250L;
    private static final long MIN_REPEAT_INTERVAL_MS = 20L;
    private static final long REPEAT_ACCELERATION_STEP_MS = 30L;
    private static final int ACCELERATE_AFTER_STEPS = 5;
    private static final float DIRECTION_THRESHOLD = 0.35f;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineDisabledPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint buttonFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint buttonStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private Drawable iconDrawable;
    private Drawable verticalActionIconDrawable;
    private float iconSize;

    private int minValue = 9;
    private int maxValue = 32;
    private int step = 1;
    private int value = 15;
    private OnValueChangeListener listener;
    private OnDragStateListener dragStateListener;
    private OnVerticalActionListener verticalActionListener;
    private String label;
    private boolean acceleratingRepeat;
    private int repeatStepCount;

    private float density;
    private float buttonSize;
    private float lineHeight;
    private float centerX;
    private float centerY;
    private float maxTravel;
    private float thumbOffset;
    private boolean vertical;

    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean dragging;
    private boolean verticalActionArmed;
    private float downX;
    private float downY;
    private float startThumbOffset;
    private int edgeDirection;
    private ValueAnimator returnAnimator;

    private final Runnable repeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!dragging || edgeDirection == 0) return;
            if (performStep(edgeDirection)) {
                repeatStepCount++;
                postDelayed(this, nextRepeatDelay());
            }
        }
    };

    public IconStepSliderView(Context context) {
        super(context);
        init();
    }

    public IconStepSliderView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public IconStepSliderView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        density = getResources().getDisplayMetrics().density;

        linePaint.setColor(getResources().getColor(R.color.accent));
        linePaint.setAlpha(255);
        lineDisabledPaint.setColor(0x408A8A8E);

        buttonFillPaint.setColor(getResources().getColor(R.color.surface));
        buttonFillPaint.setStyle(Paint.Style.FILL);

        buttonStrokePaint.setColor(getResources().getColor(R.color.accent));
        buttonStrokePaint.setStyle(Paint.Style.STROKE);
        buttonStrokePaint.setStrokeWidth(dp(1.5f));

        iconPaint.setColor(getResources().getColor(R.color.accent));
        iconPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        iconPaint.setTextAlign(Paint.Align.CENTER);
        iconPaint.setTextSize(sp(14f));

        setFocusable(true);
        setContentDescription(getResources().getString(R.string.font_size_label));
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }

    public void setRange(int min, int max, int step) {
        this.minValue = min;
        this.maxValue = Math.max(min, max);
        this.step = Math.max(1, step);
        setValue(value);
    }

    public int getValue() {
        return value;
    }

    public void setValue(int value) {
        this.value = Math.max(minValue, Math.min(maxValue, value));
        invalidate();
    }

    public void setOnValueChangeListener(OnValueChangeListener listener) {
        this.listener = listener;
    }

    public void setOnDragStateListener(OnDragStateListener listener) {
        this.dragStateListener = listener;
    }

    public void setVerticalActionIcon(int resId, OnVerticalActionListener listener) {
        Drawable drawable = getResources().getDrawable(resId);
        if (drawable != null) {
            drawable = drawable.mutate();
            drawable.setTint(getResources().getColor(R.color.accent));
        }
        verticalActionIconDrawable = drawable;
        verticalActionListener = listener;
        invalidate();
    }

    public void clearVerticalActionIcon() {
        verticalActionIconDrawable = null;
        verticalActionListener = null;
        verticalActionArmed = false;
        invalidate();
    }

    public void setTextLabel(String label) {
        this.label = label;
        invalidate();
    }

    public void setAcceleratingRepeat(boolean accelerating) {
        this.acceleratingRepeat = accelerating;
    }

    public void setVertical(boolean vertical) {
        if (this.vertical == vertical) return;
        boolean wasDragging = dragging;
        this.vertical = vertical;
        dragging = false;
        verticalActionArmed = false;
        edgeDirection = 0;
        repeatStepCount = 0;
        thumbOffset = 0f;
        removeCallbacks(repeatRunnable);
        cancelReturnAnimation();
        if (wasDragging && dragStateListener != null) {
            dragStateListener.onDragStateChanged(false);
        }
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(false);
        }
        invalidate();
    }

    public boolean isVertical() {
        return vertical;
    }

    private float thumbCenterX() {
        return vertical ? centerX : centerX + thumbOffset;
    }

    private float thumbCenterY() {
        return vertical ? centerY + thumbOffset : centerY;
    }

    public boolean isDragging() {
        return dragging;
    }

    public void setIconResource(int resId) {
        Drawable drawable = getResources().getDrawable(resId);
        if (drawable != null) {
            drawable = drawable.mutate();
            drawable.setTint(getResources().getColor(R.color.accent));
        }
        iconDrawable = drawable;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float strokeWidth = buttonStrokePaint.getStrokeWidth();
        float strokeInset = strokeWidth + dp(1f);
        if (vertical) {
            buttonSize = Math.min(Math.max(1f, w - strokeInset), h * 2f / 3f);
        } else {
            buttonSize = Math.min(Math.max(1f, h - strokeInset), w * 2f / 3f);
        }
        lineHeight = Math.max(dp(2f), buttonSize / 4f);
        iconSize = dp(18f);
        centerX = w / 2f;
        centerY = h / 2f;
        // Keep the thumb's stroke and antialiasing fully inside the view
        // bounds when it is dragged to either extreme.
        float outerRadius = buttonSize / 2f + strokeWidth / 2f + dp(1f);
        float availableTravel = vertical
                ? h / 2f - outerRadius
                : w / 2f - outerRadius;
        maxTravel = Math.min(Math.max(0f, buttonSize / 4f),
                Math.max(0f, availableTravel));
        if (!dragging) {
            thumbOffset = 0f;
        } else {
            thumbOffset = Math.max(-maxTravel, Math.min(maxTravel, thumbOffset));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (buttonSize <= 0f) return;

        float lineRadius = lineHeight / 2f;
        float lineTop = centerY - lineHeight / 2f;
        float lineBottom = centerY + lineHeight / 2f;
        boolean canDecrease = value > minValue;
        boolean canIncrease = value < maxValue;
        float lineHalf = buttonSize / 2f + maxTravel;
        if (vertical) {
            rect.set(centerX - lineHeight / 2f, centerY - lineHalf,
                    centerX + lineHeight / 2f, centerY);
            canvas.drawRoundRect(rect, lineRadius, lineRadius,
                    canDecrease ? linePaint : lineDisabledPaint);
            rect.set(centerX - lineHeight / 2f, centerY,
                    centerX + lineHeight / 2f, centerY + lineHalf);
            canvas.drawRoundRect(rect, lineRadius, lineRadius,
                    canIncrease ? linePaint : lineDisabledPaint);
        } else {
            rect.set(centerX - lineHalf, lineTop, centerX, lineBottom);
            canvas.drawRoundRect(rect, lineRadius, lineRadius,
                    canDecrease ? linePaint : lineDisabledPaint);
            rect.set(centerX, lineTop, centerX + lineHalf, lineBottom);
            canvas.drawRoundRect(rect, lineRadius, lineRadius,
                    canIncrease ? linePaint : lineDisabledPaint);
        }

        float centerThumbX = thumbCenterX();
        float centerThumbY = thumbCenterY();
        float radius = buttonSize / 2f;
        canvas.drawCircle(centerThumbX, centerThumbY, radius, buttonFillPaint);
        canvas.drawCircle(centerThumbX, centerThumbY, radius, buttonStrokePaint);

        Drawable activeIcon = verticalActionArmed
                ? verticalActionIconDrawable : iconDrawable;
        if (activeIcon != null) {
            float halfIcon = iconSize / 2f;
            activeIcon.setBounds(Math.round(centerThumbX - halfIcon),
                    Math.round(centerThumbY - halfIcon),
                    Math.round(centerThumbX + halfIcon),
                    Math.round(centerThumbY + halfIcon));
            activeIcon.draw(canvas);
        } else {
            String text = label != null && !label.isEmpty() ? label : "Aa";
            iconPaint.setTextSize(sp(14f));
            float maxTextWidth = Math.max(1f, buttonSize - dp(10f));
            float textWidth = iconPaint.measureText(text);
            if (textWidth > maxTextWidth) {
                float adjusted = Math.max(sp(8f), sp(14f) * maxTextWidth / textWidth);
                iconPaint.setTextSize(adjusted);
            }
            Paint.FontMetrics metrics = iconPaint.getFontMetrics();
            float baseline = centerThumbY - (metrics.ascent + metrics.descent) / 2f;
            canvas.drawText(text, centerThumbX, baseline, iconPaint);
        }
    }

    private boolean performStep(int direction) {
        int next = value + direction * step;
        next = Math.max(minValue, Math.min(maxValue, next));
        if (next == value) return false;
        value = next;
        if (!acceleratingRepeat || repeatStepCount <= ACCELERATE_AFTER_STEPS + 3) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        }
        if (listener != null) listener.onValueChanged(value);
        invalidate();
        return true;
    }

    private long nextRepeatDelay() {
        if (!acceleratingRepeat) return REPEAT_INTERVAL_MS;
        if (repeatStepCount < ACCELERATE_AFTER_STEPS) return REPEAT_INTERVAL_MS;
        long extra = repeatStepCount - (ACCELERATE_AFTER_STEPS - 1);
        return Math.max(MIN_REPEAT_INTERVAL_MS,
                REPEAT_INTERVAL_MS - extra * REPEAT_ACCELERATION_STEP_MS);
    }

    private void scheduleRepeat() {
        removeCallbacks(repeatRunnable);
        postDelayed(repeatRunnable, HOLD_DELAY_MS);
    }

    private void cancelReturnAnimation() {
        if (returnAnimator != null) {
            returnAnimator.cancel();
            returnAnimator = null;
        }
    }

    private void animateThumbToCenter() {
        cancelReturnAnimation();
        if (Math.abs(thumbOffset) < 0.5f) {
            thumbOffset = 0f;
            invalidate();
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(thumbOffset, 0f);
        animator.setDuration(170L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            thumbOffset = (Float) animation.getAnimatedValue();
            invalidate();
        });
        returnAnimator = animator;
        animator.start();
    }

    private int findActivePointer(MotionEvent event) {
        int index = event.findPointerIndex(activePointerId);
        return index < 0 ? -1 : index;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float dx = event.getX() - thumbCenterX();
                float dy = event.getY() - thumbCenterY();
                float hitRadius = buttonSize / 2f + dp(6f);
                if (dx * dx + dy * dy > hitRadius * hitRadius) {
                    return false;
                }
                activePointerId = event.getPointerId(0);
                dragging = true;
                verticalActionArmed = false;
                edgeDirection = 0;
                repeatStepCount = 0;
                downX = event.getX();
                downY = event.getY();
                startThumbOffset = thumbOffset;
                cancelReturnAnimation();
                removeCallbacks(repeatRunnable);
                if (dragStateListener != null) dragStateListener.onDragStateChanged(true);
                invalidate();
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!dragging) return false;
                int index = findActivePointer(event);
                if (index < 0) return true;
                float x = event.getX(index);
                float y = event.getY(index);
                float totalDx = x - downX;
                float totalDy = y - downY;
                float valueDelta = vertical ? totalDy : totalDx;
                float actionDelta = vertical ? -totalDx : -totalDy;
                if (verticalActionListener != null) {
                    float actionThreshold = Math.max(dp(10f), buttonSize * 0.25f);
                    if (verticalActionArmed) {
                        if (actionDelta < actionThreshold * 0.35f) {
                            verticalActionArmed = false;
                            invalidate();
                        }
                        return true;
                    }
                    if (actionDelta >= actionThreshold
                            && actionDelta > Math.abs(valueDelta)) {
                        verticalActionArmed = true;
                        edgeDirection = 0;
                        repeatStepCount = 0;
                        removeCallbacks(repeatRunnable);
                        thumbOffset = 0f;
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        invalidate();
                        return true;
                    }
                    if (actionDelta >= actionThreshold * 0.5f
                            && actionDelta >= Math.abs(valueDelta) * 0.8f) {
                        if (edgeDirection != 0) {
                            edgeDirection = 0;
                            repeatStepCount = 0;
                            removeCallbacks(repeatRunnable);
                        }
                        thumbOffset = 0f;
                        invalidate();
                        return true;
                    }
                }
                thumbOffset = startThumbOffset + valueDelta;
                thumbOffset = Math.max(-maxTravel, Math.min(maxTravel, thumbOffset));
                float displacement = maxTravel > 0f ? thumbOffset / maxTravel : 0f;
                int direction = 0;
                if (displacement <= -DIRECTION_THRESHOLD) {
                    direction = -1;
                } else if (displacement >= DIRECTION_THRESHOLD) {
                    direction = 1;
                }
                if (direction != edgeDirection) {
                    edgeDirection = direction;
                    removeCallbacks(repeatRunnable);
                    repeatStepCount = 0;
                    if (direction != 0) {
                        repeatStepCount = 1;
                        if (performStep(direction)) {
                            scheduleRepeat();
                        }
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!dragging) return false;
                boolean triggerVerticalAction = verticalActionArmed
                        && event.getActionMasked() == MotionEvent.ACTION_UP
                        && verticalActionListener != null;
                dragging = false;
                verticalActionArmed = false;
                edgeDirection = 0;
                repeatStepCount = 0;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                removeCallbacks(repeatRunnable);
                if (dragStateListener != null) dragStateListener.onDragStateChanged(false);
                invalidate();
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                animateThumbToCenter();
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    performClick();
                }
                if (triggerVerticalAction) {
                    verticalActionListener.onVerticalAction();
                }
                return true;
            }
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(repeatRunnable);
        cancelReturnAnimation();
        super.onDetachedFromWindow();
    }
}
