package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

/** Text with a moving light highlight used for "in progress" labels. */
public final class ShimmerTextView extends TextView {
    private final int baseColor;
    private final int highlightColor;
    private final Matrix shaderMatrix = new Matrix();
    private LinearGradient gradient;
    private int gradientWidth;
    private float phase;
    private ValueAnimator animator;

    public ShimmerTextView(Context context) {
        this(context, null);
    }

    public ShimmerTextView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ShimmerTextView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        baseColor = context.getResources().getColor(R.color.text_secondary);
        highlightColor = context.getResources().getColor(R.color.accent);
        setSingleLine(true);
    }

    private void ensureGradient(int width) {
        if (width <= 0) return;
        if (gradient != null && gradientWidth == width) return;
        gradientWidth = width;
        gradient = new LinearGradient(0, 0, width, 0,
                new int[]{baseColor, highlightColor, baseColor, highlightColor, baseColor},
                new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}, Shader.TileMode.CLAMP);
        getPaint().setShader(gradient);
    }

    private void startAnimation() {
        if (animator != null && animator.isRunning()) return;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1400L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> {
            phase = (Float) animation.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void stopAnimation() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(android.graphics.Canvas canvas) {
        int width = getWidth();
        if (width > 0) {
            ensureGradient(width);
            if (gradient != null) {
                float offset = (phase * 2f - 1f) * width;
                shaderMatrix.setTranslate(offset, 0f);
                gradient.setLocalMatrix(shaderMatrix);
                getPaint().setShader(gradient);
            }
        }
        super.onDraw(canvas);
    }
}
