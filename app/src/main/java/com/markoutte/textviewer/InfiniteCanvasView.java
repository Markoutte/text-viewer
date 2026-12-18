package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.Base64;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Infinite pan/zoom drawing surface for handwritten notes. */
public class InfiniteCanvasView extends View {

    public enum Tool { PAN, PEN, PENCIL, HIGHLIGHTER, ERASER, SHAPE, VECTOR, TEXT }

    public enum Background { DOTS, LINES, GRID }

    public enum ShapeKind { LINE, RECTANGLE, ELLIPSE, ARROW }

    public interface Listener {
        void onTextRequested(float worldX, float worldY);
        void onDocumentChanged();
    }

    private static final float MIN_SCALE = 0.2f;
    private static final float MAX_SCALE = 8f;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint itemPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint backgroundPaint = new Paint();

    private final List<NoteItem> items = new ArrayList<>();
    private final ArrayList<List<NoteItem>> undoStack = new ArrayList<>();
    private final ArrayList<List<NoteItem>> redoStack = new ArrayList<>();
    private static final int MAX_UNDO = 40;

    private Tool tool = Tool.PEN;
    private Background background = Background.DOTS;
    private ShapeKind shapeKind = ShapeKind.LINE;
    private int currentColor;
    private Listener listener;

    private float scale = 1f;
    private float offsetX;
    private float offsetY;
    private boolean stateRestored;
    private boolean previewMode;
    private final float density;

    private NoteItem activeItem;
    private final ArrayList<Float> activePoints = new ArrayList<>();
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private float lastX;
    private float lastY;
    private float downX;
    private float downY;
    private boolean moved;
    private boolean panning;
    private boolean transforming;
    private boolean ignoreUntilUp;
    private final ArrayList<Float> vectorDraft = new ArrayList<>();
    private boolean vectorPlacing;
    private boolean vectorCloseOnUp;
    private float vectorAnchorX;
    private float vectorAnchorY;
    private float vectorHandleDX;
    private float vectorHandleDY;
    private boolean erasing;
    private float eraserScreenX;
    private float eraserScreenY;
    private float eraserWorldX;
    private float eraserWorldY;
    private float eraserLastWorldX;
    private float eraserLastWorldY;
    private ArrayList<NoteItem> eraseSnapshot;
    private boolean eraseChanged;
    private float transformPrevMidX;
    private float transformPrevMidY;
    private float transformPrevDist;
    private final float touchSlop;

    public InfiniteCanvasView(Context context) {
        this(context, null);
    }

    public InfiniteCanvasView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public InfiniteCanvasView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        backgroundPaint.setColor(getResources().getColor(R.color.surface));
        gridPaint.setColor(getResources().getColor(R.color.text_secondary));
        gridPaint.setAlpha(60);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(Math.max(1f, density * 0.8f));
        currentColor = getResources().getColor(R.color.text_primary);
        setFocusable(true);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setTool(Tool tool) {
        Tool next = tool == null ? Tool.PEN : tool;
        if (this.tool == Tool.VECTOR && next != Tool.VECTOR) {
            finishVectorDraft(false);
        } else if (next != Tool.VECTOR) {
            vectorDraft.clear();
            vectorPlacing = false;
            vectorCloseOnUp = false;
        }
        this.tool = next;
        cancelActiveGesture();
    }

    public boolean hasVectorDraft() {
        return vectorDraft.size() >= 12;
    }

    public void finishVectorShape() {
        finishVectorDraft(false);
    }

    public Tool getTool() {
        return tool;
    }

    public void setShapeKind(ShapeKind kind) {
        this.shapeKind = kind == null ? ShapeKind.LINE : kind;
    }

    public ShapeKind getShapeKind() {
        return shapeKind;
    }

    public void setBackground(Background background) {
        this.background = background == null ? Background.DOTS : background;
        invalidate();
        notifyChanged();
    }

    public Background getBackgroundType() {
        return background;
    }

    public void setColor(int color) {
        currentColor = color;
    }

    public int getColor() {
        return currentColor;
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    public void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.add(new ArrayList<>(items));
        List<NoteItem> previous = undoStack.remove(undoStack.size() - 1);
        items.clear();
        items.addAll(previous);
        cancelActiveGesture();
        invalidate();
        notifyChanged();
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.add(new ArrayList<>(items));
        List<NoteItem> next = redoStack.remove(redoStack.size() - 1);
        items.clear();
        items.addAll(next);
        cancelActiveGesture();
        invalidate();
        notifyChanged();
    }

