package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.StyleSpan;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

/** Floating loading indicator that expands into a full-screen processing panel. */
public class ProcessingProgressView extends View {

    public static final class Task {
        final String label;
        final int current;
        final int total;

        public Task(String label, int current, int total) {
            this.label = label == null ? "" : label;
            this.current = Math.max(0, current);
            this.total = Math.max(0, total);
        }
    }

    private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint taskPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final Rect outlineRect = new Rect();

    private final float density;
    private final float collapsedSize;
    private final float rightMargin;
    private final float bottomMargin;
    private final float padding;
    private final float contentTop;
    private final String title;
    private final String reason;
    private final int collapsedColor;
    private final int expandedColor;

    private final List<Task> tasks = new ArrayList<>();
    private final List<StaticLayout> taskLayouts = new ArrayList<>();
    private StaticLayout reasonLayout;
    private int layoutWidth = -1;
    private int layoutVersion = -1;
    private int contentVersion;

    private float expansion;
    private boolean expanded;
    private boolean pressed;
    private ValueAnimator expansionAnimator;

    public ProcessingProgressView(Context context) {
        this(context, null);
    }

    public ProcessingProgressView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ProcessingProgressView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        collapsedSize = dp(52f);
        rightMargin = dp(16f);
        bottomMargin = dp(16f);
        padding = dp(28f);
        contentTop = dp(34f);
        title = context.getString(R.string.processing);
        reason = context.getString(R.string.processing_reason);

        int baseGray = getResources().getColor(R.color.text_secondary);
        collapsedColor = Color.argb(238, Color.red(baseGray),
                Color.green(baseGray), Color.blue(baseGray));
        expandedColor = Color.argb(255,
                Math.round(Color.red(baseGray) * 0.62f),
                Math.round(Color.green(baseGray) * 0.62f),
                Math.round(Color.blue(baseGray) * 0.62f));

        backgroundPaint.setColor(collapsedColor);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(dp(3f));
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(Color.WHITE);
        trackPaint.setAlpha(70);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(dp(3f));
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(Color.WHITE);

