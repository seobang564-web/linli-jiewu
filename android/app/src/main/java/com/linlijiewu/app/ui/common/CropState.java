package com.linlijiewu.app.ui.common;

/**
 * 头像裁剪的缩放与平移计算。裁剪框是视图正中的正方形，图片可以拖动、缩放，但始终盖满裁剪框，
 * 所以裁出来的区域一定在图片内。zoom 以“刚好盖满裁剪框”为 1。纯 Java，便于单元测试。
 */
public final class CropState {
    static final float MAX_ZOOM = 5f;

    private float viewW, viewH, imageW, imageH;
    private float frame;
    private float cover = 1f;
    private float zoom = 1f;
    private float x, y;

    /** frame 为裁剪框边长（视图像素）。尺寸变化后回到居中、刚好盖满的状态。 */
    public void setSize(float viewW, float viewH, float frame, float imageW, float imageH) {
        this.viewW = viewW;
        this.viewH = viewH;
        this.frame = frame;
        this.imageW = imageW;
        this.imageH = imageH;
        cover = imageW > 0 && imageH > 0 ? frame / Math.min(imageW, imageH) : 1f;
        restore(0.5f, 0.5f, 1f);
    }

    public boolean ready() {
        return imageW > 0 && imageH > 0 && frame > 0;
    }

    /** 以视图坐标 (focusX, focusY) 为中心缩放，手指下的画面位置保持不动。 */
    public void zoomBy(float factor, float focusX, float focusY) {
        float next = Math.max(1f, Math.min(MAX_ZOOM, zoom * factor));
        float applied = next / zoom;
        x = focusX - (focusX - x) * applied;
        y = focusY - (focusY - y) * applied;
        zoom = next;
        clamp();
    }

    public void panBy(float dx, float dy) {
        x += dx;
        y += dy;
        clamp();
    }

    /** 恢复到“裁剪框中心对准图片的 (centerX, centerY) 处”，两者为 0–1 的比例；用于屏幕旋转后还原。 */
    public void restore(float centerX, float centerY, float zoom) {
        this.zoom = Math.max(1f, Math.min(MAX_ZOOM, zoom));
        x = viewW / 2f - centerX * imageW * scale();
        y = viewH / 2f - centerY * imageH * scale();
        clamp();
    }

    private void clamp() {
        float left = (viewW - frame) / 2f, top = (viewH - frame) / 2f;
        x = Math.min(left, Math.max(left + frame - imageW * scale(), x));
        y = Math.min(top, Math.max(top + frame - imageH * scale(), y));
    }

    /** 图片像素到视图像素的比例。 */
    public float scale() {
        return cover * zoom;
    }

    public float zoom() {
        return zoom;
    }

    public float x() {
        return x;
    }

    public float y() {
        return y;
    }

    public float frameLeft() {
        return (viewW - frame) / 2f;
    }

    public float frameTop() {
        return (viewH - frame) / 2f;
    }

    public float frame() {
        return frame;
    }

    public float centerX() {
        return imageW <= 0 ? 0.5f : (viewW / 2f - x) / (imageW * scale());
    }

    public float centerY() {
        return imageH <= 0 ? 0.5f : (viewH / 2f - y) / (imageH * scale());
    }

    /** 裁剪框对应的图片区域 {left, top, size}，整数像素，保证不超出图片。 */
    public int[] crop() {
        int limit = (int) Math.min(imageW, imageH);
        int size = Math.max(1, Math.min(limit, Math.round(frame / scale())));
        int left = Math.max(0, Math.min((int) imageW - size, Math.round((frameLeft() - x) / scale())));
        int top = Math.max(0, Math.min((int) imageH - size, Math.round((frameTop() - y) / scale())));
        return new int[]{left, top, size};
    }
}