    public void addText(float worldX, float worldY, String text) {
        if (text == null || text.trim().isEmpty()) return;
        NoteItem item = new NoteItem();
        item.type = "text";
        item.text = text;
        item.x1 = worldX;
        item.y1 = worldY;
        item.color = currentColor;
        item.fontSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18f,
                getResources().getDisplayMetrics());
        commit(item);
    }

    private void commit(NoteItem item) {
        undoStack.add(new ArrayList<>(items));
        if (undoStack.size() > MAX_UNDO) undoStack.remove(0);
        redoStack.clear();
        items.add(item);
        invalidate();
        notifyChanged();
    }

    private void notifyChanged() {
        if (listener != null) listener.onDocumentChanged();
    }

    private float dp(float value) {
        return value * density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (!stateRestored && oldw == 0 && oldh == 0) {
            offsetX = dp(24);
            offsetY = dp(24);
        }
    }

    private float screenToWorldX(float x) {
        return (x - offsetX) / scale;
    }

    private float screenToWorldY(float y) {
        return (y - offsetY) / scale;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (previewMode) {
            drawPreview(canvas);
            return;
        }
        canvas.drawColor(backgroundPaint.getColor());
        drawBackground(canvas);

        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);
        for (NoteItem item : items) {
            drawItem(canvas, item);
        }
        if (activeItem != null) drawItem(canvas, activeItem);
        if (tool == Tool.VECTOR) drawVectorDraft(canvas);
        canvas.restore();
        if (erasing) {
            Paint eraserPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            eraserPaint.setStyle(Paint.Style.STROKE);
            eraserPaint.setStrokeWidth(Math.max(1.5f, density * 1.6f));
            eraserPaint.setColor(getResources().getColor(R.color.text_secondary));
            canvas.drawCircle(eraserScreenX, eraserScreenY, dp(12f), eraserPaint);
        }
    }

    private void drawBackground(Canvas canvas) {
        float spacingWorld = dp(32f);
        float spacing = spacingWorld * scale;
        if (spacing < dp(5f)) spacing = dp(5f);
        int width = getWidth();
        int height = getHeight();
        if (background == Background.DOTS) {
            Paint paint = gridPaint;
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeWidth(dp(1.4f));
            paint.setColor(getResources().getColor(R.color.text_secondary));
            paint.setAlpha(70);
            float startX = offsetX % spacing;
            if (startX < 0) startX += spacing;
            float startY = offsetY % spacing;
            if (startY < 0) startY += spacing;
            for (float y = startY; y <= height; y += spacing) {
                for (float x = startX; x <= width; x += spacing) {
                    canvas.drawCircle(x, y, dp(1.2f), paint);
                }
            }
        } else {
            gridPaint.setStyle(Paint.Style.STROKE);
            gridPaint.setStrokeWidth(Math.max(1f, density * 0.8f));
            gridPaint.setColor(getResources().getColor(R.color.text_secondary));
            gridPaint.setAlpha(55);
            float startY = offsetY % spacing;
            if (startY < 0) startY += spacing;
            for (float y = startY; y <= height; y += spacing) {
                canvas.drawLine(0f, y, width, y, gridPaint);
            }
            if (background == Background.GRID) {
                float startX = offsetX % spacing;
                if (startX < 0) startX += spacing;
                for (float x = startX; x <= width; x += spacing) {
                    canvas.drawLine(x, 0f, x, height, gridPaint);
                }
            }
        }
    }

    private void drawItem(Canvas canvas, NoteItem item) {
        if (item == null || item.type == null) return;
        if ("stroke".equals(item.type)) {
            drawStroke(canvas, item);
        } else if ("shape".equals(item.type)) {
            drawShape(canvas, item);
        } else if ("text".equals(item.type)) {
            drawText(canvas, item);
        } else if ("vector".equals(item.type)) {
            drawVector(canvas, item);
        }
    }

    private void drawStroke(Canvas canvas, NoteItem item) {
        if (item.points == null || item.points.length < 2) return;
        itemPaint.setStyle(Paint.Style.STROKE);
        itemPaint.setStrokeCap(Paint.Cap.ROUND);
        itemPaint.setStrokeJoin(Paint.Join.ROUND);
        if ("highlighter".equals(item.tool)) {
            int rgb = item.color & 0x00FFFFFF;
            itemPaint.setColor((0x66 << 24) | rgb);
            itemPaint.setStrokeWidth(item.width);
        } else if ("pencil".equals(item.tool)) {
            int alpha = Color.alpha(item.color);
            int rgb = item.color & 0x00FFFFFF;
            itemPaint.setColor((Math.min(alpha, 185) << 24) | rgb);
            itemPaint.setStrokeWidth(item.width);
        } else {
            itemPaint.setColor(item.color);
            itemPaint.setStrokeWidth(item.width);
        }
        if (item.points.length == 2) {
            itemPaint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(item.points[0], item.points[1],
                    itemPaint.getStrokeWidth() / 2f, itemPaint);
            return;
        }
        if (item.path == null) item.path = buildPath(item.points);
        canvas.drawPath(item.path, itemPaint);
    }

    private static Path buildPath(float[] pts) {
        Path path = new Path();
        int count = pts.length / 2;
        if (count <= 0) return path;
        path.moveTo(pts[0], pts[1]);
        if (count == 1) {
            path.lineTo(pts[0] + 0.01f, pts[1]);
            return path;
        }
        for (int i = 1; i < count - 1; i++) {
            float x = pts[i * 2];
            float y = pts[i * 2 + 1];
            float nx = pts[(i + 1) * 2];
            float ny = pts[(i + 1) * 2 + 1];
            path.quadTo(x, y, (x + nx) / 2f, (y + ny) / 2f);
        }
        path.lineTo(pts[(count - 1) * 2], pts[(count - 1) * 2 + 1]);
        return path;
    }

    private void drawShape(Canvas canvas, NoteItem item) {
        itemPaint.setStyle(Paint.Style.STROKE);
        itemPaint.setStrokeCap(Paint.Cap.ROUND);
        itemPaint.setStrokeJoin(Paint.Join.ROUND);
        itemPaint.setColor(item.color);
        itemPaint.setStrokeWidth(item.width);
        float left = Math.min(item.x1, item.x2);
        float right = Math.max(item.x1, item.x2);
        float top = Math.min(item.y1, item.y2);
        float bottom = Math.max(item.y1, item.y2);
        if ("line".equals(item.shape)) {
            canvas.drawLine(item.x1, item.y1, item.x2, item.y2, itemPaint);
        } else if ("rectangle".equals(item.shape)) {
            canvas.drawRect(left, top, right, bottom, itemPaint);
        } else if ("ellipse".equals(item.shape)) {
            canvas.drawOval(left, top, right, bottom, itemPaint);
        } else if ("arrow".equals(item.shape)) {
            canvas.drawLine(item.x1, item.y1, item.x2, item.y2, itemPaint);
            double angle = Math.atan2(item.y2 - item.y1, item.x2 - item.x1);
            float head = Math.max(dp(12f), item.width * 3.2f);
            float a1 = (float) (angle + Math.PI * 0.82);
            float a2 = (float) (angle - Math.PI * 0.82);
            canvas.drawLine(item.x2, item.y2,
                    item.x2 + (float) Math.cos(a1) * head,
                    item.y2 + (float) Math.sin(a1) * head, itemPaint);
            canvas.drawLine(item.x2, item.y2,
                    item.x2 + (float) Math.cos(a2) * head,
                    item.y2 + (float) Math.sin(a2) * head, itemPaint);
        }
    }

    private void drawVector(Canvas canvas, NoteItem item) {
        if (item.points == null || item.points.length < 12) return;
        itemPaint.setStyle(Paint.Style.STROKE);
        itemPaint.setStrokeCap(Paint.Cap.ROUND);
        itemPaint.setStrokeJoin(Paint.Join.ROUND);
        itemPaint.setColor(item.color);
        itemPaint.setStrokeWidth(item.width);
        if (item.path == null) item.path = buildVectorPath(item.points, item.closed);
        canvas.drawPath(item.path, itemPaint);
    }

    private static Path buildVectorPath(float[] pts, boolean closed) {
        Path path = new Path();
        int count = pts.length / 6;
        if (count <= 0) return path;
        path.moveTo(pts[0], pts[1]);
        for (int i = 0; i < count - 1; i++) {
            int a = i * 6;
            int b = (i + 1) * 6;
            path.cubicTo(pts[a] + pts[a + 4], pts[a + 1] + pts[a + 5],
                    pts[b] + pts[b + 2], pts[b + 1] + pts[b + 3],
                    pts[b], pts[b + 1]);
        }
        if (closed && count > 1) {
            int a = (count - 1) * 6;
            path.cubicTo(pts[a] + pts[a + 4], pts[a + 1] + pts[a + 5],
                    pts[2], pts[3], pts[0], pts[1]);
            path.close();
        }
        return path;
    }

    private void drawVectorDraft(Canvas canvas) {
        if (vectorDraft.isEmpty() && !vectorPlacing) return;
        float[] pts;
        if (vectorPlacing) {
            pts = new float[vectorDraft.size() + 6];
            for (int i = 0; i < vectorDraft.size(); i++) pts[i] = vectorDraft.get(i);
            int base = vectorDraft.size();
            pts[base] = vectorAnchorX;
            pts[base + 1] = vectorAnchorY;
            pts[base + 2] = -vectorHandleDX;
            pts[base + 3] = -vectorHandleDY;
            pts[base + 4] = vectorHandleDX;
            pts[base + 5] = vectorHandleDY;
        } else {
            pts = floatsOf(vectorDraft);
        }
        if (pts.length >= 12) {
            itemPaint.setStyle(Paint.Style.STROKE);
            itemPaint.setStrokeCap(Paint.Cap.ROUND);
            itemPaint.setStrokeJoin(Paint.Join.ROUND);
            itemPaint.setColor(currentColor);
            itemPaint.setStrokeWidth(dp(2.2f));
            canvas.drawPath(buildVectorPath(pts, false), itemPaint);
        }
        Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        handlePaint.setColor(getResources().getColor(R.color.accent));
        handlePaint.setStyle(Paint.Style.STROKE);
        handlePaint.setStrokeWidth(dp(1.2f) / scale);
        Paint pointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pointPaint.setColor(getResources().getColor(R.color.accent));
        pointPaint.setStyle(Paint.Style.FILL);
        for (int i = 0; i + 5 < pts.length; i += 6) {
            float ax = pts[i];
            float ay = pts[i + 1];
            float inX = ax + pts[i + 2];
            float inY = ay + pts[i + 3];
            float outX = ax + pts[i + 4];
            float outY = ay + pts[i + 5];
            if (pts[i + 2] != 0f || pts[i + 3] != 0f) {
                canvas.drawLine(ax, ay, inX, inY, handlePaint);
                canvas.drawCircle(inX, inY, dp(2.5f) / scale, pointPaint);
            }
            if (pts[i + 4] != 0f || pts[i + 5] != 0f) {
                canvas.drawLine(ax, ay, outX, outY, handlePaint);
                canvas.drawCircle(outX, outY, dp(2.5f) / scale, pointPaint);
            }
            canvas.drawCircle(ax, ay, dp(4f) / scale, pointPaint);
        }
    }

    private void drawText(Canvas canvas, NoteItem item) {
        if (item.text == null || item.text.isEmpty()) return;
        textPaint.setColor(item.color);
        textPaint.setTextSize(item.fontSize);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        Paint.FontMetrics metrics = textPaint.getFontMetrics();
        float lineHeight = (metrics.descent - metrics.ascent) * 1.2f;
        String[] lines = item.text.split("\n", -1);
        float baseline = item.y1 - metrics.ascent;
        for (String line : lines) {
            canvas.drawText(line, item.x1, baseline, textPaint);
            baseline += lineHeight;
        }
    }

    private void startActiveItem(float worldX, float worldY) {
        NoteItem item = new NoteItem();
        item.color = currentColor;
        if (tool == Tool.SHAPE) {
            item.type = "shape";
            item.shape = shapeKind.name().toLowerCase(Locale.ROOT);
            item.width = dp(2.4f);
            item.x1 = worldX;
            item.y1 = worldY;
            item.x2 = worldX;
            item.y2 = worldY;
        } else {
            item.type = "stroke";
            item.tool = tool == Tool.HIGHLIGHTER ? "highlighter"
                    : (tool == Tool.PENCIL ? "pencil" : "pen");
            item.width = tool == Tool.HIGHLIGHTER ? dp(18f)
                    : (tool == Tool.PENCIL ? dp(1.8f) : dp(3.4f));
            activePoints.clear();
            activePoints.add(worldX);
            activePoints.add(worldY);
            item.points = floatsOf(activePoints);
            item.path = buildPath(item.points);
        }
        activeItem = item;
    }

    private void updateActiveItem(float worldX, float worldY) {
        if (activeItem == null) return;
        if ("shape".equals(activeItem.type)) {
            activeItem.x2 = worldX;
            activeItem.y2 = worldY;
        } else {
            float lastX = activePoints.get(activePoints.size() - 2);
            float lastY = activePoints.get(activePoints.size() - 1);
            float dx = worldX - lastX;
            float dy = worldY - lastY;
            float min = 1.5f;
            if (dx * dx + dy * dy < min * min) return;
            activePoints.add(worldX);
            activePoints.add(worldY);
            activeItem.points = floatsOf(activePoints);
            activeItem.path = buildPath(activeItem.points);
        }
    }

    private static float[] floatsOf(List<Float> values) {
        float[] result = new float[values.size()];
        for (int i = 0; i < values.size(); i++) result[i] = values.get(i);
        return result;
    }

    private void finishActiveItem() {
        if (activeItem == null) return;
        NoteItem item = activeItem;
        activeItem = null;
        activePoints.clear();
        if ("shape".equals(item.type)) {
            float dx = item.x2 - item.x1;
            float dy = item.y2 - item.y1;
            if (dx * dx + dy * dy < dp(2f) * dp(2f)) {
                invalidate();
                return;
            }
        }
        commit(item);
    }

    private void cancelActiveGesture() {
        activeItem = null;
        activePoints.clear();
        panning = false;
        transforming = false;
        ignoreUntilUp = false;
        vectorPlacing = false;
        vectorCloseOnUp = false;
        if (erasing && eraseSnapshot != null && eraseChanged) {
            items.clear();
            items.addAll(eraseSnapshot);
        }
        erasing = false;
        eraseSnapshot = null;
        eraseChanged = false;
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        invalidate();
    }

    private void finishEraseGesture() {
        erasing = false;
        if (eraseSnapshot != null && eraseChanged) {
            undoStack.add(eraseSnapshot);
            if (undoStack.size() > MAX_UNDO) undoStack.remove(0);
            redoStack.clear();
            notifyChanged();
        }
        eraseSnapshot = null;
        eraseChanged = false;
    }

    private void finishVectorDraft(boolean closed) {
        vectorPlacing = false;
        vectorCloseOnUp = false;
        if (vectorDraft.size() < 12) {
            vectorDraft.clear();
            invalidate();
            notifyChanged();
            return;
        }
        NoteItem item = new NoteItem();
        item.type = "vector";
        item.color = currentColor;
        item.width = dp(2.4f);
        item.closed = closed;
        item.points = floatsOf(vectorDraft);
        item.path = buildVectorPath(item.points, item.closed);
        vectorDraft.clear();
        commit(item);
    }

    private void startTransform(MotionEvent event) {
        if (event.getPointerCount() < 2) return;
        float x0 = event.getX(0);
        float y0 = event.getY(0);
        float x1 = event.getX(1);
        float y1 = event.getY(1);
        transformPrevMidX = (x0 + x1) / 2f;
        transformPrevMidY = (y0 + y1) / 2f;
        double dx = x1 - x0;
        double dy = y1 - y0;
        transformPrevDist = (float) Math.sqrt(dx * dx + dy * dy);
        transforming = true;
        activeItem = null;
        activePoints.clear();
        panning = false;
        vectorPlacing = false;
        vectorCloseOnUp = false;
        if (erasing) finishEraseGesture();
    }

    private void handleTransform(MotionEvent event) {
        if (event.getPointerCount() < 2) return;
        float x0 = event.getX(0);
        float y0 = event.getY(0);
        float x1 = event.getX(1);
        float y1 = event.getY(1);
        float midX = (x0 + x1) / 2f;
        float midY = (y0 + y1) / 2f;
        double dx = x1 - x0;
        double dy = y1 - y0;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (transformPrevDist > 0f && dist > 0f) {
            float worldMidX = (transformPrevMidX - offsetX) / scale;
            float worldMidY = (transformPrevMidY - offsetY) / scale;
            float newScale = Math.max(MIN_SCALE, Math.min(MAX_SCALE,
                    scale * (dist / transformPrevDist)));
            scale = newScale;
            offsetX = midX - worldMidX * scale;
            offsetY = midY - worldMidY * scale;
        }
        transformPrevMidX = midX;
        transformPrevMidY = midY;
        transformPrevDist = dist;
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (previewMode) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            cancelActiveGesture();
            activePointerId = event.getPointerId(0);
            downX = lastX = event.getX();
            downY = lastY = event.getY();
            moved = false;
            if (tool == Tool.PAN) {
                panning = true;
            } else if (tool == Tool.ERASER) {
                erasing = true;
                eraseSnapshot = new ArrayList<>(items);
                eraseChanged = false;
                eraserScreenX = downX;
                eraserScreenY = downY;
                eraserWorldX = eraserLastWorldX = screenToWorldX(downX);
                eraserWorldY = eraserLastWorldY = screenToWorldY(downY);
                eraseAt(eraserWorldX, eraserWorldY);
            } else if (tool == Tool.VECTOR) {
                startVectorTouch(downX, downY);
            } else if (tool != Tool.TEXT) {
                startActiveItem(screenToWorldX(downX), screenToWorldY(downY));
            }
            invalidate();
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            if (event.getPointerCount() >= 2) {
                startTransform(event);
                invalidate();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (transforming) {
                handleTransform(event);
                return true;
            }
            if (ignoreUntilUp) return true;
            int index = event.findPointerIndex(activePointerId);
            if (index < 0) return true;
            float x = event.getX(index);
            float y = event.getY(index);
            if (tool == Tool.PAN && panning) {
                offsetX += x - lastX;
                offsetY += y - lastY;
                lastX = x;
                lastY = y;
                invalidate();
                return true;
            }
            if (tool == Tool.ERASER && erasing) {
                eraserScreenX = x;
                eraserScreenY = y;
                eraserWorldX = screenToWorldX(x);
                eraserWorldY = screenToWorldY(y);
                eraseSegment(eraserLastWorldX, eraserLastWorldY, eraserWorldX, eraserWorldY);
                eraserLastWorldX = eraserWorldX;
                eraserLastWorldY = eraserWorldY;
                invalidate();
                return true;
            }
            if (tool == Tool.VECTOR) {
                if (vectorPlacing) {
                    float wx = screenToWorldX(x);
                    float wy = screenToWorldY(y);
                    float dx = wx - vectorAnchorX;
                    float dy = wy - vectorAnchorY;
                    if (Math.hypot(dx, dy) > 2f / scale) {
                        vectorHandleDX = dx;
                        vectorHandleDY = dy;
                    }
                    invalidate();
                }
                return true;
            }
            if (tool == Tool.TEXT) {
                if (Math.abs(x - downX) > touchSlop || Math.abs(y - downY) > touchSlop) {
                    moved = true;
                }
                return true;
            }
            if (activeItem != null) {
                updateActiveItem(screenToWorldX(x), screenToWorldY(y));
                invalidate();
            }
            lastX = x;
            lastY = y;
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_UP) {
            if (transforming) {
                transforming = false;
                ignoreUntilUp = true;
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            if (transforming) {
                transforming = false;
                ignoreUntilUp = false;
                return true;
            }
            if (ignoreUntilUp) {
                ignoreUntilUp = false;
                return true;
            }
            int index = event.findPointerIndex(activePointerId);
            float x = index >= 0 ? event.getX(index) : event.getX();
            float y = index >= 0 ? event.getY(index) : event.getY();
            if (tool == Tool.PAN) {
                panning = false;
            } else if (tool == Tool.ERASER && erasing) {
                eraserScreenX = x;
                eraserScreenY = y;
                finishEraseGesture();
            } else if (tool == Tool.VECTOR) {
                finishVectorTouch();
            } else if (tool == Tool.TEXT) {
                if (!moved && Math.abs(x - downX) <= touchSlop
                        && Math.abs(y - downY) <= touchSlop && listener != null) {
                    listener.onTextRequested(screenToWorldX(x), screenToWorldY(y));
                }
            } else {
                finishActiveItem();
            }
            activePointerId = MotionEvent.INVALID_POINTER_ID;
            lastX = x;
            lastY = y;
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            cancelActiveGesture();
            return true;
        }
        return true;
    }

    private void startVectorTouch(float screenX, float screenY) {
        float wx = screenToWorldX(screenX);
        float wy = screenToWorldY(screenY);
        if (vectorDraft.size() >= 12) {
            float firstX = vectorDraft.get(0);
            float firstY = vectorDraft.get(1);
            float dx = wx - firstX;
            float dy = wy - firstY;
            float closeRadius = dp(16f) / scale;
            if (dx * dx + dy * dy <= closeRadius * closeRadius) {
                vectorCloseOnUp = true;
                vectorPlacing = false;
                return;
            }
        }
        vectorCloseOnUp = false;
        vectorPlacing = true;
        vectorAnchorX = wx;
        vectorAnchorY = wy;
        vectorHandleDX = 0f;
        vectorHandleDY = 0f;
    }

    private void finishVectorTouch() {
        if (vectorCloseOnUp) {
            vectorCloseOnUp = false;
            finishVectorDraft(true);
            return;
        }
        if (!vectorPlacing) return;
        vectorPlacing = false;
        vectorDraft.add(vectorAnchorX);
        vectorDraft.add(vectorAnchorY);
        vectorDraft.add(-vectorHandleDX);
        vectorDraft.add(-vectorHandleDY);
        vectorDraft.add(vectorHandleDX);
        vectorDraft.add(vectorHandleDY);
        vectorHandleDX = 0f;
        vectorHandleDY = 0f;
        invalidate();
        notifyChanged();
    }

    private void eraseSegment(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        int steps = Math.max(1, (int) Math.ceil(dist / Math.max(1f, dp(6f) / scale)));
        for (int i = 1; i <= steps; i++) {
            float t = i / (float) steps;
            eraseAt(x1 + dx * t, y1 + dy * t);
        }
    }

    private void eraseAt(float wx, float wy) {
        float tolerance = dp(13f) / scale;
        boolean changed = false;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (hitItem(items.get(i), wx, wy, tolerance)) {
                items.remove(i);
                changed = true;
            }
        }
        if (changed) {
            eraseChanged = true;
            invalidate();
        }
    }

    private boolean hitItem(NoteItem item, float x, float y, float tolerance) {
        if (item == null || item.type == null) return false;
        if ("text".equals(item.type)) {
            if (item.text == null) return false;
            textPaint.setTextSize(item.fontSize);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            String[] lines = item.text.split("\n", -1);
            float maxWidth = 0f;
            for (String line : lines) maxWidth = Math.max(maxWidth, textPaint.measureText(line));
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float height = Math.max(1, lines.length) * (fm.descent - fm.ascent) * 1.2f;
            return x >= item.x1 - tolerance && x <= item.x1 + maxWidth + tolerance
                    && y >= item.y1 - tolerance && y <= item.y1 + height + tolerance;
        }
        if ("stroke".equals(item.type)) {
            if (item.points == null || item.points.length < 2) return false;
            float radius = tolerance + item.width / 2f;
            if (item.points.length == 2) {
                return distSq(x, y, item.points[0], item.points[1]) <= radius * radius;
            }
            for (int i = 0; i + 3 < item.points.length; i += 2) {
                if (segmentDistSq(x, y, item.points[i], item.points[i + 1],
                        item.points[i + 2], item.points[i + 3]) <= radius * radius) {
                    return true;
                }
            }
            return false;
        }
        if ("shape".equals(item.type)) {
            float radius = tolerance + item.width / 2f;
            if ("line".equals(item.shape) || "arrow".equals(item.shape)) {
                return segmentDistSq(x, y, item.x1, item.y1, item.x2, item.y2)
                        <= radius * radius;
            }
            float left = Math.min(item.x1, item.x2) - tolerance;
            float right = Math.max(item.x1, item.x2) + tolerance;
            float top = Math.min(item.y1, item.y2) - tolerance;
            float bottom = Math.max(item.y1, item.y2) + tolerance;
            return x >= left && x <= right && y >= top && y <= bottom;
        }
        if ("vector".equals(item.type)) {
            if (item.points == null || item.points.length < 12) return false;
            float radius = tolerance + item.width / 2f;
            int count = item.points.length / 6;
            for (int i = 0; i < count; i++) {
                int a = i * 6;
                int b = ((i + 1) % count) * 6;
                if (!item.closed && i == count - 1) break;
                float c1x = item.points[a] + item.points[a + 4];
                float c1y = item.points[a + 1] + item.points[a + 5];
                float c2x = item.points[b] + item.points[b + 2];
                float c2y = item.points[b + 1] + item.points[b + 3];
                float prevX = item.points[a];
                float prevY = item.points[a + 1];
                int steps = 14;
                for (int st = 1; st <= steps; st++) {
                    float t = st / (float) steps;
                    float mt = 1f - t;
                    float nx = mt * mt * mt * prevX + 3 * mt * mt * t * c1x
                            + 3 * mt * t * t * c2x + t * t * t * item.points[b];
                    float ny = mt * mt * mt * prevY + 3 * mt * mt * t * c1y
                            + 3 * mt * t * t * c2y + t * t * t * item.points[b + 1];
                    if (segmentDistSq(x, y, prevX, prevY, nx, ny) <= radius * radius) {
                        return true;
                    }
                    prevX = nx;
                    prevY = ny;
                }
            }
            return false;
        }
        return false;
    }

    private static float distSq(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2;
        float dy = y1 - y2;
        return dx * dx + dy * dy;
    }

    private static float segmentDistSq(float px, float py, float ax, float ay,
                                       float bx, float by) {
        float dx = bx - ax;
        float dy = by - ay;
        float len2 = dx * dx + dy * dy;
        if (len2 <= 0f) return distSq(px, py, ax, ay);
        float t = ((px - ax) * dx + (py - ay) * dy) / len2;
        t = Math.max(0f, Math.min(1f, t));
        float cx = ax + t * dx;
        float cy = ay + t * dy;
        return distSq(px, py, cx, cy);
    }

    // ---------------------------------------------------------------------
    // SVG export
    // ---------------------------------------------------------------------

    public String buildSvg() {
        float pad = dp(24f);
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG);
        measure.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        for (NoteItem item : items) includeSvgBounds(b, item, measure);
        if (b[0] == Float.MAX_VALUE) {
            b[0] = screenToWorldX(0f);
            b[1] = screenToWorldY(0f);
            b[2] = screenToWorldX(Math.max(1, getWidth()));
            b[3] = screenToWorldY(Math.max(1, getHeight()));
        }
        float minX = b[0] - pad;
        float minY = b[1] - pad;
        float maxX = b[2] + pad;
        float maxY = b[3] + pad;
        float width = Math.max(1f, maxX - minX);
        float height = Math.max(1f, maxY - minY);
        StringBuilder svg = new StringBuilder(8192);
        svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
                .append(svgNum(width)).append("\" height=\"").append(svgNum(height))
                .append("\" viewBox=\"").append(svgNum(minX)).append(' ')
                .append(svgNum(minY)).append(' ').append(svgNum(width)).append(' ')
                .append(svgNum(height)).append("\" data-canvas-background=\"")
                .append(background == null ? "DOTS" : background.name()).append("\">\n");
        String stateJson = serializeState();
        if (stateJson != null) {
            svg.append("<metadata id=\"esp-canvas-state\">")
                    .append(Base64.encodeToString(stateJson.getBytes(StandardCharsets.UTF_8),
                            Base64.NO_WRAP))
                    .append("</metadata>\n");
        }
        int bg = backgroundPaint.getColor();
        svg.append("<rect x=\"").append(svgNum(minX)).append("\" y=\"")
                .append(svgNum(minY)).append("\" width=\"").append(svgNum(width))
                .append("\" height=\"").append(svgNum(height)).append("\" fill=\"")
                .append(svgColor(bg)).append("\" fill-opacity=\"")
                .append(svgOpacity(Color.alpha(bg))).append("\"/>\n");
        if (background != null) {
            float spacing = dp(32f);
            int gridColor = getResources().getColor(R.color.text_secondary);
            int gridAlpha = background == Background.DOTS ? 70 : 55;
            svg.append("<defs><pattern id=\"canvas-bg\" width=\"").append(svgNum(spacing))
                    .append("\" height=\"").append(svgNum(spacing))
                    .append("\" patternUnits=\"userSpaceOnUse\">");
            if (background == Background.DOTS) {
                svg.append("<circle cx=\"0\" cy=\"0\" r=\"").append(svgNum(dp(1.2f)))
                        .append("\" fill=\"").append(svgColor(gridColor))
                        .append("\" fill-opacity=\"").append(svgOpacity(gridAlpha))
                        .append("\"/>");
            } else {
                float lineWidth = Math.max(1f, density * 0.8f);
                svg.append("<path d=\"M0,0 H").append(svgNum(spacing)).append("\" fill=\"none\" stroke=\"")
                        .append(svgColor(gridColor)).append("\" stroke-opacity=\"")
                        .append(svgOpacity(gridAlpha)).append("\" stroke-width=\"")
                        .append(svgNum(lineWidth)).append("\"/>");
                if (background == Background.GRID) {
                    svg.append("<path d=\"M0,0 V").append(svgNum(spacing))
                            .append("\" fill=\"none\" stroke=\"").append(svgColor(gridColor))
                            .append("\" stroke-opacity=\"").append(svgOpacity(gridAlpha))
                            .append("\" stroke-width=\"").append(svgNum(lineWidth))
                            .append("\"/>");
                }
            }
            svg.append("</pattern></defs>\n");
            svg.append("<rect x=\"").append(svgNum(minX)).append("\" y=\"")
                    .append(svgNum(minY)).append("\" width=\"").append(svgNum(width))
                    .append("\" height=\"").append(svgNum(height))
                    .append("\" fill=\"url(#canvas-bg)\"/>\n");
        }
        for (NoteItem item : items) appendSvgItem(svg, item);
        svg.append("</svg>\n");
        return svg.toString();
    }

    private void includeSvgBounds(float[] b, NoteItem item, Paint measure) {
        if (item == null || item.type == null) return;
        if ("stroke".equals(item.type) && item.points != null) {
            float pad = item.width / 2f;
            for (int i = 0; i + 1 < item.points.length; i += 2) {
                includePoint(b, item.points[i], item.points[i + 1], pad);
            }
        } else if ("shape".equals(item.type)) {
            float pad = item.width / 2f;
            includePoint(b, item.x1, item.y1, pad);
            includePoint(b, item.x2, item.y2, pad);
            if ("arrow".equals(item.shape)) {
                double angle = Math.atan2(item.y2 - item.y1, item.x2 - item.x1);
                float head = Math.max(dp(12f), item.width * 3.2f);
                float a1 = (float) (angle + Math.PI * 0.82);
                float a2 = (float) (angle - Math.PI * 0.82);
                includePoint(b, item.x2 + (float) Math.cos(a1) * head,
                        item.y2 + (float) Math.sin(a1) * head, pad);
                includePoint(b, item.x2 + (float) Math.cos(a2) * head,
                        item.y2 + (float) Math.sin(a2) * head, pad);
            }
        } else if ("vector".equals(item.type) && item.points != null) {
            float pad = item.width / 2f;
            for (int i = 0; i + 5 < item.points.length; i += 6) {
                includePoint(b, item.points[i], item.points[i + 1], pad);
                includePoint(b, item.points[i] + item.points[i + 2],
                        item.points[i + 1] + item.points[i + 3], pad);
                includePoint(b, item.points[i] + item.points[i + 4],
                        item.points[i + 1] + item.points[i + 5], pad);
            }
        } else if ("text".equals(item.type) && item.text != null && !item.text.isEmpty()) {
            measure.setTextSize(item.fontSize);
            Paint.FontMetrics fm = measure.getFontMetrics();
            float lineHeight = (fm.descent - fm.ascent) * 1.2f;
            String[] lines = item.text.split("\\n", -1);
            float maxWidth = 0f;
            for (String line : lines) maxWidth = Math.max(maxWidth, measure.measureText(line));
            b[0] = Math.min(b[0], item.x1);
            b[1] = Math.min(b[1], item.y1);
            b[2] = Math.max(b[2], item.x1 + maxWidth);
            b[3] = Math.max(b[3], item.y1 + Math.max(1, lines.length) * lineHeight);
        }
    }

    private static void includePoint(float[] b, float x, float y, float pad) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) return;
        b[0] = Math.min(b[0], x - pad);
        b[1] = Math.min(b[1], y - pad);
        b[2] = Math.max(b[2], x + pad);
        b[3] = Math.max(b[3], y + pad);
    }

    private void appendSvgItem(StringBuilder svg, NoteItem item) {
        if (item == null || item.type == null) return;
        if ("stroke".equals(item.type)) {
            if (item.points == null || item.points.length < 2) return;
            int alpha;
            if ("highlighter".equals(item.tool)) {
                alpha = 0x66;
            } else if ("pencil".equals(item.tool)) {
                alpha = Math.min(Color.alpha(item.color), 185);
            } else {
                alpha = Color.alpha(item.color);
            }
            String color = svgColor(item.color);
            if (item.points.length == 2) {
                svg.append("<circle cx=\"").append(svgNum(item.points[0]))
                        .append("\" cy=\"").append(svgNum(item.points[1]))
                        .append("\" r=\"").append(svgNum(item.width / 2f))
                        .append("\" fill=\"").append(color).append("\" fill-opacity=\"")
                        .append(svgOpacity(alpha)).append("\"/>\n");
                return;
            }
            String d = svgStrokePath(item.points);
            if (d.isEmpty()) return;
            appendSvgStroke(svg, d, color, alpha, item.width);
        } else if ("shape".equals(item.type)) {
            String color = svgColor(item.color);
            int alpha = Color.alpha(item.color);
            float left = Math.min(item.x1, item.x2);
            float right = Math.max(item.x1, item.x2);
            float top = Math.min(item.y1, item.y2);
            float bottom = Math.max(item.y1, item.y2);
            if ("rectangle".equals(item.shape)) {
                svg.append("<rect x=\"").append(svgNum(left)).append("\" y=\"")
                        .append(svgNum(top)).append("\" width=\"")
                        .append(svgNum(right - left)).append("\" height=\"")
                        .append(svgNum(bottom - top)).append("\" fill=\"none\" stroke=\"")
                        .append(color).append("\" stroke-opacity=\"")
                        .append(svgOpacity(alpha)).append("\" stroke-width=\"")
                        .append(svgNum(item.width))
                        .append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>\n");
            } else if ("ellipse".equals(item.shape)) {
                svg.append("<ellipse cx=\"").append(svgNum((left + right) / 2f))
                        .append("\" cy=\"").append(svgNum((top + bottom) / 2f))
                        .append("\" rx=\"").append(svgNum((right - left) / 2f))
                        .append("\" ry=\"").append(svgNum((bottom - top) / 2f))
                        .append("\" fill=\"none\" stroke=\"").append(color)
                        .append("\" stroke-opacity=\"").append(svgOpacity(alpha))
                        .append("\" stroke-width=\"").append(svgNum(item.width))
                        .append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>\n");
            } else {
                svg.append("<line x1=\"").append(svgNum(item.x1)).append("\" y1=\"")
                        .append(svgNum(item.y1)).append("\" x2=\"").append(svgNum(item.x2))
                        .append("\" y2=\"").append(svgNum(item.y2))
                        .append("\" stroke=\"").append(color).append("\" stroke-opacity=\"")
                        .append(svgOpacity(alpha)).append("\" stroke-width=\"")
                        .append(svgNum(item.width))
                        .append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>\n");
                if ("arrow".equals(item.shape)) {
                    double angle = Math.atan2(item.y2 - item.y1, item.x2 - item.x1);
                    float head = Math.max(dp(12f), item.width * 3.2f);
                    float a1 = (float) (angle + Math.PI * 0.82);
                    float a2 = (float) (angle - Math.PI * 0.82);
                    for (double a : new double[]{a1, a2}) {
                        svg.append("<line x1=\"").append(svgNum(item.x2))
                                .append("\" y1=\"").append(svgNum(item.y2))
                                .append("\" x2=\"").append(svgNum((float) (item.x2 + Math.cos(a) * head)))
                                .append("\" y2=\"").append(svgNum((float) (item.y2 + Math.sin(a) * head)))
                                .append("\" stroke=\"").append(color)
                                .append("\" stroke-opacity=\"").append(svgOpacity(alpha))
                                .append("\" stroke-width=\"").append(svgNum(item.width))
                                .append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>\n");
                    }
                }
            }
        } else if ("vector".equals(item.type)) {
            if (item.points == null || item.points.length < 12) return;
            String d = svgVectorPath(item.points, item.closed);
            if (d.isEmpty()) return;
            appendSvgStroke(svg, d, svgColor(item.color), Color.alpha(item.color), item.width);
        } else if ("text".equals(item.type) && item.text != null && !item.text.isEmpty()) {
            Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            text.setTextSize(item.fontSize);
            Paint.FontMetrics fm = text.getFontMetrics();
            float lineHeight = (fm.descent - fm.ascent) * 1.2f;
            float baseline = item.y1 - fm.ascent;
            String[] lines = item.text.split("\\n", -1);
            for (String line : lines) {
                svg.append("<text x=\"").append(svgNum(item.x1)).append("\" y=\"")
                        .append(svgNum(baseline)).append("\" font-family=\"sans-serif\" font-size=\"")
                        .append(svgNum(item.fontSize)).append("\" fill=\"")
                        .append(svgColor(item.color)).append("\" fill-opacity=\"")
                        .append(svgOpacity(Color.alpha(item.color)))
                        .append("\" xml:space=\"preserve\">").append(escapeXml(line))
                        .append("</text>\n");
                baseline += lineHeight;
            }
        }
    }

    private static void appendSvgStroke(StringBuilder svg, String d, String color,
                                        int alpha, float width) {
        svg.append("<path d=\"").append(d).append("\" fill=\"none\" stroke=\"")
                .append(color).append("\" stroke-opacity=\"").append(svgOpacity(alpha))
                .append("\" stroke-width=\"").append(svgNum(width))
                .append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>\n");
    }

    private static String svgStrokePath(float[] pts) {
        int count = pts.length / 2;
        if (count <= 0) return "";
        StringBuilder d = new StringBuilder();
        d.append("M").append(svgNum(pts[0])).append(' ').append(svgNum(pts[1]));
        if (count == 1) return d.toString();
        for (int i = 1; i < count - 1; i++) {
            float x = pts[i * 2];
            float y = pts[i * 2 + 1];
            float nx = pts[(i + 1) * 2];
            float ny = pts[(i + 1) * 2 + 1];
            d.append(" Q").append(svgNum(x)).append(' ').append(svgNum(y)).append(' ')
                    .append(svgNum((x + nx) / 2f)).append(' ').append(svgNum((y + ny) / 2f));
        }
        d.append(" L").append(svgNum(pts[(count - 1) * 2])).append(' ')
                .append(svgNum(pts[(count - 1) * 2 + 1]));
        return d.toString();
    }

    private static String svgVectorPath(float[] pts, boolean closed) {
        int count = pts.length / 6;
        if (count <= 0) return "";
        StringBuilder d = new StringBuilder();
        d.append("M").append(svgNum(pts[0])).append(' ').append(svgNum(pts[1]));
        for (int i = 0; i < count - 1; i++) {
            int a = i * 6;
            int b = (i + 1) * 6;
            d.append(" C").append(svgNum(pts[a] + pts[a + 4])).append(' ')
                    .append(svgNum(pts[a + 1] + pts[a + 5])).append(' ')
                    .append(svgNum(pts[b] + pts[b + 2])).append(' ')
                    .append(svgNum(pts[b + 1] + pts[b + 3])).append(' ')
                    .append(svgNum(pts[b])).append(' ').append(svgNum(pts[b + 1]));
        }
        if (closed && count > 1) {
            int a = (count - 1) * 6;
            d.append(" C").append(svgNum(pts[a] + pts[a + 4])).append(' ')
                    .append(svgNum(pts[a + 1] + pts[a + 5])).append(' ')
                    .append(svgNum(pts[2])).append(' ').append(svgNum(pts[3])).append(' ')
                    .append(svgNum(pts[0])).append(' ').append(svgNum(pts[1])).append(" Z");
        }
        return d.toString();
    }

    private static String svgColor(int color) {
        return String.format(Locale.US, "#%06X", color & 0x00FFFFFF);
    }

    private static String svgOpacity(int alpha) {
        return String.format(Locale.US, "%.3f", Math.max(0, Math.min(255, alpha)) / 255f);
    }

    private static String svgNum(float value) {
        if (!Float.isFinite(value)) return "0";
        String s = String.format(Locale.US, "%.2f", value);
        if (s.indexOf('.') >= 0) {
            s = s.replaceAll("0+$", "");
            s = s.replaceAll("\\.$", "");
        }
        return "-0".equals(s) ? "0" : s;
    }

    private static String escapeXml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    // ---------------------------------------------------------------------
    // Persistence
    // ---------------------------------------------------------------------

    public void setPreviewMode(boolean value) {
        previewMode = value;
        if (value) {
            setFocusable(false);
            setClickable(false);
        }
        invalidate();
    }

    public boolean restoreFromSvg(String svg) {
        if (svg != null) {
            String open = "<metadata id=\"esp-canvas-state\">";
            String close = "</metadata>";
            int start = svg.indexOf(open);
            if (start >= 0) {
                int end = svg.indexOf(close, start + open.length());
                if (end > start) {
                    try {
                        String encoded = svg.substring(start + open.length(), end).trim();
                        byte[] data = Base64.decode(encoded, Base64.DEFAULT);
                        if (restoreState(new String(data, StandardCharsets.UTF_8))) {
                            return true;
                        }
                    } catch (Exception ignored) {
                        // Fall through to an empty canvas.
                    }
                }
            }
        }
        items.clear();
        undoStack.clear();
        redoStack.clear();
        parseBackgroundFromSvg(svg);
        scale = 1f;
        offsetX = dp(24f);
        offsetY = dp(24f);
        stateRestored = true;
        invalidate();
        return true;
    }

    private void parseBackgroundFromSvg(String svg) {
        background = Background.DOTS;
        if (svg == null) return;
        int marker = svg.indexOf("data-canvas-background=\"");
        if (marker < 0) return;
        int start = marker + "data-canvas-background=\"".length();
        int end = svg.indexOf('"', start);
        if (end > start) {
            background = parseBackground(svg.substring(start, end));
        }
    }

    private float[] computeContentBounds() {
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG);
        measure.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        for (NoteItem item : items) includeSvgBounds(b, item, measure);
        if (b[0] == Float.MAX_VALUE) return null;
        return b;
    }

    private void drawPreview(Canvas canvas) {
        canvas.drawColor(backgroundPaint.getColor());
        float[] b = computeContentBounds();
        if (b == null) return;
        float viewW = getWidth();
        float viewH = getHeight();
        if (viewW <= 0f || viewH <= 0f) return;
        float contentW = Math.max(1f, b[2] - b[0]);
        float contentH = Math.max(1f, b[3] - b[1]);
        float fitScale = Math.max(viewW / contentW, viewH / contentH);
        float px = (viewW - contentW * fitScale) / 2f - b[0] * fitScale;
        float py = (viewH - contentH * fitScale) / 2f - b[1] * fitScale;
        float oldScale = scale;
        float oldOffsetX = offsetX;
        float oldOffsetY = offsetY;
        scale = fitScale;
        offsetX = px;
        offsetY = py;
        drawBackground(canvas);
        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);
        for (NoteItem item : items) drawItem(canvas, item);
        canvas.restore();
        scale = oldScale;
        offsetX = oldOffsetX;
        offsetY = oldOffsetY;
    }

    public String serializeState() {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("background", background.name());
            root.put("scale", (double) scale);
            root.put("offsetX", (double) offsetX);
            root.put("offsetY", (double) offsetY);
            JSONArray array = new JSONArray();
            for (NoteItem item : items) {
                JSONObject obj = new JSONObject();
                obj.put("type", item.type);
                if (item.tool != null) obj.put("tool", item.tool);
                if (item.shape != null) obj.put("shape", item.shape);
                if (item.text != null) obj.put("text", item.text);
                obj.put("color", item.color);
                obj.put("width", (double) item.width);
                obj.put("x1", (double) item.x1);
                obj.put("y1", (double) item.y1);
                obj.put("x2", (double) item.x2);
                obj.put("y2", (double) item.y2);
                obj.put("fontSize", (double) item.fontSize);
                obj.put("closed", item.closed);
                if (item.points != null) {
                    JSONArray points = new JSONArray();
                    for (float point : item.points) points.put((double) point);
                    obj.put("points", points);
                }
                array.put(obj);
            }
            root.put("items", array);
            return root.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    public boolean restoreState(String json) {
        if (json == null || json.trim().isEmpty()) return false;
        try {
            JSONObject root = new JSONObject(json);
            background = parseBackground(root.optString("background", "DOTS"));
            scale = (float) root.optDouble("scale", 1.0);
            if (!Float.isFinite(scale) || scale < MIN_SCALE || scale > MAX_SCALE) scale = 1f;
            offsetX = (float) root.optDouble("offsetX", dp(24));
            offsetY = (float) root.optDouble("offsetY", dp(24));
            JSONArray array = root.optJSONArray("items");
            items.clear();
            undoStack.clear();
            redoStack.clear();
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject obj = array.optJSONObject(i);
                    if (obj == null) continue;
                    NoteItem item = new NoteItem();
                    item.type = obj.optString("type", "stroke");
                    item.tool = obj.optString("tool", "pen");
                    item.shape = obj.optString("shape", "line");
                    item.text = obj.optString("text", "");
                    item.color = obj.optInt("color", currentColor);
                    item.width = (float) obj.optDouble("width", dp(3f));
                    item.x1 = (float) obj.optDouble("x1", 0);
                    item.y1 = (float) obj.optDouble("y1", 0);
                    item.x2 = (float) obj.optDouble("x2", 0);
                    item.y2 = (float) obj.optDouble("y2", 0);
                    item.fontSize = (float) obj.optDouble("fontSize", dp(18f));
                    item.closed = obj.optBoolean("closed", false);
                    JSONArray points = obj.optJSONArray("points");
                    if (points != null) {
                        item.points = new float[points.length()];
                        for (int p = 0; p < points.length(); p++) {
                            item.points[p] = (float) points.optDouble(p, 0);
                        }
                        if ("stroke".equals(item.type)) item.path = buildPath(item.points);
                        else if ("vector".equals(item.type)) {
                            item.path = buildVectorPath(item.points, item.closed);
                        }
                    }
                    items.add(item);
                }
            }
            stateRestored = true;
            invalidate();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static Background parseBackground(String value) {
        if (value == null) return Background.DOTS;
        try {
            return Background.valueOf(value);
        } catch (Exception ignored) {
            return Background.DOTS;
        }
    }

    private static final class NoteItem {
        String type;
        String tool;
        String shape;
        String text;
        int color;
        float width;
        float x1;
        float y1;
        float x2;
        float y2;
        float fontSize;
        float[] points;
        boolean closed;
        transient Path path;
    }
}
