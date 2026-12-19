package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Draws nested-depth markers: round dots followed by a rounded triangle. */
final class DepthBulletsView extends View {

    private final int count;
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trianglePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;
    private final float cellWidth;
    private final float dotRadius;
    private final float triangleSize;
    private final float triangleStroke;
    private final float triangleGap;
    private boolean pointsDown;
    private boolean pointsUp;

    DepthBulletsView(Context context, int count, int color) {
        super(context);
        this.count = Math.max(0, count);
        density = getResources().getDisplayMetrics().density;
        cellWidth = 9.5f * density;
        dotRadius = 3.2f * density;
        triangleSize = dotRadius * 2f;
        triangleStroke = 2.8f * density;
        triangleGap = 0.9f * density;

        dotPaint.setColor(color);
        dotPaint.setStyle(Paint.Style.FILL);

        trianglePaint.setColor(color);
        trianglePaint.setStyle(Paint.Style.FILL_AND_STROKE);
        trianglePaint.setStrokeJoin(Paint.Join.ROUND);
        trianglePaint.setStrokeCap(Paint.Cap.ROUND);
        trianglePaint.setStrokeWidth(triangleStroke);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setPointsDown(boolean value) {
        if (pointsDown == value) return;
        pointsDown = value;
        invalidate();
    }

    void setPointsUp(boolean value) {
        if (pointsUp == value) return;
        pointsUp = value;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = Math.round(count * cellWidth
                + (count > 1 ? triangleGap : 0f) + 8f * density);
        int height = Math.round(24f * density);
        setMeasuredDimension(
                resolveSize(width, widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (count <= 0) return;
        float centerY = getHeight() / 2f;
        for (int i = 0; i < count; i++) {
            float cellLeft = i * cellWidth;
            if (i == count - 1 && count > 1) cellLeft += triangleGap;
            if (i < count - 1) {
                canvas.drawCircle(cellLeft + cellWidth / 2f, centerY, dotRadius, dotPaint);
                continue;
            }
            drawTriangle(canvas, cellLeft, centerY);
        }
    }

    private void drawTriangle(Canvas canvas, float cellLeft, float centerY) {
        float halfStroke = triangleStroke / 2f;
        float left = cellLeft + (cellWidth - triangleSize) / 2f;
        float right = left + triangleSize;
        float top = centerY - triangleSize / 2f;
        float bottom = centerY + triangleSize / 2f;
        float innerLeft = left + halfStroke;
        float innerRight = right - halfStroke;
        float innerTop = top + halfStroke;
        float innerBottom = bottom - halfStroke;
        path.reset();
        if (pointsUp) {
            path.moveTo((left + right) / 2f, innerTop);
            path.lineTo(innerRight, innerBottom);
            path.lineTo(innerLeft, innerBottom);
        } else if (pointsDown) {
            path.moveTo(innerLeft, innerTop);
            path.lineTo(innerRight, innerTop);
            path.lineTo((left + right) / 2f, innerBottom);
        } else {
            path.moveTo(innerLeft, innerTop);
            path.lineTo(innerRight, centerY);
            path.lineTo(innerLeft, innerBottom);
        }
        path.close();
        canvas.drawPath(path, trianglePaint);
    }
}
