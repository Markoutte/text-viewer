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

    private static final long HOLD_DELAY_MS = 250L;
    private static final long REPEAT_INTERVAL_MS = 250L;
    private static final float DIRECTION_THRESHOLD = 0.35f;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineDisabledPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint buttonFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint buttonStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private Drawable iconDrawable;
    private float iconSize;

    private int minValue = 9;
    private int maxValue = 32;
    private int step = 1;
    private int value = 15;
    private OnValueChangeListener listener;

    private float density;
    private float buttonSize;
    private float lineHeight;
    private float centerX;
    private float centerY;
    private float maxTravel;
    private float thumbX;

    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean dragging;
    private float downX;
    private float startThumbX;
    private int edgeDirection;
    private ValueAnimator returnAnimator;

    private final Runnable repeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!dragging || edgeDirection == 0) return;
            if (performStep(edgeDirection)) {
                postDelayed(this, REPEAT_INTERVAL_MS);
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
        buttonSize = Math.min(h, w * 2f / 3f);
        lineHeight = Math.max(dp(2f), buttonSize / 4f);
        iconSize = dp(18f);
        centerX = w / 2f;
        centerY = h / 2f;
        maxTravel = Math.max(1f, (w - buttonSize) / 2f);
        if (!dragging) {
            thumbX = centerX;
        } else {
            thumbX = Math.max(centerX - maxTravel, Math.min(centerX + maxTravel, thumbX));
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
        rect.set(0f, lineTop, centerX, lineBottom);
        canvas.drawRoundRect(rect, lineRadius, lineRadius,
                canDecrease ? linePaint : lineDisabledPaint);
        rect.set(centerX, lineTop, getWidth(), lineBottom);
        canvas.drawRoundRect(rect, lineRadius, lineRadius,
                canIncrease ? linePaint : lineDisabledPaint);

        float radius = buttonSize / 2f;
        canvas.drawCircle(thumbX, centerY, radius, buttonFillPaint);
        canvas.drawCircle(thumbX, centerY, radius, buttonStrokePaint);

        if (iconDrawable != null) {
            float halfIcon = iconSize / 2f;
            iconDrawable.setBounds(Math.round(thumbX - halfIcon),
                    Math.round(centerY - halfIcon),
                    Math.round(thumbX + halfIcon),
                    Math.round(centerY + halfIcon));
            iconDrawable.draw(canvas);
        } else {
            Paint.FontMetrics metrics = iconPaint.getFontMetrics();
            float baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
            canvas.drawText("Aa", thumbX, baseline, iconPaint);
        }
    }

    private boolean performStep(int direction) {
        int next = value + direction * step;
        next = Math.max(minValue, Math.min(maxValue, next));
        if (next == value) return false;
        value = next;
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (listener != null) listener.onValueChanged(value);
        invalidate();
        return true;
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
        if (Math.abs(thumbX - centerX) < 0.5f) {
            thumbX = centerX;
            invalidate();
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(thumbX, centerX);
        animator.setDuration(170L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            thumbX = (Float) animation.getAnimatedValue();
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
                float dx = event.getX() - thumbX;
                float dy = event.getY() - centerY;
                float hitRadius = buttonSize / 2f + dp(6f);
                if (dx * dx + dy * dy > hitRadius * hitRadius) {
                    return false;
                }
                activePointerId = event.getPointerId(0);
                dragging = true;
                edgeDirection = 0;
                downX = event.getX();
                startThumbX = thumbX;
                cancelReturnAnimation();
                removeCallbacks(repeatRunnable);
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
                thumbX = startThumbX + (x - downX);
                thumbX = Math.max(centerX - maxTravel,
                        Math.min(centerX + maxTravel, thumbX));
                float displacement = (thumbX - centerX) / maxTravel;
                int direction = 0;
                if (displacement <= -DIRECTION_THRESHOLD) {
                    direction = -1;
                } else if (displacement >= DIRECTION_THRESHOLD) {
                    direction = 1;
                }
                if (direction != edgeDirection) {
                    edgeDirection = direction;
                    removeCallbacks(repeatRunnable);
                    if (direction != 0 && performStep(direction)) {
                        scheduleRepeat();
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!dragging) return false;
                dragging = false;
                edgeDirection = 0;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                removeCallbacks(repeatRunnable);
                invalidate();
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                animateThumbToCenter();
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    performClick();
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
