package dev.dshgo.skydive;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * A pointer shaped like the arrow in DSH Go's own Skydive pointer: a rounded
 * white-edged, accent-filled vector with a soft shadow. A second, larger
 * transparent margin gives click rings room around the tip.
 */
public class CursorView extends View {
    public static final int SIZE_DP = 56;
    public static final int TIP_DP = 28;

    private static final int ACCENT = Color.rgb(47, 140, 255);
    private static final int RIGHT_ACCENT = Color.rgb(255, 152, 0);

    private final float density;
    private final float tipX;
    private final float tipY;
    private final Path arrow = new Path();
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int accent = ACCENT;
    private final Paint ripple = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float pulse = 0f;
    private boolean rightPulse = false;
    private ValueAnimator animator;

    public CursorView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        tipX = dp(TIP_DP);
        tipY = dp(TIP_DP);
        setLayerType(LAYER_TYPE_HARDWARE, null);

        // Same vector geometry as DSH Go's SkydivePointerView arrow.
        final float o = TIP_DP * density;
        arrow.moveTo(o, o);
        arrow.lineTo(o + 6.2f * density, o + 19.4f * density);
        arrow.lineTo(o + 9.9f * density, o + 11.6f * density);
        arrow.lineTo(o + 18f * density, o + 8.4f * density);
        arrow.close();

        final CornerPathEffect round = new CornerPathEffect(3.2f * density);
        edge.setStyle(Paint.Style.FILL_AND_STROKE);
        edge.setStrokeWidth(4.2f * density);
        edge.setStrokeJoin(Paint.Join.ROUND);
        edge.setPathEffect(round);
        edge.setColor(Color.WHITE);
        edge.setShadowLayer(5f * density, 0f, 2f * density, 0x4D000000);

        body.setPathEffect(round);
        body.setColor(accent);

        ripple.setStyle(Paint.Style.STROKE);
        ripple.setStrokeWidth(2.4f * density);
        ripple.setStrokeCap(Paint.Cap.ROUND);

        setPivotX(tipX);
        setPivotY(tipY);
    }

    private float dp(float value) {
        return value * density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (pulse > 0f) {
            ripple.setColor(accent);
            ripple.setAlpha(Math.round((1f - pulse) * 190f));
            canvas.drawCircle(tipX, tipY, dp(5) + pulse * dp(21), ripple);
        }
        canvas.drawPath(arrow, edge);
        canvas.drawPath(arrow, body);
    }

    public void setAccentColor(int color) {
        accent = Color.rgb(Color.red(color), Color.green(color), Color.blue(color));
        body.setColor(accent);
        invalidate();
    }

    public void pulse(boolean right) {
        rightPulse = right;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(right ? 520 : 420);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                pulse = (Float) animation.getAnimatedValue();
                // A small press inward while the click ring expands.
                final float scale = 1f - 0.10f * (float) Math.sin(Math.PI * pulse);
                setScaleX(scale);
                setScaleY(scale);
                invalidate();
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                pulse = 0f;
                setScaleX(1f);
                setScaleY(1f);
                invalidate();
                animator = null;
            }
        });
        animator.start();
    }

    public void cancelPulse() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        pulse = 0f;
        setScaleX(1f);
        setScaleY(1f);
        invalidate();
    }
}
