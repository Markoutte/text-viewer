package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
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
    private static final int GESTURE_NONE = 0;
    private static final int GESTURE_HORIZONTAL = 1;
    private static final int GESTURE_UP_ACTION = 2;
    private static final int GESTURE_PROGRESS = 3;
    private static final int GESTURE_IGNORED = 4;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineDisabledPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint buttonFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint buttonStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressCapsulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressCapsuleTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint horizontalActionIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clipPath = new Path();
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
    private boolean verticalActionEnabled;
    private boolean progressArmed;
    private float actionLift;
    private float progressDeflectDistance;
    private float normalDeflectDistance;
    private int progressVerticalTopInset;
    private long repeatScheduledAt;
    private int gestureMode = GESTURE_NONE;
    private boolean progressFlipLocked;
    private ValueAnimator actionLiftAnimator;
    private ValueAnimator returnAnimator;

    private final Runnable repeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!dragging || edgeDirection == 0) return;
            if (performStep(edgeDirection)) {
                repeatStepCount++;
                if (!progressArmed && verticalActionEnabled
                        && ((edgeDirection < 0 && value <= minValue)
                        || (edgeDirection > 0 && value >= maxValue))) {
                    edgeDirection = 0;
                    repeatStepCount = 0;
                    repeatScheduledAt = 0L;
                    animateThumbToCenter();
                    return;
                }
                long delay;
                if (progressArmed) {
                    delay = nextProgressRepeatDelay();
                } else if (verticalActionEnabled) {
                    delay = nextNormalRepeatDelay();
                } else {
                    delay = nextRepeatDelay();
                }
                repeatScheduledAt = SystemClock.uptimeMillis() + delay;
                postDelayed(this, delay);
            } else {
                repeatScheduledAt = 0L;
                if (!progressArmed && verticalActionEnabled) {
                    edgeDirection = 0;
                    repeatStepCount = 0;
                    animateThumbToCenter();
                }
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

        linePaint.setColor(getContext().getColor(R.color.accent));
        linePaint.setAlpha(255);
        lineDisabledPaint.setColor(0x408A8A8E);

        progressTrackPaint.setColor(lineDisabledPaint.getColor());
        progressTrackPaint.setAlpha(Color.alpha(lineDisabledPaint.getColor()));
        progressDotPaint.setColor(getContext().getColor(R.color.accent));
        progressCapsulePaint.setColor(getContext().getColor(R.color.accent));
        progressCapsuleTextPaint.setColor(Color.WHITE);
        progressCapsuleTextPaint.setTextAlign(Paint.Align.CENTER);
        progressCapsuleTextPaint.setTypeface(
                Typeface.create("sans-serif-medium", Typeface.NORMAL));
        progressCapsuleTextPaint.setTextSize(sp(12f));
        horizontalActionIconPaint.setColor(getContext().getColor(R.color.accent));
        horizontalActionIconPaint.setStyle(Paint.Style.STROKE);
        horizontalActionIconPaint.setStrokeCap(Paint.Cap.ROUND);
        horizontalActionIconPaint.setStrokeJoin(Paint.Join.ROUND);
        horizontalActionIconPaint.setStrokeWidth(dp(1.8f));

        buttonFillPaint.setColor(getContext().getColor(R.color.surface));
        buttonFillPaint.setStyle(Paint.Style.FILL);

        buttonStrokePaint.setColor(getContext().getColor(R.color.accent));
        buttonStrokePaint.setStyle(Paint.Style.STROKE);
        buttonStrokePaint.setStrokeWidth(dp(1.5f));

        iconPaint.setColor(getContext().getColor(R.color.accent));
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
        return android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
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
        Drawable drawable = getContext().getDrawable(resId);
        if (drawable != null) {
            drawable = drawable.mutate();
            drawable.setTint(getContext().getColor(R.color.accent));
        }
        verticalActionIconDrawable = drawable;
        verticalActionListener = listener;
        verticalActionEnabled = true;
        invalidate();
    }

    public void setVerticalActionGestureEnabled(boolean enabled) {
        if (verticalActionEnabled == enabled) return;
        verticalActionEnabled = enabled;
        if (!enabled) {
            verticalActionArmed = false;
            progressArmed = false;
            progressFlipLocked = false;
            cancelActionLiftAnimator();
            gestureMode = GESTURE_NONE;
            actionLift = 0f;
            progressDeflectDistance = 0f;
            invalidate();
        }
    }

    public void clearVerticalActionIcon() {
        verticalActionIconDrawable = null;
        verticalActionListener = null;
        verticalActionArmed = false;
        progressArmed = false;
        progressFlipLocked = false;
        cancelActionLiftAnimator();
        actionLift = 0f;
        progressDeflectDistance = 0f;
        invalidate();
    }

    public void setTextLabel(String label) {
        this.label = label;
        invalidate();
    }

    public void setAcceleratingRepeat(boolean accelerating) {
        this.acceleratingRepeat = accelerating;
    }

    public void setProgressVerticalTopInset(int pixels) {
        int next = Math.max(0, pixels);
        if (progressVerticalTopInset == next) return;
        progressVerticalTopInset = next;
        invalidate();
    }

    public void setVertical(boolean vertical) {
        if (this.vertical == vertical) return;
        boolean wasDragging = dragging;
        this.vertical = vertical;
        dragging = false;
        verticalActionArmed = false;
        progressArmed = false;
        progressFlipLocked = false;
        cancelActionLiftAnimator();
        gestureMode = GESTURE_NONE;
        actionLift = 0f;
        progressDeflectDistance = 0f;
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
        Drawable drawable = getContext().getDrawable(resId);
        if (drawable != null) {
            drawable = drawable.mutate();
            drawable.setTint(getContext().getColor(R.color.accent));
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
        boolean canDecrease = value > minValue;
        boolean canIncrease = value < maxValue;
        float lineHalf = buttonSize / 2f + maxTravel;
        float maxLift = maxActionLift();
        float reveal = maxLift > 0f
                ? Math.max(0f, Math.min(1f, actionLift / maxLift)) : 0f;
        boolean progressVisible = progressArmed || actionLift > 0.001f;
        float stripOffset = maxLift > 0f
                ? actionLift * (buttonSize * 2f + buttonSize / 2f - maxLift
                + lineHeight / 2f) / maxLift
                : 0f;
        if (vertical) {
            if (!progressVisible) {
                drawTwoToneVerticalLine(canvas,
                        centerX - lineHeight / 2f, centerX + lineHeight / 2f,
                        centerY - lineHalf, centerY + lineHalf, lineRadius,
                        canDecrease ? linePaint : lineDisabledPaint,
                        canIncrease ? linePaint : lineDisabledPaint, 1f);
            } else {
                drawActionProgressVertical(canvas, lineRadius, lineHalf, reveal,
                        centerX - stripOffset);
            }
        } else if (!progressVisible) {
            drawTwoToneHorizontalLine(canvas, centerX - lineHalf,
                    centerX + lineHalf, lineRadius,
                    canDecrease ? linePaint : lineDisabledPaint,
                    canIncrease ? linePaint : lineDisabledPaint);
        } else {
            // The small strip morphs into the progress line instead of
            // disappearing and appearing elsewhere.
            drawActionProgress(canvas, lineRadius, lineHalf, reveal,
                    centerY - stripOffset);
        }

        float centerThumbX = thumbCenterX() + (vertical ? actionLift : 0f);
        float centerThumbY = thumbCenterY() + (vertical ? 0f : actionLift);
        float radius = buttonSize / 2f;
        canvas.drawCircle(centerThumbX, centerThumbY, radius, buttonFillPaint);
        canvas.drawCircle(centerThumbX, centerThumbY, radius, buttonStrokePaint);

        if (progressFlipLocked) {
            if (vertical) {
                drawUpDownIcon(canvas, centerThumbX, centerThumbY, iconSize);
            } else {
                drawLeftRightIcon(canvas, centerThumbX, centerThumbY, iconSize);
            }
        } else {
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
    }

    private void drawTwoToneHorizontalLine(Canvas canvas, float left, float right,
                                           float lineRadius, Paint leftPaint,
                                           Paint rightPaint) {
        if (right <= left) return;
        float top = centerY - lineHeight / 2f;
        float bottom = centerY + lineHeight / 2f;
        drawTwoToneHorizontalLine(canvas, left, right, top, bottom, lineRadius,
                leftPaint, rightPaint, 1f);
    }

    private void drawTwoToneHorizontalLine(Canvas canvas, float left, float right,
                                           float top, float bottom, float lineRadius,
                                           Paint leftPaint, Paint rightPaint,
                                           float alpha) {
        if (right <= left) return;
        rect.set(left, top, right, bottom);
        if (leftPaint == rightPaint) {
            drawRoundRectAlpha(canvas, rect, lineRadius, lineRadius, leftPaint, alpha);
            return;
        }
        clipPath.reset();
        clipPath.addRoundRect(rect, lineRadius, lineRadius, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clipPath);
        drawRectAlpha(canvas, left, top, centerX, bottom, leftPaint, alpha);
        drawRectAlpha(canvas, centerX, top, right, bottom, rightPaint, alpha);
        canvas.restoreToCount(save);
    }

    private void drawTwoToneVerticalLine(Canvas canvas, float left, float right,
                                         float top, float bottom, float lineRadius,
                                         Paint topPaint, Paint bottomPaint,
                                         float alpha) {
        if (bottom <= top || right <= left) return;
        rect.set(left, top, right, bottom);
        if (topPaint == bottomPaint) {
            drawRoundRectAlpha(canvas, rect, lineRadius, lineRadius, topPaint, alpha);
            return;
        }
        clipPath.reset();
        clipPath.addRoundRect(rect, lineRadius, lineRadius, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clipPath);
        drawRectAlpha(canvas, left, top, right, centerY, topPaint, alpha);
        drawRectAlpha(canvas, left, centerY, right, bottom, bottomPaint, alpha);
        canvas.restoreToCount(save);
    }

    private void drawRoundRectAlpha(Canvas canvas, RectF bounds, float rx, float ry,
                                    Paint paint, float alpha) {
        int oldAlpha = paint.getAlpha();
        int nextAlpha = Math.round(oldAlpha * Math.max(0f, Math.min(1f, alpha)));
        paint.setAlpha(nextAlpha);
        canvas.drawRoundRect(bounds, rx, ry, paint);
        paint.setAlpha(oldAlpha);
    }

    private void drawRectAlpha(Canvas canvas, float left, float top, float right,
                               float bottom, Paint paint, float alpha) {
        if (right <= left || bottom <= top) return;
        int oldAlpha = paint.getAlpha();
        int nextAlpha = Math.round(oldAlpha * Math.max(0f, Math.min(1f, alpha)));
        paint.setAlpha(nextAlpha);
        canvas.drawRect(left, top, right, bottom, paint);
        paint.setAlpha(oldAlpha);
    }

    private void drawActionProgress(Canvas canvas, float lineRadius, float lineHalf,
                                    float reveal, float progressCenterY) {
        float lineTop = progressCenterY - lineHeight / 2f;
        float lineBottom = progressCenterY + lineHeight / 2f;
        float[] extent = progressHorizontalExtent();
        float fullLeft = extent[0];
        float fullRight = extent[1];
        float normalLeft = centerX - lineHalf;
        float normalRight = centerX + lineHalf;
        float left = normalLeft + (fullLeft - normalLeft) * reveal;
        float right = normalRight + (fullRight - normalRight) * reveal;
        if (right - left < 1f) return;
        float baseAlpha = 1f - reveal;
        if (baseAlpha > 0.001f) {
            boolean canDecrease = value > minValue;
            boolean canIncrease = value < maxValue;
            drawTwoToneHorizontalLine(canvas, left, right, lineTop, lineBottom,
                    lineRadius,
                    canDecrease ? linePaint : lineDisabledPaint,
                    canIncrease ? linePaint : lineDisabledPaint, baseAlpha);
        }
        rect.set(left, lineTop, right, lineBottom);
        drawRoundRectAlpha(canvas, rect, lineRadius, lineRadius,
                progressTrackPaint, reveal);
        float progress = maxValue > 0
                ? Math.max(0f, Math.min(1f, value / (float) maxValue)) : 0f;
        float dotX = left + lineRadius + (right - left - 2f * lineRadius) * progress;
        if (dotX > left + 0.5f) {
            int save = canvas.save();
            canvas.clipRect(left, lineTop - 1f, dotX, lineBottom + 1f);
            rect.set(left, lineTop, right, lineBottom);
            drawRoundRectAlpha(canvas, rect, lineRadius, lineRadius, linePaint, reveal);
            canvas.restoreToCount(save);
        }
        float dotRadius = lineRadius * reveal;
        if (dotRadius > 0.25f) {
            int alpha = Math.round(255f * reveal);
            progressDotPaint.setAlpha(alpha);
            canvas.drawCircle(dotX, progressCenterY, dotRadius, progressDotPaint);
            float ringWidth = Math.max(dp(1.0f), lineHeight * 0.22f);
            float innerRadius = dotRadius - ringWidth;
            if (innerRadius > 0.15f) {
                int oldFillAlpha = buttonFillPaint.getAlpha();
                buttonFillPaint.setAlpha(alpha);
                canvas.drawCircle(dotX, progressCenterY, innerRadius, buttonFillPaint);
                buttonFillPaint.setAlpha(oldFillAlpha);
            }
            progressDotPaint.setAlpha(255);
        }
        drawProgressCapsule(canvas, dotX, progressCenterY, reveal);
    }

    private void drawActionProgressVertical(Canvas canvas, float lineRadius,
                                            float lineHalf, float reveal,
                                            float progressCenterX) {
        float lineLeft = progressCenterX - lineHeight / 2f;
        float lineRight = progressCenterX + lineHeight / 2f;
        float[] extent = progressVerticalExtent();
        float fullTop = extent[0];
        float fullBottom = extent[1];
        float normalTop = centerY - lineHalf;
        float normalBottom = centerY + lineHalf;
        float top = normalTop + (fullTop - normalTop) * reveal;
        float bottom = normalBottom + (fullBottom - normalBottom) * reveal;
        if (bottom - top < 1f) return;
        float baseAlpha = 1f - reveal;
        if (baseAlpha > 0.001f) {
            boolean canDecrease = value > minValue;
            boolean canIncrease = value < maxValue;
            drawTwoToneVerticalLine(canvas, lineLeft, lineRight, top, bottom,
                    lineRadius,
                    canDecrease ? linePaint : lineDisabledPaint,
                    canIncrease ? linePaint : lineDisabledPaint, baseAlpha);
        }
        rect.set(lineLeft, top, lineRight, bottom);
        drawRoundRectAlpha(canvas, rect, lineRadius, lineRadius,
                progressTrackPaint, reveal);
        float progress = maxValue > 0
                ? Math.max(0f, Math.min(1f, value / (float) maxValue)) : 0f;
        float dotY = top + lineRadius + (bottom - top - 2f * lineRadius) * progress;
        if (dotY > top + 0.5f) {
            int save = canvas.save();
            canvas.clipRect(lineLeft - 1f, top, lineRight + 1f, dotY);
            rect.set(lineLeft, top, lineRight, bottom);
            drawRoundRectAlpha(canvas, rect, lineRadius, lineRadius, linePaint, reveal);
            canvas.restoreToCount(save);
        }
        float dotRadius = lineRadius * reveal;
        if (dotRadius > 0.25f) {
            int alpha = Math.round(255f * reveal);
            progressDotPaint.setAlpha(alpha);
            canvas.drawCircle(progressCenterX, dotY, dotRadius, progressDotPaint);
            float ringWidth = Math.max(dp(1.0f), lineHeight * 0.22f);
            float innerRadius = dotRadius - ringWidth;
            if (innerRadius > 0.15f) {
                int oldFillAlpha = buttonFillPaint.getAlpha();
                buttonFillPaint.setAlpha(alpha);
                canvas.drawCircle(progressCenterX, dotY, innerRadius, buttonFillPaint);
                buttonFillPaint.setAlpha(oldFillAlpha);
            }
            progressDotPaint.setAlpha(255);
        }
        drawProgressCapsuleVertical(canvas, progressCenterX, dotY, reveal);
    }

    private void drawUpDownIcon(Canvas canvas, float cx, float cy, float size) {
        float half = size * 0.40f;
        float offset = size * 0.20f;
        float head = size * 0.22f;
        float xUp = cx - offset;
        float xDown = cx + offset;
        float top = cy - half;
        float bottom = cy + half;
        canvas.drawLine(xUp, bottom, xUp, top, horizontalActionIconPaint);
        canvas.drawLine(xUp, top, xUp + head, top + head,
                horizontalActionIconPaint);
        canvas.drawLine(xUp, top, xUp - head, top + head,
                horizontalActionIconPaint);
        canvas.drawLine(xDown, top, xDown, bottom, horizontalActionIconPaint);
        canvas.drawLine(xDown, bottom, xDown + head, bottom - head,
                horizontalActionIconPaint);
        canvas.drawLine(xDown, bottom, xDown - head, bottom - head,
                horizontalActionIconPaint);
    }

    private void drawProgressCapsuleVertical(Canvas canvas, float progressCenterX,
                                             float dotY, float reveal) {
        if (reveal <= 0.01f || maxValue <= 0) return;
        int page = Math.max(0, Math.min(maxValue, value));
        String text = page + "/" + maxValue;
        float pad = dp(9f);
        float capsuleHeight = dp(24f);
        float capsuleWidth = progressCapsuleTextPaint.measureText(text) + pad * 2f;
        float[] extent = progressVerticalExtent();
        float minCy = extent[0] + capsuleHeight / 2f + dp(2f);
        float maxCy = extent[1] - capsuleHeight / 2f - dp(2f);
        float capsuleCy = maxCy >= minCy
                ? Math.max(minCy, Math.min(maxCy, dotY)) : dotY;
        float capsuleRight = progressCenterX - lineHeight / 2f - dp(6f);
        float capsuleLeft = capsuleRight - capsuleWidth;
        int alpha = Math.round(255f * reveal);
        progressCapsulePaint.setAlpha(alpha);
        rect.set(capsuleLeft, capsuleCy - capsuleHeight / 2f,
                capsuleRight, capsuleCy + capsuleHeight / 2f);
        canvas.drawRoundRect(rect, capsuleHeight / 2f, capsuleHeight / 2f,
                progressCapsulePaint);
        progressCapsuleTextPaint.setAlpha(alpha);
        Paint.FontMetrics metrics = progressCapsuleTextPaint.getFontMetrics();
        float baseline = capsuleCy - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(text, capsuleLeft + capsuleWidth / 2f, baseline,
                progressCapsuleTextPaint);
        progressCapsulePaint.setAlpha(255);
        progressCapsuleTextPaint.setAlpha(255);
    }

    private void drawLeftRightIcon(Canvas canvas, float cx, float cy, float size) {
        float half = size * 0.42f;
        float gap = size * 0.08f;
        float head = size * 0.24f;
        float leftTip = cx - half;
        float leftTail = cx - gap;
        float rightTip = cx + half;
        float rightTail = cx + gap;
        canvas.drawLine(leftTail, cy, leftTip, cy, horizontalActionIconPaint);
        canvas.drawLine(leftTip, cy, leftTip + head, cy - head,
                horizontalActionIconPaint);
        canvas.drawLine(leftTip, cy, leftTip + head, cy + head,
                horizontalActionIconPaint);
        canvas.drawLine(rightTail, cy, rightTip, cy, horizontalActionIconPaint);
        canvas.drawLine(rightTip, cy, rightTip - head, cy - head,
                horizontalActionIconPaint);
        canvas.drawLine(rightTip, cy, rightTip - head, cy + head,
                horizontalActionIconPaint);
    }

    private void drawProgressCapsule(Canvas canvas, float dotX, float progressCenterY,
                                     float reveal) {
        if (reveal <= 0.01f || maxValue <= 0) return;
        int page = Math.max(0, Math.min(maxValue, value));
        String text = page + "/" + maxValue;
        float pad = dp(9f);
        float capsuleHeight = dp(24f);
        float capsuleWidth = progressCapsuleTextPaint.measureText(text) + pad * 2f;
        float[] extent = progressHorizontalExtent();
        float minCx = extent[0] + capsuleWidth / 2f + dp(2f);
        float maxCx = extent[1] - capsuleWidth / 2f - dp(2f);
        float capsuleCx = maxCx >= minCx
                ? Math.max(minCx, Math.min(maxCx, dotX)) : dotX;
        float capsuleBottom = progressCenterY - lineHeight / 2f - dp(6f);
        float capsuleTop = capsuleBottom - capsuleHeight;
        int alpha = Math.round(255f * reveal);
        progressCapsulePaint.setAlpha(alpha);
        rect.set(capsuleCx - capsuleWidth / 2f, capsuleTop,
                capsuleCx + capsuleWidth / 2f, capsuleBottom);
        canvas.drawRoundRect(rect, capsuleHeight / 2f, capsuleHeight / 2f,
                progressCapsulePaint);
        progressCapsuleTextPaint.setAlpha(alpha);
        Paint.FontMetrics metrics = progressCapsuleTextPaint.getFontMetrics();
        float baseline = capsuleTop + capsuleHeight / 2f
                - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(text, capsuleCx, baseline, progressCapsuleTextPaint);
        progressCapsulePaint.setAlpha(255);
        progressCapsuleTextPaint.setAlpha(255);
    }

    private float[] fullWidthBounds() {
        View root = getRootView();
        if (root == null) return new float[]{0f, getWidth()};
        int[] rootLocation = new int[2];
        int[] ownLocation = new int[2];
        root.getLocationInWindow(rootLocation);
        getLocationInWindow(ownLocation);
        float left = rootLocation[0] - ownLocation[0];
        float right = rootLocation[0] + root.getWidth() - ownLocation[0];
        if (right - left < getWidth()) return new float[]{0f, getWidth()};
        return new float[]{left, right};
    }

    private float[] fullHeightBounds() {
        View root = getRootView();
        if (root == null) return new float[]{0f, getHeight()};
        int[] rootLocation = new int[2];
        int[] ownLocation = new int[2];
        root.getLocationInWindow(rootLocation);
        getLocationInWindow(ownLocation);
        float top = rootLocation[1] - ownLocation[1];
        float bottom = rootLocation[1] + root.getHeight() - ownLocation[1];
        if (bottom - top < getHeight()) return new float[]{0f, getHeight()};
        return new float[]{top, bottom};
    }

    private float[] progressVerticalExtent() {
        float[] bounds = fullHeightBounds();
        float margin = dp(18f);
        float top = bounds[0] + progressVerticalTopInset + margin;
        float bottom = bounds[1] - margin;
        if (bottom - top < getHeight() * 0.5f) {
            top = bounds[0] + progressVerticalTopInset;
            bottom = bounds[1];
        }
        return new float[]{top, bottom};
    }

    private float[] progressVerticalTravel() {
        float[] extent = progressVerticalExtent();
        float radius = buttonSize / 2f;
        float minCenter = extent[0] + radius;
        float maxCenter = extent[1] - radius;
        if (maxCenter < minCenter) {
            minCenter = extent[0];
            maxCenter = extent[1];
        }
        return new float[]{minCenter - centerY, maxCenter - centerY};
    }

    private float maxActionLift() {
        float radius = buttonSize / 2f;
        View root = getRootView();
        if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0) {
            return radius;
        }
        int[] rootLocation = new int[2];
        int[] ownLocation = new int[2];
        root.getLocationInWindow(rootLocation);
        getLocationInWindow(ownLocation);
        float margin = dp(6f);
        float available;
        if (vertical) {
            float rightEdge = rootLocation[0] + root.getWidth() - margin;
            float restRight = ownLocation[0] + centerX + radius;
            available = rightEdge - restRight;
        } else {
            float bottomEdge = rootLocation[1] + root.getHeight() - margin;
            float restBottom = ownLocation[1] + centerY + radius;
            available = bottomEdge - restBottom;
        }
        if (available <= 0f) return 0f;
        return Math.min(radius, available);
    }

    private float[] progressHorizontalExtent() {
        float[] bounds = fullWidthBounds();
        float margin = dp(18f);
        float left = bounds[0] + margin;
        float right = bounds[1] - margin;
        if (right - left < getWidth() * 0.5f) {
            left = bounds[0];
            right = bounds[1];
        }
        return new float[]{left, right};
    }

    private float[] progressHorizontalTravel() {
        float[] extent = progressHorizontalExtent();
        float radius = buttonSize / 2f;
        float minCenter = extent[0] + radius;
        float maxCenter = extent[1] - radius;
        if (maxCenter < minCenter) {
            minCenter = extent[0];
            maxCenter = extent[1];
        }
        return new float[]{minCenter - centerX, maxCenter - centerX};
    }

    private long nextProgressRepeatDelay() {
        float radius = Math.max(1f, buttonSize / 2f);
        float extra = Math.max(0f, progressDeflectDistance - radius);
        float span = Math.max(1f, buttonSize);
        float fraction = Math.max(0f, Math.min(1f, extra / span));
        return Math.round(420f - 360f * fraction);
    }

    private void scheduleProgressRepeat() {
        removeCallbacks(repeatRunnable);
        long delay = nextProgressRepeatDelay();
        repeatScheduledAt = SystemClock.uptimeMillis() + delay;
        postDelayed(repeatRunnable, delay);
    }

    private long nextNormalRepeatDelay() {
        float threshold = Math.max(1f, maxTravel);
        float extra = Math.max(0f, normalDeflectDistance - threshold);
        float span = Math.max(1f, buttonSize * 0.75f);
        float fraction = Math.max(0f, Math.min(1f, extra / span));
        return Math.round(420f - 360f * fraction);
    }

    private void scheduleNormalRepeat() {
        removeCallbacks(repeatRunnable);
        long delay = nextNormalRepeatDelay();
        repeatScheduledAt = SystemClock.uptimeMillis() + delay;
        postDelayed(repeatRunnable, delay);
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
        repeatScheduledAt = SystemClock.uptimeMillis() + HOLD_DELAY_MS;
        postDelayed(repeatRunnable, HOLD_DELAY_MS);
    }

    private void cancelReturnAnimation() {
        if (returnAnimator != null) {
            returnAnimator.cancel();
            returnAnimator = null;
        }
    }

    private void cancelActionLiftAnimator() {
        if (actionLiftAnimator != null) {
            actionLiftAnimator.cancel();
            actionLiftAnimator = null;
        }
    }

    private void animateActionLiftToMax() {
        float target = maxActionLift();
        if (actionLift >= target - 0.5f) {
            actionLift = target;
            invalidate();
            return;
        }
        cancelActionLiftAnimator();
        actionLiftAnimator = ValueAnimator.ofFloat(actionLift, target);
        actionLiftAnimator.setDuration(170L);
        actionLiftAnimator.setInterpolator(new DecelerateInterpolator());
        actionLiftAnimator.addUpdateListener(animation -> {
            if (!dragging || !progressArmed || !progressFlipLocked) return;
            actionLift = (Float) animation.getAnimatedValue();
            invalidate();
        });
        actionLiftAnimator.start();
    }

    private void animateThumbToCenter() {
        cancelReturnAnimation();
        final float startOffset = thumbOffset;
        final float startLift = actionLift;
        if (Math.abs(startOffset) < 0.5f && Math.abs(startLift) < 0.5f) {
            thumbOffset = 0f;
            actionLift = 0f;
            invalidate();
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(1f, 0f);
        animator.setDuration(170L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            float fraction = (Float) animation.getAnimatedValue();
            thumbOffset = startOffset * fraction;
            actionLift = startLift * fraction;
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
                progressArmed = false;
                progressFlipLocked = false;
                cancelActionLiftAnimator();
                gestureMode = GESTURE_NONE;
                actionLift = 0f;
                progressDeflectDistance = 0f;
                normalDeflectDistance = 0f;
                progressDotPaint.setAlpha(255);
                edgeDirection = 0;
                repeatStepCount = 0;
                downX = event.getX();
                downY = event.getY();
                startThumbOffset = thumbOffset;
                cancelReturnAnimation();
                removeCallbacks(repeatRunnable);
                repeatScheduledAt = 0L;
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
                float valueMotion = vertical ? totalDy : totalDx;
                float actionMotion = vertical ? totalDx : totalDy;
                float actionThreshold = Math.max(dp(10f), buttonSize * 0.25f);
                boolean progressAvailable = verticalActionEnabled
                        || verticalActionListener != null;

                // Lock to one axis after the first movement so perpendicular
                // drift cannot trigger the wrong action.
                if (gestureMode == GESTURE_NONE) {
                    float decisionSlop = Math.max(dp(4f), actionThreshold * 0.5f);
                    if (Math.max(Math.abs(valueMotion), Math.abs(actionMotion))
                            >= decisionSlop) {
                        if (Math.abs(valueMotion) > Math.abs(actionMotion)) {
                            gestureMode = GESTURE_HORIZONTAL;
                        } else if (actionMotion > 0f) {
                            gestureMode = progressAvailable
                                    ? GESTURE_PROGRESS : GESTURE_HORIZONTAL;
                        } else {
                            gestureMode = verticalActionListener != null
                                    ? GESTURE_UP_ACTION : GESTURE_IGNORED;
                        }
                    }
                }

                if (gestureMode == GESTURE_IGNORED) {
                    thumbOffset = 0f;
                    actionLift = 0f;
                    progressArmed = false;
                    invalidate();
                    return true;
                }

                if (gestureMode == GESTURE_UP_ACTION) {
                    float upDelta = -actionMotion;
                    float contentsThreshold = Math.max(dp(10f), buttonSize);
                    if (verticalActionArmed) {
                        if (upDelta < contentsThreshold) {
                            verticalActionArmed = false;
                            invalidate();
                        }
                        return true;
                    }
                    if (upDelta >= contentsThreshold) {
                        verticalActionArmed = true;
                        edgeDirection = 0;
                        repeatStepCount = 0;
                        removeCallbacks(repeatRunnable);
                        thumbOffset = 0f;
                        actionLift = 0f;
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        invalidate();
                    } else {
                        thumbOffset = 0f;
                        actionLift = 0f;
                    }
                    return true;
                }

                if (gestureMode == GESTURE_PROGRESS) {
                    float downDelta = actionMotion;
                    if (!progressArmed) {
                        if (downDelta >= actionThreshold) {
                            progressArmed = true;
                            progressFlipLocked = false;
                            edgeDirection = 0;
                            repeatStepCount = 0;
                            removeCallbacks(repeatRunnable);
                            thumbOffset = 0f;
                            progressDeflectDistance = 0f;
                            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        } else {
                            thumbOffset = 0f;
                            actionLift = 0f;
                            invalidate();
                            return true;
                        }
                    }
                    if (!progressFlipLocked
                            && downDelta < actionThreshold * 0.35f) {
                        progressArmed = false;
                        actionLift = 0f;
                        progressDeflectDistance = 0f;
                        thumbOffset = 0f;
                        edgeDirection = 0;
                        repeatStepCount = 0;
                        removeCallbacks(repeatRunnable);
                        invalidate();
                        return true;
                    }
                    if (!progressFlipLocked) {
                        actionLift = Math.max(0f, Math.min(maxActionLift(),
                                downDelta - actionThreshold));
                    }
                    float deflection = valueMotion;
                    progressDeflectDistance = Math.abs(deflection);
                    float[] travel = vertical
                            ? progressVerticalTravel() : progressHorizontalTravel();
                    thumbOffset = Math.max(travel[0],
                            Math.min(travel[1], deflection));
                    float radius = Math.max(1f, buttonSize / 2f);
                    int direction = 0;
                    if (deflection <= -radius) {
                        direction = -1;
                    } else if (deflection >= radius) {
                        direction = 1;
                    }
                    if (direction != edgeDirection) {
                        edgeDirection = direction;
                        removeCallbacks(repeatRunnable);
                        repeatStepCount = 0;
                        if (direction != 0) {
                            if (!progressFlipLocked) {
                                progressFlipLocked = true;
                                animateActionLiftToMax();
                            }
                            repeatStepCount = 1;
                            performStep(direction);
                            scheduleProgressRepeat();
                        } else if (!progressFlipLocked) {
                            actionLift = Math.max(0f, Math.min(maxActionLift(),
                                    downDelta - actionThreshold));
                        }
                    }
                    invalidate();
                    return true;
                }

                float rawOffset = startThumbOffset + valueMotion;
                boolean blockedNegative = value <= minValue && rawOffset < 0f;
                boolean blockedPositive = value >= maxValue && rawOffset > 0f;
                if (blockedNegative || blockedPositive) {
                    edgeDirection = 0;
                    repeatStepCount = 0;
                    removeCallbacks(repeatRunnable);
                    repeatScheduledAt = 0L;
                    if (returnAnimator == null || !returnAnimator.isRunning()) {
                        animateThumbToCenter();
                    }
                    normalDeflectDistance = 0f;
                    invalidate();
                    return true;
                }
                if (returnAnimator != null && returnAnimator.isRunning()) {
                    cancelReturnAnimation();
                }
                thumbOffset = Math.max(-maxTravel, Math.min(maxTravel, rawOffset));
                normalDeflectDistance = Math.abs(rawOffset);
                int direction = 0;
                if (verticalActionEnabled) {
                    if (maxTravel > 0f && rawOffset <= -maxTravel) {
                        direction = -1;
                    } else if (maxTravel > 0f && rawOffset >= maxTravel) {
                        direction = 1;
                    }
                } else {
                    float displacement = maxTravel > 0f ? thumbOffset / maxTravel : 0f;
                    if (displacement <= -DIRECTION_THRESHOLD) {
                        direction = -1;
                    } else if (displacement >= DIRECTION_THRESHOLD) {
                        direction = 1;
                    }
                }
                if (direction != edgeDirection) {
                    edgeDirection = direction;
                    removeCallbacks(repeatRunnable);
                    repeatStepCount = 0;
                    if (direction != 0) {
                        repeatStepCount = 1;
                        if (performStep(direction)) {
                            if (verticalActionEnabled) {
                                if ((direction < 0 && value <= minValue)
                                        || (direction > 0 && value >= maxValue)) {
                                    edgeDirection = 0;
                                    repeatStepCount = 0;
                                    repeatScheduledAt = 0L;
                                    animateThumbToCenter();
                                } else {
                                    scheduleNormalRepeat();
                                }
                            } else {
                                scheduleRepeat();
                            }
                        }
                    }
                } else if (direction != 0 && verticalActionEnabled) {
                    // Keep the repeat speed responsive to the current finger
                    // distance without postponing an already scheduled step.
                    long now = SystemClock.uptimeMillis();
                    long delay = nextNormalRepeatDelay();
                    if (repeatScheduledAt == 0L || now + delay < repeatScheduledAt) {
                        scheduleNormalRepeat();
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
                progressArmed = false;
                progressFlipLocked = false;
                cancelActionLiftAnimator();
                gestureMode = GESTURE_NONE;
                progressDeflectDistance = 0f;
                normalDeflectDistance = 0f;
                edgeDirection = 0;
                repeatStepCount = 0;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                removeCallbacks(repeatRunnable);
                repeatScheduledAt = 0L;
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
        cancelActionLiftAnimator();
        super.onDetachedFromWindow();
    }
}
