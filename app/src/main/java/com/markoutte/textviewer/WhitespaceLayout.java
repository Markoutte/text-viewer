package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.text.Editable;
import android.text.Layout;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A container for the reader's {@link TextView} that can make whitespace visible.
 *
 * <p>When enabled, spaces and other Unicode space characters are drawn as small
 * centred dots, tabs as arrows and hard line endings as pilcrows. The markers are
 * painted in {@link #dispatchDraw(Canvas)} over the child text view, so the
 * document text, its spans, selection and copied text are untouched. Keeping the
 * markers in this parent also means scrolling only repaints this small overlay
 * instead of the whole text display list.</p>
 */
public class WhitespaceLayout extends FrameLayout {

    /**
     * Keeping markers off pathologically long lines bounds the work done while
     * painting. Wrapped lines are short, so this only affects very long lines in
     * the non-wrapping mode.
     */
    private static final int MAX_MARKED_LINE_LENGTH = 10_000;

    /** Marker alpha over the current text colour. Chosen to stay unobtrusive. */
    private static final int MARKER_ALPHA = 0x55;

    /** Arrow width used when the layout cannot provide the real tab advance. */
    private static final float FALLBACK_TAB_SPACES = 4f;

    interface OnCommentClickListener {
        void onCommentClick(DocumentComment comment);
    }

    private static final class CommentHit {
        final float left;
        final float top;
        final float right;
        final float bottom;
        final DocumentComment comment;

        CommentHit(float left, float top, float right, float bottom, DocumentComment comment) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.comment = comment;
        }
    }

    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineNumberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint commentHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint commentFlagPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint commentUnderlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path commentPath = new Path();
    private final Rect visibleRect = new Rect();
    private List<DocumentComment> comments = Collections.emptyList();
    private final List<CommentHit> commentHits = new ArrayList<>();
    private OnCommentClickListener commentClickListener;
    private boolean consumingCommentTap;

    /** Reused buffer of character advances for the current line. */
    private float[] lineWidths = new float[256];

    private TextView textView;
    private boolean showWhitespace;
    private boolean showLineNumbers;
    private int basePaddingStart = -1;
    private int logicalLineCount = 1;
    private int removedNewlines;
    private int[] visualLineNumbers;
    private Layout cachedLineNumberLayout;
    private boolean lineNumbersDirty = true;
    private float lineNumberGap;

    /**
     * A ScrollView only translates a child's cached display list, so markers
     * painted for the previously visible region would otherwise stay stale.
     */
    private boolean hasComments() {
        return comments != null && !comments.isEmpty();
    }

    private final ViewTreeObserver.OnScrollChangedListener scrollInvalidator = () -> {
        if (showWhitespace || showLineNumbers || hasComments()) {
            invalidate();
        }
    };

    private final TextWatcher textInvalidator = new TextWatcher() {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            removedNewlines = countNewlines(s, start, start + count);
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
            int added = countNewlines(s, start, start + count);
            logicalLineCount = Math.max(1, logicalLineCount - removedNewlines + added);
            removedNewlines = 0;
            lineNumbersDirty = true;
            if (showLineNumbers) {
                refreshLineNumberGutter();
            }
        }

        @Override
        public void afterTextChanged(Editable s) {
            lineNumbersDirty = true;
            if (showWhitespace || showLineNumbers || hasComments()) {
                invalidate();
            }
        }
    };

    private static int countNewlines(CharSequence text, int start, int end) {
        if (text == null) return 0;
        int from = Math.max(0, Math.min(start, text.length()));
        int to = Math.max(from, Math.min(end, text.length()));
        int count = 0;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '\n') count++;
        }
        return count;
    }

    public WhitespaceLayout(Context context) {
        super(context);
    }

    public WhitespaceLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public WhitespaceLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        textView = findTextView();
        if (textView != null) {
            basePaddingStart = textView.getPaddingStart();
            CharSequence initial = textView.getText();
            logicalLineCount = 1 + countNewlines(initial, 0,
                    initial == null ? 0 : initial.length());
            textView.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                oldLeft, oldTop, oldRight, oldBottom) -> {
                lineNumbersDirty = true;
                if (showWhitespace || showLineNumbers || hasComments()) {
                    invalidate();
                }
            });
            textView.addTextChangedListener(textInvalidator);
        }
    }

    private TextView findTextView() {
        View child = findViewById(R.id.viewer_text);
        if (child instanceof TextView) {
            return (TextView) child;
        }
        return findTextView(this);
    }

    private static TextView findTextView(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View candidate = group.getChildAt(i);
            if (candidate instanceof TextView) {
                return (TextView) candidate;
            }
            if (candidate instanceof ViewGroup) {
                TextView nested = findTextView((ViewGroup) candidate);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    public void setComments(List<DocumentComment> comments) {
        this.comments = comments == null ? Collections.emptyList() : comments;
        commentHits.clear();
        invalidate();
    }

    public void setOnCommentClickListener(OnCommentClickListener listener) {
        commentClickListener = listener;
    }

    public void setShowWhitespace(boolean show) {
        if (showWhitespace != show) {
            showWhitespace = show;
            invalidate();
        }
    }

    public boolean isShowingWhitespace() {
        return showWhitespace;
    }

    public void setShowLineNumbers(boolean show) {
        if (showLineNumbers == show) {
            if (show) refreshLineNumberGutter();
            return;
        }
        showLineNumbers = show;
        lineNumbersDirty = true;
        refreshLineNumberGutter();
        invalidate();
    }

    public boolean isShowingLineNumbers() {
        return showLineNumbers;
    }

    /** Updates the base start padding that the line-number gutter extends. */
    public void setBasePaddingStart(int paddingStart) {
        basePaddingStart = Math.max(0, paddingStart);
        refreshLineNumberGutter();
    }

    /** Recomputes the gutter padding after a text or font-size change. */
    public void refreshLineNumberGutter() {
        if (textView == null) {
            return;
        }
        if (basePaddingStart < 0) {
            basePaddingStart = textView.getPaddingStart();
        }
        int desired = basePaddingStart;
        if (showLineNumbers) {
            TextPaint textPaint = textView.getPaint();
            lineNumberPaint.setTextSize(textPaint.getTextSize() * 0.78f);
            lineNumberPaint.setTypeface(textPaint.getTypeface());
            lineNumberPaint.setTextAlign(Paint.Align.RIGHT);
            float charWidth = Math.max(1f, lineNumberPaint.measureText("0"));
            int digits = Math.max(1, String.valueOf(Math.max(1, logicalLineCount)).length());
            float density = getResources().getDisplayMetrics().density;
            lineNumberGap = Math.max(density * 8f, lineNumberPaint.getTextSize() * 0.6f);
            int gutter = (int) Math.ceil(digits * charWidth + lineNumberGap);
            desired = basePaddingStart + gutter;
        }
        if (textView.getPaddingStart() != desired) {
            textView.setPaddingRelative(desired, textView.getPaddingTop(),
                    textView.getPaddingEnd(), textView.getPaddingBottom());
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(scrollInvalidator);
    }

    @Override
    protected void onDetachedFromWindow() {
        ViewTreeObserver observer = getViewTreeObserver();
        if (observer.isAlive()) {
            observer.removeOnScrollChangedListener(scrollInvalidator);
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);

        boolean hasComments = hasComments();
        if ((!showWhitespace && !showLineNumbers && !hasComments) || textView == null) {
            commentHits.clear();
            return;
        }
        Layout layout = textView.getLayout();
        CharSequence text = textView.getText();
        if (layout == null || text == null || text.length() == 0) {
            commentHits.clear();
            return;
        }
        if (!getLocalVisibleRect(visibleRect) || visibleRect.isEmpty()) {
            commentHits.clear();
            return;
        }

        int layoutHeight = layout.getHeight();
        if (layoutHeight <= 0) {
            commentHits.clear();
            return;
        }
        int[] containerLocation = new int[2];
        getLocationOnScreen(containerLocation);
        int[] textLocation = new int[2];
        textView.getLocationOnScreen(textLocation);
        int textTop = textLocation[1] - containerLocation[1]
                + textView.getExtendedPaddingTop() - textView.getScrollY();
        int textLeft = textLocation[0] - containerLocation[0]
                + textView.getCompoundPaddingLeft() - textView.getScrollX();
        int firstLine = layout.getLineForVertical(
                clamp(visibleRect.top - textTop, 0, layoutHeight - 1));
        int lastLine = layout.getLineForVertical(
                clamp(visibleRect.bottom - textTop, 0, layoutHeight - 1));
        if (lastLine < firstLine) {
            commentHits.clear();
            return;
        }

        TextPaint textPaint = textView.getPaint();
        float textSize = textPaint.getTextSize();
        float density = getResources().getDisplayMetrics().density;
        float dotRadius = Math.max(density * 0.6f, textSize * 0.045f);
        float markerYOffset = textSize * 0.30f;
        float spaceWidth = textPaint.measureText(" ");
        float fallbackTabWidth = Math.max(textSize * 0.5f,
                spaceWidth * FALLBACK_TAB_SPACES);
        float visibleLeft = visibleRect.left - textLeft;
        float visibleRight = visibleRect.right - textLeft;
        commentHits.clear();

        if (showWhitespace) {
            markerPaint.setColor((textView.getCurrentTextColor() & 0x00FFFFFF)
                    | (MARKER_ALPHA << 24));
            markerPaint.setTextSize(textSize * 0.8f);
            markerPaint.setTypeface(textPaint.getTypeface());
            markerPaint.setStrokeWidth(Math.max(1f, density * 0.9f));
            markerPaint.setStrokeCap(Paint.Cap.ROUND);
            markerPaint.setStrokeJoin(Paint.Join.ROUND);
            markerPaint.setStyle(Paint.Style.FILL);
            markerPaint.setTextAlign(Paint.Align.LEFT);
        }

        canvas.save();
        canvas.translate(textLeft, textTop);
        if (hasComments) {
            drawCommentOverlays(canvas, layout, text, firstLine, lastLine,
                    textLeft, textTop, density);
        }
        if (showLineNumbers) {
            drawLineNumbers(canvas, layout, text, firstLine, lastLine);
        }
        if (showWhitespace) {
            for (int line = firstLine; line <= lastLine; line++) {
                drawLineMarkers(canvas, layout, text, line, markerYOffset, dotRadius,
                        fallbackTabWidth, density, visibleLeft, visibleRight);
            }
        }
        canvas.restore();
    }

    private void drawCommentOverlays(Canvas canvas, Layout layout, CharSequence text,
                                     int firstLine, int lastLine, int textLeft, int textTop,
                                     float density) {
        commentHighlightPaint.setColor(0x55FFD54F);
        commentHighlightPaint.setStyle(Paint.Style.FILL);
        commentFlagPaint.setColor(0x8CFFD54F);
        commentFlagPaint.setStyle(Paint.Style.FILL);
        commentUnderlinePaint.setColor(0xFFFFC107);
        commentUnderlinePaint.setStyle(Paint.Style.STROKE);
        commentUnderlinePaint.setStrokeWidth(Math.max(1.2f, density * 1.5f));
        commentUnderlinePaint.setStrokeCap(Paint.Cap.ROUND);
        commentUnderlinePaint.setStrokeJoin(Paint.Join.ROUND);
        TextPaint textPaint = textView.getPaint();
        float textSize = textPaint.getTextSize();
        float flagRadius = density * 5f;
        float innerRadius = density * 3.2f;
        float hitPadding = density * 12f;
        for (DocumentComment comment : comments) {
            if (comment == null || !comment.active) continue;
            int start = comment.start;
            int end = comment.end;
            if (start < 0 || end <= start || end > text.length()) continue;
            String quote = comment.quote == null ? "" : comment.quote;
            if (!text.subSequence(start, end).toString().equals(quote)) continue;
            int startLine = layout.getLineForOffset(start);
            int endLine = layout.getLineForOffset(Math.max(start, end - 1));
            if (endLine < firstLine || startLine > lastLine) continue;

            for (int lineNo = Math.max(startLine, firstLine);
                 lineNo <= Math.min(endLine, lastLine); lineNo++) {
                int lineStart = layout.getLineStart(lineNo);
                int lineEnd = layout.getLineEnd(lineNo);
                int from = Math.max(start, lineStart);
                int to = Math.min(end, lineEnd);
                if (to <= from) continue;
                float x1 = layout.getPrimaryHorizontal(from);
                float x2 = to >= lineEnd ? layout.getLineRight(lineNo)
                        : layout.getPrimaryHorizontal(to);
                if (x2 < x1) {
                    float tmp = x1;
                    x1 = x2;
                    x2 = tmp;
                }
                if (x2 - x1 < density) continue;
                float baseline = layout.getLineBaseline(lineNo);
                float waveY = baseline + textSize * 0.16f + density * 3.5f;
                commentPath.reset();
                float waveWidth = density * 5f;
                float amplitude = density * 1.6f;
                int waves = Math.max(1, (int) Math.ceil((x2 - x1) / waveWidth));
                float step = (x2 - x1) / waves;
                commentPath.moveTo(x1, waveY);
                for (int w = 0; w < waves; w++) {
                    float sx = x1 + w * step;
                    float ex = sx + step;
                    float mid = (sx + ex) / 2f;
                    commentPath.quadTo(mid, waveY + ((w & 1) == 0 ? -amplitude : amplitude),
                            ex, waveY);
                }
                canvas.drawPath(commentPath, commentUnderlinePaint);
            }

            int lastIndex = Math.max(start, end - 1);
            int line = layout.getLineForOffset(lastIndex);
            float baseline = layout.getLineBaseline(line);
            float x;
            if (end > 0 && text.charAt(end - 1) == '\n') {
                x = layout.getLineRight(line);
            } else {
                int next = Math.min(end, lastIndex + 1);
                x = layout.getPrimaryHorizontal(lastIndex)
                        + textPaint.measureText(text, lastIndex, next);
            }
            float flagCX = x + density * 6f;
            float flagCY = baseline - textSize * 0.62f - density * 2.5f;
            boolean hasAudio = comment.audios != null && !comment.audios.isEmpty();
            commentFlagPaint.setColor(hasAudio ? 0x8C2F6FEB : 0x8CFFD54F);
            commentFlagPaint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(flagCX, flagCY, flagRadius, commentFlagPaint);
            canvas.drawCircle(flagCX, flagCY, innerRadius, commentFlagPaint);
            commentHits.add(new CommentHit(
                    textLeft + flagCX - flagRadius - hitPadding,
                    textTop + flagCY - flagRadius - hitPadding,
                    textLeft + flagCX + flagRadius + hitPadding,
                    textTop + flagCY + flagRadius + hitPadding,
                    comment));
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            consumingCommentTap = false;
            if (commentClickListener != null && !commentHits.isEmpty()) {
                float x = event.getX();
                float y = event.getY();
                for (int i = commentHits.size() - 1; i >= 0; i--) {
                    CommentHit hit = commentHits.get(i);
                    if (x >= hit.left && x <= hit.right
                            && y >= hit.top && y <= hit.bottom) {
                        consumingCommentTap = true;
                        commentClickListener.onCommentClick(hit.comment);
                        return true;
                    }
                }
            }
        } else if (consumingCommentTap) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                consumingCommentTap = false;
            }
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    private void ensureVisualLineNumbers(Layout layout, CharSequence text) {
        if (!lineNumbersDirty && cachedLineNumberLayout == layout
                && visualLineNumbers != null) {
            return;
        }
        int count = layout.getLineCount();
        if (visualLineNumbers == null || visualLineNumbers.length < count) {
            visualLineNumbers = new int[count];
        }
        int number = 0;
        for (int line = 0; line < count; line++) {
            int start = layout.getLineStart(line);
            boolean logicalStart = line == 0 || (start > 0 && start <= text.length()
                    && text.charAt(start - 1) == '\n');
            if (logicalStart) {
                number++;
            }
            visualLineNumbers[line] = logicalStart ? number : 0;
        }
        cachedLineNumberLayout = layout;
        lineNumbersDirty = false;
    }

    private void drawLineNumbers(Canvas canvas, Layout layout, CharSequence text,
                                 int firstLine, int lastLine) {
        ensureVisualLineNumbers(layout, text);
        TextPaint textPaint = textView.getPaint();
        lineNumberPaint.setTextSize(textPaint.getTextSize() * 0.78f);
        lineNumberPaint.setTypeface(textPaint.getTypeface());
        lineNumberPaint.setTextAlign(Paint.Align.RIGHT);
        lineNumberPaint.setColor((textView.getCurrentTextColor() & 0x00FFFFFF)
                | (0x88 << 24));
        if (lineNumberGap <= 0f) {
            float density = getResources().getDisplayMetrics().density;
            lineNumberGap = Math.max(density * 8f, lineNumberPaint.getTextSize() * 0.6f);
        }
        float x = -lineNumberGap;
        int last = Math.min(lastLine, visualLineNumbers.length - 1);
        for (int line = firstLine; line <= last; line++) {
            int number = visualLineNumbers[line];
            if (number <= 0) {
                continue;
            }
            float baseline = layout.getLineBaseline(line);
            canvas.drawText(Integer.toString(number), x, baseline, lineNumberPaint);
        }
    }

    private void drawLineMarkers(Canvas canvas, Layout layout, CharSequence text,
                                 int line, float markerYOffset, float dotRadius,
                                 float fallbackTabWidth, float density,
                                 float visibleLeft, float visibleRight) {
        int lineStart = layout.getLineStart(line);
        int lineEnd = layout.getLineEnd(line);
        int lineLength = lineEnd - lineStart;
        if (lineLength <= 0 || lineLength > MAX_MARKED_LINE_LENGTH) {
            return;
        }
        boolean hardEnd = lineEnd > 0 && lineEnd <= text.length()
                && text.charAt(lineEnd - 1) == '\n';
        float baseline = layout.getLineBaseline(line);
        float markerY = baseline - markerYOffset;

        if (layout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) {
            drawRightToLeftLine(canvas, layout, text, lineStart, lineEnd, hardEnd,
                    baseline, markerY, dotRadius, density, visibleLeft, visibleRight);
            return;
        }

        if (lineWidths.length < lineLength) {
            lineWidths = new float[lineLength];
        }
        TextPaint textPaint = textView.getPaint();
        textPaint.getTextWidths(text, lineStart, lineEnd, lineWidths);

        float x = layout.getPrimaryHorizontal(lineStart);
        for (int i = 0; i < lineLength; i++) {
            char c = text.charAt(lineStart + i);
            if (c == '\n') {
                break;
            }
            float width = lineWidths[i];

            if (c == '\t') {
                float tabEnd = tabEnd(layout, lineStart + i, lineEnd, x, fallbackTabWidth);
                drawTab(canvas, x, tabEnd, markerY, density, false,
                        visibleLeft, visibleRight);
                x = tabEnd;
                continue;
            }
            if (isVisibleSpace(c)) {
                drawDot(canvas, x + width / 2f, markerY, dotRadius,
                        visibleLeft, visibleRight);
            } else if (Character.isHighSurrogate(c) && i + 1 < lineLength) {
                // Measure fallback glyphs together, then resynchronise so an
                // emoji cannot shift every marker after it.
                x += width + lineWidths[i + 1];
                i++;
                int next = lineStart + i + 1;
                if (next <= lineEnd) {
                    x = layout.getPrimaryHorizontal(next);
                }
                continue;
            }
            x += width;
        }

        if (hardEnd) {
            drawPilcrow(canvas, x, baseline, false, visibleLeft, visibleRight);
        }
    }

    /**
     * Right-to-left lines need positions from the layout itself because the
     * paint measures characters in logical order while they are drawn backwards.
     */
    private void drawRightToLeftLine(Canvas canvas, Layout layout, CharSequence text,
                                     int lineStart, int lineEnd, boolean hardEnd,
                                     float baseline, float markerY, float dotRadius,
                                     float density, float visibleLeft, float visibleRight) {
        int contentEnd = hardEnd ? lineEnd - 1 : lineEnd;
        TextPaint textPaint = textView.getPaint();
        float previous = layout.getPrimaryHorizontal(lineStart);
        for (int index = lineStart; index < contentEnd; index++) {
            char c = text.charAt(index);
            float next;
            if (index + 1 < lineEnd) {
                next = layout.getPrimaryHorizontal(index + 1);
            } else {
                next = previous + Math.max(0f,
                        textPaint.measureText(text, index, index + 1));
            }
            float left = Math.min(previous, next);
            float width = Math.abs(next - previous);
            if (c == '\t') {
                drawTab(canvas, left, left + width, markerY, density, true,
                        visibleLeft, visibleRight);
            } else if (isVisibleSpace(c)) {
                drawDot(canvas, left + width / 2f, markerY, dotRadius,
                        visibleLeft, visibleRight);
            }
            previous = next;
        }
        if (hardEnd) {
            float endX = layout.getPrimaryHorizontal(lineEnd - 1);
            drawPilcrow(canvas, endX, baseline, true, visibleLeft, visibleRight);
        }
    }

    private float tabEnd(Layout layout, int index, int lineEnd, float x,
                         float fallbackTabWidth) {
        if (index + 1 < lineEnd) {
            float end = layout.getPrimaryHorizontal(index + 1);
            if (end > x) {
                return end;
            }
        }
        return x + fallbackTabWidth;
    }

    private static boolean isVisibleSpace(char c) {
        return c == ' ' || Character.isSpaceChar(c);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void drawDot(Canvas canvas, float x, float y, float radius,
                         float visibleLeft, float visibleRight) {
        if (x + radius < visibleLeft || x - radius > visibleRight) {
            return;
        }
        markerPaint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(x, y, radius, markerPaint);
    }

    private void drawTab(Canvas canvas, float start, float end, float y, float density,
                         boolean rightToLeft, float visibleLeft, float visibleRight) {
        if (end < visibleLeft || start > visibleRight) {
            return;
        }
        float drawStart = start + density * 0.8f;
        float drawEnd = end - density * 1.2f;
        if (drawEnd - drawStart < density * 1.5f) {
            drawEnd = drawStart + density * 1.5f;
        }
        float head = Math.min(density * 3.5f, (drawEnd - drawStart) * 0.45f);
        head = Math.max(head, density);
        markerPaint.setStyle(Paint.Style.STROKE);
        if (rightToLeft) {
            canvas.drawLine(drawEnd, y, drawStart, y, markerPaint);
            canvas.drawLine(drawStart, y, drawStart + head, y - head, markerPaint);
            canvas.drawLine(drawStart, y, drawStart + head, y + head, markerPaint);
        } else {
            canvas.drawLine(drawStart, y, drawEnd, y, markerPaint);
            canvas.drawLine(drawEnd, y, drawEnd - head, y - head, markerPaint);
            canvas.drawLine(drawEnd, y, drawEnd - head, y + head, markerPaint);
        }
        markerPaint.setStyle(Paint.Style.FILL);
    }

    private void drawPilcrow(Canvas canvas, float x, float baseline, boolean rightToLeft,
                             float visibleLeft, float visibleRight) {
        float width = markerPaint.measureText("\u00B6");
        float left = rightToLeft ? x - width : x;
        if (left + width < visibleLeft || left > visibleRight) {
            return;
        }
        markerPaint.setStyle(Paint.Style.FILL);
        markerPaint.setTextAlign(rightToLeft ? Paint.Align.RIGHT : Paint.Align.LEFT);
        canvas.drawText("\u00B6", x, baseline, markerPaint);
        markerPaint.setTextAlign(Paint.Align.LEFT);
    }
}
