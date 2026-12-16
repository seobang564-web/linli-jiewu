package com.linlijiewu.app.ui.common;

/**
 * 看图页的缩放与平移计算：scale 以“完整显示”为 1，x、y 为图片左上角在视图中的位置。
 * 图片比视图小时居中，比视图大时边缘不会离开视图边界。纯 Java，便于单元测试。
 */
final class ZoomState {
    static final float MAX = 6f;
    static final float DOUBLE_TAP = 2.5f;

    private float viewW, viewH, imageW, imageH;
    private float fit = 1f;
    private float scale = 1f;
    private float x, y;

    void setSize(float viewW, float viewH, float imageW, float imageH) {
        this.viewW = viewW;
        this.viewH = viewH;
        this.imageW = imageW;
        this.imageH = imageH;
        fit = imageW > 0 && imageH > 0 ? Math.min(viewW / imageW, viewH / imageH) : 1f;
        reset();
    }

    void reset() {
        scale = 1f;
        clamp();
    }

    /** 以视图坐标 (focusX, focusY) 为中心缩放，手指下的画面位置保持不动。 */
    void zoomBy(float factor, float focusX, float focusY) {
        float next = Math.max(1f, Math.min(MAX, scale * factor));
        float applied = next / scale;
        x = focusX - (focusX - x) * applied;
        y = focusY - (focusY - y) * applied;
        scale = next;
        clamp();
    }

    void panBy(float dx, float dy) {
        x += dx;
        y += dy;
        clamp();
    }

    void toggle(float focusX, float focusY) {
        if (isZoomed()) {
            reset();
        } else {
            zoomBy(DOUBLE_TAP, focusX, focusY);
        }
    }

    private void clamp() {
        x = clamp(x, viewW, imageW * drawScale());
        y = clamp(y, viewH, imageH * drawScale());
    }

    private static float clamp(float value, float view, float content) {
        if (content <= view) {
            return (view - content) / 2f;
        }
        return Math.min(0f, Math.max(view - content, value));
    }

    boolean isZoomed() {
        return scale > 1.01f;
    }

    /** 图片像素到视图像素的实际比例。 */
    float drawScale() {
        return fit * scale;
    }

    float scale() {
        return scale;
    }

    float x() {
        return x;
    }

    float y() {
        return y;
    }
}
