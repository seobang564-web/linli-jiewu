package com.linlijiewu.app.ui.common;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

/** 可双指缩放、双击放大、拖动查看的图片；单击交给 OnClickListener。 */
public final class ZoomImageView extends AppCompatImageView {
    private final ZoomState zoom = new ZoomState();
    private final Matrix matrix = new Matrix();
    private final ScaleGestureDetector scaler;
    private final GestureDetector gestures;

    public ZoomImageView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setScaleType(ScaleType.MATRIX);
        scaler = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(@NonNull ScaleGestureDetector detector) {
                zoom.zoomBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                apply();
                return true;
            }
        });
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(@NonNull MotionEvent event) {
                return true;
            }

            @Override public boolean onSingleTapConfirmed(@NonNull MotionEvent event) {
                return performClick();
            }

            @Override public boolean onDoubleTap(@NonNull MotionEvent event) {
                zoom.toggle(event.getX(), event.getY());
                apply();
                return true;
            }

            @Override public boolean onScroll(@Nullable MotionEvent first, @NonNull MotionEvent current, float dx, float dy) {
                if (!zoom.isZoomed()) {
                    return false;
                }
                zoom.panBy(-dx, -dy);
                apply();
                return true;
            }
        });
    }

    @SuppressLint("ClickableViewAccessibility") // 单击由手势识别后调用 performClick
    @Override public boolean onTouchEvent(MotionEvent event) {
        scaler.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }

    @Override public void setImageDrawable(@Nullable Drawable drawable) {
        super.setImageDrawable(drawable);
        measureImage();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        measureImage();
    }

    private void measureImage() {
        Drawable drawable = getDrawable();
        // 父类构造时也会走到 setImageDrawable，此时 zoom 尚未创建
        if (zoom == null || drawable == null || getWidth() == 0) {
            return;
        }
        zoom.setSize(getWidth(), getHeight(), drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight());
        apply();
    }

    private void apply() {
        matrix.setScale(zoom.drawScale(), zoom.drawScale());
        matrix.postTranslate(zoom.x(), zoom.y());
        setImageMatrix(matrix);
    }
}
