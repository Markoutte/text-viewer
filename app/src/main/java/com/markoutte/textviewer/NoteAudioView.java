package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Waveform card for a voice note in the notes list. */
final class NoteAudioView extends View {

    interface Listener {
        void onTogglePlay(CommentAudio audio, NoteAudioView view);
        void onSeek(CommentAudio audio, float fraction, NoteAudioView view);
        void onTranscribe(CommentAudio audio, NoteAudioView view);
        void onTranscribeLongPress(CommentAudio audio, NoteAudioView view);
        void onLongPress(CommentAudio audio, NoteAudioView view);
    }

    private final CommentAudio audio;
    private final Listener listener;
    private final float density;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint buttonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private float[] waveform;
    private final Drawable transcribeIcon;
    private final int foregroundColor;
    private final int accentColor;
    private ValueAnimator shimmerAnimator;
    private float shimmerPhase;
    private Shader shimmerShader;
    private final Matrix shimmerMatrix = new Matrix();
    private int shimmerWidth;
    private final int touchSlop;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean transcribing;
    private float progress;
    private boolean playing;
    private float downX;
    private float downY;
    private boolean moved;
    private boolean longPressed;
    private boolean longPressTranscribe;
    private final Runnable longPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (moved || longPressed) return;
            longPressed = true;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            if (listener == null) return;
            if (longPressTranscribe) {
                listener.onTranscribeLongPress(audio, NoteAudioView.this);
            } else {
                listener.onLongPress(audio, NoteAudioView.this);
            }
        }
    };

    NoteAudioView(Context context, CommentAudio audio, Listener listener) {
        super(context);
        this.audio = audio;
        this.listener = listener;
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        setClickable(true);
        setFocusable(false);
        boolean dark = ThemeUtil.isNight(context);
        int foreground = dark ? Color.WHITE : Color.parseColor("#1C1C1E");
        int iconColor = dark ? Color.parseColor("#121212") : Color.WHITE;
        fillPaint.setColor(context.getColor(R.color.surface));
        fillPaint.setStyle(Paint.Style.FILL);
        progressPaint.setColor((foreground & 0x00FFFFFF) | ((dark ? 0x33 : 0x22) << 24));
        progressPaint.setStyle(Paint.Style.FILL);
        borderPaint.setColor(foreground);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(dp(1.5f));
        wavePaint.setColor(foreground);
        wavePaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(foreground);
        textPaint.setTextSize(sp(12f));
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        buttonPaint.setColor(foreground);
        buttonPaint.setStyle(Paint.Style.FILL);
        iconPaint.setColor(iconColor);
        iconPaint.setStyle(Paint.Style.FILL);
        foregroundColor = foreground;
        accentColor = context.getColor(R.color.accent);
        Drawable icon = context.getDrawable(R.drawable.ic_transcribe);
        transcribeIcon = icon == null ? null : icon.mutate();
        if (transcribeIcon != null) transcribeIcon.setTint(foregroundColor);
        waveform = parseWaveform(audio);
    }

    void setTranscribing(boolean value) {
        if (transcribing == value) return;
        transcribing = value;
        if (transcribing) {
            startShimmer();
        } else {
            stopShimmer();
        }
        invalidate();
    }

    private void startShimmer() {
        if (shimmerAnimator == null) {
            shimmerAnimator = ValueAnimator.ofFloat(0f, 1f);
            shimmerAnimator.setDuration(1300L);
            shimmerAnimator.setRepeatCount(ValueAnimator.INFINITE);
            shimmerAnimator.setInterpolator(new LinearInterpolator());
            shimmerAnimator.addUpdateListener(animation -> {
                shimmerPhase = (Float) animation.getAnimatedValue();
                invalidate();
            });
        }
        if (!shimmerAnimator.isStarted()) shimmerAnimator.start();
    }

    private void stopShimmer() {
        if (shimmerAnimator != null) {
            shimmerAnimator.cancel();
            shimmerAnimator = null;
        }
        shimmerPhase = 0f;
        shimmerShader = null;
        shimmerWidth = 0;
        wavePaint.setShader(null);
        textPaint.setShader(null);
        buttonPaint.setShader(null);
        iconPaint.setShader(null);
        if (transcribeIcon != null) transcribeIcon.setTint(foregroundColor);
    }

    private static int blendColor(int from, int to, float fraction) {
        float f = Math.max(0f, Math.min(1f, fraction));
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * f);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * f);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f);
        return Color.argb(a, r, g, b);
    }

    private Shader shimmerShader(int width) {
        if (shimmerShader == null || shimmerWidth != width) {
            int highlight = blendColor(accentColor, Color.WHITE, 0.35f);
            int[] colors = {foregroundColor, accentColor, highlight, accentColor, foregroundColor};
            float[] positions = {0f, 0.32f, 0.5f, 0.68f, 1f};
            shimmerShader = new LinearGradient(0f, 0f, Math.max(1, width * 2),
                    0f, colors, positions, Shader.TileMode.CLAMP);
            shimmerWidth = width;
        }
        shimmerMatrix.reset();
        shimmerMatrix.setTranslate(-width + shimmerPhase * width * 2f, 0f);
        shimmerShader.setLocalMatrix(shimmerMatrix);
        return shimmerShader;
    }

    private int shimmerColorAt(float x, float width) {
        float center = shimmerPhase * width * 2f;
        float halfBand = Math.max(1f, width * 0.24f);
        float amount = Math.max(0f, 1f - Math.abs(x - center) / halfBand);
        int target = blendColor(accentColor, Color.WHITE, 0.35f * amount);
        return blendColor(foregroundColor, target, amount);
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
    }

    private static float[] parseWaveform(CommentAudio audio) {
        return parseWaveformString(audio == null ? null : audio.waveform);
    }

    private static float[] parseWaveformString(String raw) {
        java.util.List<Float> values = new java.util.ArrayList<>();
        if (raw != null && !raw.trim().isEmpty()) {
            String[] parts = raw.split(",");
            for (String part : parts) {
                try {
                    float value = Float.parseFloat(part.trim());
                    values.add(Math.max(0.08f, Math.min(1f, value / 100f)));
                } catch (Exception ignored) {
                    // Skip malformed sample.
                }
            }
        }
        if (values.size() < 4) {
            values.clear();
            for (int i = 0; i < 32; i++) values.add(0.12f);
        }
        float[] result = new float[values.size()];
        for (int i = 0; i < result.length; i++) result[i] = values.get(i);
        return result;
    }

    void setWaveform(String raw) {
        float[] parsed = parseWaveformString(raw);
        if (parsed.length < 4) return;
        waveform = parsed;
        invalidate();
    }

    void setPlaybackState(boolean playingNow, float progressFraction) {
        boolean changed = playing != playingNow
                || Math.abs(progress - progressFraction) > 0.002f;
        playing = playingNow;
        progress = Math.max(0f, Math.min(1f, progressFraction));
        if (changed) invalidate();
    }

    boolean isPlaying() {
        return playing;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) return;
        float radius = dp(10f);
        cardRect.set(0, 0, width, height);
        canvas.drawRoundRect(cardRect, radius, radius, fillPaint);
        if (progress > 0f) {
            canvas.save();
            canvas.clipRect(0f, 0f, width * progress, height);
            canvas.drawRoundRect(cardRect, radius, radius, progressPaint);
            canvas.restore();
        }

        Shader activeShader = null;
        if (transcribing) {
            activeShader = shimmerShader((int) Math.ceil(width));
        }
        wavePaint.setShader(activeShader);
        textPaint.setShader(activeShader);
        buttonPaint.setShader(activeShader);
        iconPaint.setShader(null);

        float padding = dp(10f);
        float buttonRadius = dp(15f);
        float buttonCenterX = padding + buttonRadius;
        float centerY = height / 2f;
        String duration = CommentStore.formatAudioDuration(audio.duration);
        float durationWidth = textPaint.measureText(duration);
        float waveStart = buttonCenterX + buttonRadius + dp(8f);
        float transcribeWidth = dp(38f);
        float transcribeLeft = width - padding - durationWidth - dp(4f) - transcribeWidth;
        float waveEnd = transcribeLeft - dp(2f);
        if (waveEnd > waveStart + dp(8f)) {
            float waveHeight = Math.max(dp(14f), height - dp(18f));
            int maxBars = Math.max(4, (int) ((waveEnd - waveStart) / dp(4f)));
            int bars = Math.min(waveform.length, maxBars);
            float step = (waveEnd - waveStart) / Math.max(1, bars);
            float barWidth = Math.max(dp(1.6f), step * 0.58f);
            for (int i = 0; i < bars; i++) {
                int sampleIndex = waveform.length == 1 ? 0
                        : (int) Math.floor(i * (waveform.length - 1f) / Math.max(1, bars - 1));
                float value = waveform[sampleIndex];
                float barHeight = Math.max(dp(3f), value * waveHeight);
                float x = waveStart + i * step + (step - barWidth) / 2f;
                canvas.drawRoundRect(x, centerY - barHeight / 2f,
                        x + barWidth, centerY + barHeight / 2f,
                        barWidth / 2f, barWidth / 2f, wavePaint);
            }
        }

        canvas.drawCircle(buttonCenterX, centerY, buttonRadius, buttonPaint);
        if (playing) {
            float barW = dp(4f);
            float barH = dp(13f);
            float gap = dp(4.5f);
            canvas.drawRoundRect(buttonCenterX - gap / 2f - barW, centerY - barH / 2f,
                    buttonCenterX - gap / 2f, centerY + barH / 2f,
                    dp(1f), dp(1f), iconPaint);
            canvas.drawRoundRect(buttonCenterX + gap / 2f, centerY - barH / 2f,
                    buttonCenterX + gap / 2f + barW, centerY + barH / 2f,
                    dp(1f), dp(1f), iconPaint);
        } else {
            Path triangle = new Path();
            float size = dp(13.5f);
            float left = buttonCenterX - size * 0.32f;
            triangle.moveTo(left, centerY - size / 2f);
            triangle.lineTo(left + size * 0.85f, centerY);
            triangle.lineTo(left, centerY + size / 2f);
            triangle.close();
            canvas.drawPath(triangle, iconPaint);
        }

        float iconSize = dp(24f);
        float iconCenterX = transcribeLeft + transcribeWidth / 2f;
        if (transcribeIcon != null) {
            if (transcribing) {
                transcribeIcon.setTint(shimmerColorAt(iconCenterX, width));
            }
            int left = Math.round(iconCenterX - iconSize / 2f);
            int top = Math.round(centerY - iconSize / 2f);
            transcribeIcon.setBounds(left, top, Math.round(left + iconSize),
                    Math.round(top + iconSize));
            transcribeIcon.draw(canvas);
        } else {
            float lineLeft = iconCenterX - iconSize * 0.35f;
            float lineRight = iconCenterX + iconSize * 0.35f;
            for (int i = -1; i <= 1; i++) {
                float y = centerY + i * dp(5f);
                canvas.drawRect(lineLeft, y - dp(1f), lineRight, y + dp(1f), wavePaint);
            }
        }

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textBaseline = centerY - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(duration, width - padding, textBaseline, textPaint);
    }

    private boolean isPlayButtonTap(float x, float y) {
        float padding = dp(10f);
        float buttonRadius = dp(15f);
        float cx = padding + buttonRadius;
        float cy = getHeight() / 2f;
        float hit = buttonRadius + dp(8f);
        return Math.hypot(x - cx, y - cy) <= hit;
    }

    private float getTranscribeLeft() {
        String duration = CommentStore.formatAudioDuration(audio.duration);
        float durationWidth = textPaint.measureText(duration);
        return getWidth() - dp(10f) - durationWidth - dp(4f) - dp(38f);
    }

    private boolean isTranscribeTap(float x, float y) {
        float left = getTranscribeLeft();
        float right = left + dp(38f);
        float centerY = getHeight() / 2f;
        return x >= left && x <= right
                && y >= centerY - dp(20f) && y <= centerY + dp(20f);
    }

    private void handleTap(float x, float y) {
        if (listener == null) return;
        if (isPlayButtonTap(x, y)) {
            listener.onTogglePlay(audio, this);
            return;
        }
        if (isTranscribeTap(x, y)) {
            listener.onTranscribe(audio, this);
            return;
        }
        float padding = dp(10f);
        float buttonRadius = dp(15f);
        float waveStart = padding + buttonRadius * 2f + dp(8f);
        float waveEnd = getTranscribeLeft() - dp(2f);
        if (waveEnd > waveStart && x >= waveStart && x <= waveEnd) {
            float fraction = (x - waveStart) / (waveEnd - waveStart);
            listener.onSeek(audio, Math.max(0f, Math.min(1f, fraction)), this);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(longPressRunnable);
        if (shimmerAnimator != null) {
            shimmerAnimator.cancel();
            shimmerAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            moved = false;
            longPressed = false;
            longPressTranscribe = isTranscribeTap(downX, downY);
            handler.removeCallbacks(longPressRunnable);
            handler.postDelayed(longPressRunnable,
                    android.view.ViewConfiguration.getLongPressTimeout());
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (!moved && (Math.abs(event.getX() - downX) > touchSlop
                    || Math.abs(event.getY() - downY) > touchSlop)) {
                moved = true;
                handler.removeCallbacks(longPressRunnable);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            handler.removeCallbacks(longPressRunnable);
            if (!longPressed && !moved) {
                handleTap(event.getX(), event.getY());
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            handler.removeCallbacks(longPressRunnable);
            return true;
        }
        return true;
    }
}
