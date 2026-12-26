package dev.dshgo.skydive;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import java.util.ArrayList;

/**
 * Transparent full-screen layer that the companion app uses for Skydive-style
 * annotations: line segments, arrows, rounded boxes and circles. Coordinates
 * are screen pixels and the layer never receives touches.
 */
public class AnnotationView extends View {
    private static final int MAX_SHAPES = 2000;
    private static final int DEFAULT_COLOR = Color.rgb(47, 140, 255);

    private final float density;
    private final ArrayList<Shape> shapes = new ArrayList<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private static final class Shape {
        int type;
        float x1;
        float y1;
        float x2;
        float y2;
        float radius;
        float width;
        int color;
    }

    private static final int TYPE_LINE = 1;
    private static final int TYPE_ARROW = 2;
    private static final int TYPE_RECT = 3;
    private static final int TYPE_CIRCLE = 4;

    public AnnotationView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        setLayerType(LAYER_TYPE_HARDWARE, null);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        shadow.setStyle(Paint.Style.STROKE);
        shadow.setStrokeCap(Paint.Cap.ROUND);
        shadow.setStrokeJoin(Paint.Join.ROUND);
        shadow.setColor(0x66000000);
    }

    private Shape base(int type, int color, float width) {
        Shape shape = new Shape();
        shape.type = type;
        shape.color = color;
        shape.width = Math.max(1f, width);
        return shape;
    }

    public void addLine(float x1, float y1, float x2, float y2, int color, float width) {
        Shape s = base(TYPE_LINE, color, width);
        s.x1 = x1;
        s.y1 = y1;
        s.x2 = x2;
        s.y2 = y2;
        add(s);
    }

    public void addArrow(float x1, float y1, float x2, float y2, int color, float width) {
        Shape s = base(TYPE_ARROW, color, width);
        s.x1 = x1;
        s.y1 = y1;
        s.x2 = x2;
        s.y2 = y2;
        add(s);
    }

    public void addRect(float x1, float y1, float x2, float y2, int color, float width) {
        Shape s = base(TYPE_RECT, color, width);
        s.x1 = x1;
        s.y1 = y1;
        s.x2 = x2;
        s.y2 = y2;
        add(s);
    }

    public void addCircle(float cx, float cy, float radius, int color, float width) {
        Shape s = base(TYPE_CIRCLE, color, width);
        s.x1 = cx;
        s.y1 = cy;
        s.radius = Math.max(1f, radius);
        add(s);
    }

    private void add(Shape shape) {
        if (shapes.size() >= MAX_SHAPES) shapes.remove(0);
        shapes.add(shape);
        invalidate();
    }

    public void clear() {
        if (!shapes.isEmpty()) {
            shapes.clear();
            invalidate();
        }
    }

    private float dp(float value) {
        return value * density;
    }

    private int alphaColor(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        for (Shape s : shapes) {
            final float w = Math.max(1f, s.width * density);
            stroke.setColor(s.color);
            stroke.setStrokeWidth(w);
            shadow.setStrokeWidth(w + dp(4f));
            fill.setColor(alphaColor(s.color, 36));
            if (s.type == TYPE_LINE || s.type == TYPE_ARROW) {
                path.reset();
                path.moveTo(s.x1, s.y1);
                path.lineTo(s.x2, s.y2);
                canvas.drawPath(path, shadow);
                canvas.drawPath(path, stroke);
                if (s.type == TYPE_ARROW) {
                    drawArrowHead(canvas, s, w);
                }
            } else if (s.type == TYPE_RECT) {
                float left = Math.min(s.x1, s.x2);
                float right = Math.max(s.x1, s.x2);
                float top = Math.min(s.y1, s.y2);
                float bottom = Math.max(s.y1, s.y2);
                float corner = dp(8f);
                rect.set(left, top, right, bottom);
                path.reset();
                path.addRoundRect(rect, corner, corner, Path.Direction.CW);
                canvas.drawPath(path, fill);
                canvas.drawPath(path, shadow);
                canvas.drawPath(path, stroke);
            } else if (s.type == TYPE_CIRCLE) {
                canvas.drawCircle(s.x1, s.y1, s.radius, fill);
                canvas.drawCircle(s.x1, s.y1, s.radius, shadow);
                canvas.drawCircle(s.x1, s.y1, s.radius, stroke);
            }
        }
    }

    private void drawArrowHead(Canvas canvas, Shape s, float strokeWidth) {
        final float dx = s.x2 - s.x1;
        final float dy = s.y2 - s.y1;
        final float length = (float) Math.hypot(dx, dy);
        if (length < 1f) return;
        final float head = Math.max(dp(15f), strokeWidth * 2.2f);
        final float angle = (float) Math.atan2(dy, dx);
        final float spread = (float) (Math.PI / 6.0);
        final float x3 = s.x2 - head * (float) Math.cos(angle - spread);
        final float y3 = s.y2 - head * (float) Math.sin(angle - spread);
        final float x4 = s.x2 - head * (float) Math.cos(angle + spread);
        final float y4 = s.y2 - head * (float) Math.sin(angle + spread);
        path.reset();
        path.moveTo(x3, y3);
        path.lineTo(s.x2, s.y2);
        path.lineTo(x4, y4);
        canvas.drawPath(path, shadow);
        canvas.drawPath(path, stroke);
    }
}
