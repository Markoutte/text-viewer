package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Green waveform card for one voice note in the comment editor. */
final class AudioNoteView extends View {

    interface Listener {
        void onTogglePlay(CommentAudio audio, AudioNoteView view);
        void onSeek(CommentAudio audio, float fraction, AudioNoteView view);
        void onSwipeDelete(CommentAudio audio, AudioNoteView view);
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
    private final Path clipPath = new Path();
    private final RectF cardRect = new RectF();
    private final float[] waveform;

    private float progress;
    private boolean playing;
    private float downX;
    private float downY;
    private float lastDx;
    private boolean swiping;
    private final int touchSlop;

    AudioNoteView(Context context, CommentAudio audio, Listener listener) {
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
        fillPaint.setColor(Color.TRANSPARENT);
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
        waveform = parseWaveform(audio);
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }

    private static float[] parseWaveform(CommentAudio audio) {
        String raw = audio == null ? null : audio.waveform;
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
            int seed = (audio != null && audio.path != null) ? audio.path.hashCode() : 7;
            int count = 48;
            for (int i = 0; i < count; i++) {
                double phase = i * 0.55 + (seed & 31);
                double amplitude = 0.32 + 0.30 * Math.abs(Math.sin(phase))
                        + 0.18 * Math.abs(Math.sin(phase * 0.37 + 1.7));
                values.add((float) Math.max(0.12, Math.min(1.0, amplitude)));
            }
        }
        float[] result = new float[values.size()];
        for (int i = 0; i < result.length; i++) result[i] = values.get(i);
        return result;
    }

    void setPlaybackState(boolean playingNow, float progressFraction) {
        boolean changed = playing != playingNow || Math.abs(progress - progressFraction) > 0.002f;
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
        clipPath.reset();
        clipPath.addRoundRect(cardRect, radius, radius, Path.Direction.CW);

        canvas.save();
        canvas.clipPath(clipPath);
        if (progress > 0f) {
            canvas.drawRect(0, 0, width * progress, height, progressPaint);
        }
        canvas.restore();

        float padding = dp(10f);
        float buttonRadius = dp(12f);
        float buttonCenterX = padding + buttonRadius;
        float centerY = height / 2f;
        String duration = CommentStore.formatAudioDuration(audio.duration);
        float durationWidth = textPaint.measureText(duration);
        float waveStart = buttonCenterX + buttonRadius + dp(8f);
        float waveEnd = width - padding - durationWidth - dp(8f);
        if (waveEnd > waveStart + dp(8f)) {
            float waveHeight = Math.max(dp(14f), height - dp(18f));
            float waveTop = centerY - waveHeight / 2f;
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

        // Play / pause button
        canvas.drawCircle(buttonCenterX, centerY, buttonRadius, buttonPaint);
        if (playing) {
            float barW = dp(3.2f);
            float barH = dp(10f);
            float gap = dp(3.5f);
            canvas.drawRoundRect(buttonCenterX - gap / 2f - barW, centerY - barH / 2f,
                    buttonCenterX - gap / 2f, centerY + barH / 2f,
                    dp(1f), dp(1f), iconPaint);
            canvas.drawRoundRect(buttonCenterX + gap / 2f, centerY - barH / 2f,
                    buttonCenterX + gap / 2f + barW, centerY + barH / 2f,
                    dp(1f), dp(1f), iconPaint);
        } else {
            Path triangle = new Path();
            float size = dp(10f);
            float left = buttonCenterX - size * 0.32f;
            triangle.moveTo(left, centerY - size / 2f);
            triangle.lineTo(left + size * 0.85f, centerY);
            triangle.lineTo(left, centerY + size / 2f);
            triangle.close();
            canvas.drawPath(triangle, iconPaint);
        }

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textBaseline = centerY - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(duration, width - padding, textBaseline, textPaint);
        canvas.drawRoundRect(cardRect, radius, radius, borderPaint);
    }

    private boolean isPlayButtonTap(float x, float y) {
        float padding = dp(10f);
        float buttonRadius = dp(12f);
        float cx = padding + buttonRadius;
        float cy = getHeight() / 2f;
        float hit = buttonRadius + dp(8f);
        return Math.hypot(x - cx, y - cy) <= hit;
    }

    private void handleTap(float x, float y) {
        if (isPlayButtonTap(x, y)) {
            listener.onTogglePlay(audio, this);
            return;
        }
        float padding = dp(10f);
        float buttonRadius = dp(12f);
        String duration = CommentStore.formatAudioDuration(audio.duration);
        float durationWidth = textPaint.measureText(duration);
        float waveStart = padding + buttonRadius * 2f + dp(8f);
        float waveEnd = getWidth() - padding - durationWidth - dp(8f);
        if (waveEnd > waveStart && x >= waveStart && x <= waveEnd) {
            float fraction = (x - waveStart) / (waveEnd - waveStart);
            listener.onSeek(audio, Math.max(0f, Math.min(1f, fraction)), this);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                lastDx = 0f;
                swiping = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (!swiping && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                    swiping = true;
                }
                if (swiping) {
                    lastDx = dx;
                    setTranslationX(dx);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (swiping) {
                    float threshold = Math.max(dp(56f), getWidth() * 0.35f);
                    if (Math.abs(lastDx) >= threshold) {
                        float direction = lastDx >= 0 ? 1f : -1f;
                        animate().translationX(direction * (getWidth() + dp(80f)))
                                .setDuration(180L)
                                .setInterpolator(new DecelerateInterpolator())
                                .withEndAction(() -> listener.onSwipeDelete(audio, this))
                                .start();
                    } else {
                        animate().translationX(0f).setDuration(180L).start();
                    }
                } else {
                    handleTap(event.getX(), event.getY());
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (swiping) {
                    animate().translationX(0f).setDuration(160L).start();
                }
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }
}
