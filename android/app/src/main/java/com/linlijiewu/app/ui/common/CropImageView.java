package com.linlijiewu.app.ui.common;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** 头像裁剪：图片可拖动、双指缩放、双击放大；正中是圆形取景框，圈外压暗。实际裁出的是圆的外接正方形。 */
public final class CropImageView extends View {
    private static final float DOUBLE_TAP = 2f;

    private final CropState state = new CropState();
    private final Matrix matrix = new Matrix();
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outside = new Path();
    private final ScaleGestureDetector scaler;
    private final GestureDetector gestures;
    private Bitmap bitmap;
    /** 旋转屏幕后要还原的位置 {centerX, centerY, zoom}，等图片和尺寸都就绪后生效。 */
    private float[] pending;

    public CropImageView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        shade.setColor(0xB3000000);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(0xFFFFFFFF);
        ring.setStrokeWidth(Ui.dp(context, 1.5f));
        scaler = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(@NonNull ScaleGestureDetector detector) {
                state.zoomBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                invalidate();
                return true;
            }
        });
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(@NonNull MotionEvent event) {
                return true;
            }

            @Override public boolean onScroll(@Nullable MotionEvent first, @NonNull MotionEvent current, float dx, float dy) {
                state.panBy(-dx, -dy);
                invalidate();
                return true;
            }

            @Override public boolean onDoubleTap(@NonNull MotionEvent event) {
                state.zoomBy(state.zoom() > 1.01f ? 1f / CropState.MAX_ZOOM : DOUBLE_TAP, event.getX(), event.getY());
                invalidate();
                return true;
            }
        });
    }

    public void setBitmap(Bitmap bitmap) {
        this.bitmap = bitmap;
        measure();
    }

    public boolean hasBitmap() {
        return bitmap != null && state.ready();
    }

    /** {centerX, centerY, zoom}，交给 {@link #restore} 还原。 */
    public float[] position() {
        return new float[]{state.centerX(), state.centerY(), state.zoom()};
    }

    public void restore(@Nullable float[] position) {
        pending = position;
        measure();
    }

    /** 裁剪框对应的图片区域 {left, top, size}。 */
    public int[] crop() {
        return state.crop();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        measure();
    }

    private void measure() {
        if (bitmap == null || getWidth() == 0 || getHeight() == 0) {
            return;
        }
        float frame = Math.max(1f, Math.min(getWidth(), getHeight()) - Ui.dp(getContext(), 32));
        state.setSize(getWidth(), getHeight(), frame, bitmap.getWidth(), bitmap.getHeight());
        if (pending != null && pending.length == 3) {
            state.restore(pending[0], pending[1], pending[2]);
            pending = null;
        }
        outside.reset();
        outside.setFillType(Path.FillType.EVEN_ODD);
        outside.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
        outside.addCircle(getWidth() / 2f, getHeight() / 2f, frame / 2f, Path.Direction.CW);
        invalidate();
    }

    @SuppressLint("ClickableViewAccessibility") // 只有拖动和缩放，没有点击动作
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!hasBitmap()) {
            return false;
        }
        scaler.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }

    @Override protected void onDraw(@NonNull Canvas canvas) {
        if (!hasBitmap()) {
            return;
        }
        matrix.setScale(state.scale(), state.scale());
        matrix.postTranslate(state.x(), state.y());
        canvas.drawBitmap(bitmap, matrix, image);
        canvas.drawPath(outside, shade);
        canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, state.frame() / 2f, ring);
    }
}