        titlePaint.setColor(Color.WHITE);
        titlePaint.setTextSize(sp(21f));
        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        bodyPaint.setColor(Color.WHITE);
        bodyPaint.setTextSize(sp(15f));
        bodyPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        taskPaint.setColor(Color.WHITE);
        taskPaint.setTextSize(sp(16f));
        taskPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        setClickable(true);
        setFocusable(true);
        setElevation(dp(8f));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                if (getWidth() <= 0 || getHeight() <= 0) return;
                outlineRect.set(Math.round(currentLeft()), Math.round(currentTop()),
                        Math.round(currentRight()), Math.round(currentBottom()));
                if (outlineRect.right <= outlineRect.left
                        || outlineRect.bottom <= outlineRect.top) {
                    return;
                }
                outline.setRoundRect(outlineRect, currentRadius());
            }
        });
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
    }

    private static float lerp(float from, float to, float fraction) {
        return from + (to - from) * fraction;
    }

    private static int blendColor(int from, int to, float fraction) {
        return Color.argb(
                Math.round(lerp(Color.alpha(from), Color.alpha(to), fraction)),
                Math.round(lerp(Color.red(from), Color.red(to), fraction)),
                Math.round(lerp(Color.green(from), Color.green(to), fraction)),
                Math.round(lerp(Color.blue(from), Color.blue(to), fraction)));
    }

    private float collapsedLeft() {
        return getWidth() - rightMargin - collapsedSize;
    }

    private float collapsedRight() {
        return getWidth() - rightMargin;
    }

    private float collapsedTop() {
        return getHeight() - bottomMargin - collapsedSize;
    }

    private float collapsedBottom() {
        return getHeight() - bottomMargin;
    }

    private float currentLeft() {
        return lerp(collapsedLeft(), 0f, expansion);
    }

    private float currentRight() {
        return lerp(collapsedRight(), getWidth(), expansion);
    }

    private float currentTop() {
        return lerp(collapsedTop(), 0f, expansion);
    }

    private float currentBottom() {
        return lerp(collapsedBottom(), getHeight(), expansion);
    }

    private float currentRadius() {
        return collapsedSize / 2f * (1f - expansion);
    }

    public void setTasks(List<Task> nextTasks) {
        tasks.clear();
        if (nextTasks != null) tasks.addAll(nextTasks);
        contentVersion++;
        invalidate();
    }

    public void showIndicator() {
        cancelAnimator();
        expanded = false;
        expansion = 0f;
        pressed = false;
        if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
        invalidateOutline();
        invalidate();
    }

    public void hideIndicator() {
        cancelAnimator();
        expanded = false;
        expansion = 0f;
        pressed = false;
        if (getVisibility() != GONE) setVisibility(GONE);
    }

    private void cancelAnimator() {
        if (expansionAnimator != null) {
            expansionAnimator.cancel();
            expansionAnimator = null;
        }
    }

    private void toggleExpanded() {
        expanded = !expanded;
        final float target = expanded ? 1f : 0f;
        cancelAnimator();
        expansionAnimator = ValueAnimator.ofFloat(expansion, target);
        expansionAnimator.setDuration(expanded ? 320L : 240L);
        expansionAnimator.setInterpolator(new DecelerateInterpolator());
        expansionAnimator.addUpdateListener(animation -> {
            expansion = (float) animation.getAnimatedValue();
            invalidateOutline();
            invalidate();
        });
        expansionAnimator.start();
    }

    @Override
    public boolean performClick() {
        super.performClick();
        toggleExpanded();
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || getVisibility() != VISIBLE) return false;
        float x = event.getX();
        float y = event.getY();
        boolean inside = x >= currentLeft() && x <= currentRight()
                && y >= currentTop() && y <= currentBottom();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!inside) return false;
                pressed = true;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pressed) return true;
                break;
            case MotionEvent.ACTION_UP:
                if (pressed) {
                    pressed = false;
                    invalidate();
                    if (inside) performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (pressed) {
                    pressed = false;
                    invalidate();
                    return true;
                }
                break;
            default:
                break;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutWidth = -1;
        invalidateOutline();
    }

    private StaticLayout buildLayout(CharSequence text, TextPaint paint, int width,
                                     float extraSpacing) {
        return new StaticLayout(text, paint, Math.max(1, width),
                Layout.Alignment.ALIGN_NORMAL, 1f, extraSpacing, false);
    }

    private void ensureContentLayouts(int width) {
        int availableWidth = Math.max(1, Math.round(width - padding * 2f));
        if (reasonLayout != null && layoutWidth == availableWidth
                && layoutVersion == contentVersion) {
            return;
        }
        layoutWidth = availableWidth;
        layoutVersion = contentVersion;
        reasonLayout = buildLayout(reason, bodyPaint, availableWidth, dp(4f));
        taskLayouts.clear();
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            SpannableStringBuilder text = new SpannableStringBuilder();
            text.append("\u2022  ");
            text.append(task.label);
            int progressStart = text.length();
            if (task.total == 100) {
                int percent = Math.max(0, Math.min(100, task.current));
                text.append(" (").append(String.valueOf(percent)).append("%)");
            } else if (task.total == 1) {
                boolean done = task.current >= task.total;
                text.append(" ").append(done ? "\u2713" : "\u00d7");
            } else {
                text.append(" (").append(String.valueOf(task.current)).append('/')
                        .append(String.valueOf(task.total)).append(')');
            }
            text.setSpan(new StyleSpan(Typeface.BOLD), progressStart, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            taskLayouts.add(buildLayout(text, taskPaint, availableWidth, dp(3f)));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        float left = currentLeft();
        float top = currentTop();
        float right = currentRight();
        float bottom = currentBottom();
        float radius = currentRadius();

        int background = blendColor(collapsedColor, expandedColor, expansion);
        if (pressed) {
            background = Color.argb(255, Color.red(background),
                    Color.green(background), Color.blue(background));
        }
        backgroundPaint.setColor(background);
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, backgroundPaint);

        float ringRadius = dp(12.5f);
        float spinnerX = lerp(width - rightMargin - collapsedSize / 2f,
                padding + ringRadius, expansion);
        float spinnerY = lerp(height - bottomMargin - collapsedSize / 2f,
                contentTop + dp(16f), expansion);
        arcRect.set(spinnerX - ringRadius, spinnerY - ringRadius,
                spinnerX + ringRadius, spinnerY + ringRadius);
        canvas.drawCircle(spinnerX, spinnerY, ringRadius, trackPaint);
        float rotation = (android.view.animation.AnimationUtils.currentAnimationTimeMillis()
                % 1150L) / 1150f * 360f;
        canvas.drawArc(arcRect, rotation - 90f, 255f, false, arcPaint);

        float contentAlpha = (expansion - 0.30f) / 0.50f;
        if (contentAlpha > 0.01f) {
            if (contentAlpha > 1f) contentAlpha = 1f;
            ensureContentLayouts(width);
            int save = canvas.saveLayerAlpha(0f, 0f, width, height,
                    Math.round(contentAlpha * 255f));

            float headerCenterY = contentTop + dp(16f);
            Paint.FontMetrics titleMetrics = titlePaint.getFontMetrics();
            float titleBaseline = headerCenterY
                    - (titleMetrics.ascent + titleMetrics.descent) / 2f;
            float titleX = padding + ringRadius * 2f + dp(14f);
            canvas.drawText(title, titleX, titleBaseline, titlePaint);

            float y = contentTop + dp(62f);
            int translated = canvas.save();
            canvas.translate(padding, y);
            reasonLayout.draw(canvas);
            canvas.restoreToCount(translated);
            y += reasonLayout.getHeight() + dp(22f);

            for (int i = 0; i < taskLayouts.size(); i++) {
                StaticLayout layout = taskLayouts.get(i);
                translated = canvas.save();
                canvas.translate(padding, y);
                layout.draw(canvas);
                canvas.restoreToCount(translated);
                y += layout.getHeight() + dp(12f);
            }
            canvas.restoreToCount(save);
        }

        if (isShown()) postInvalidateOnAnimation();
    }
}
