package com.linlijiewu.app.ui.common;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ZoomStateTest {
    private static ZoomState state() {
        ZoomState zoom = new ZoomState();
        zoom.setSize(1000, 2000, 500, 250);
        return zoom;
    }

    @Test
    public void startsFittedAndCentered() {
        ZoomState zoom = state();
        assertEquals(2f, zoom.drawScale(), 0.001f);
        assertEquals(0f, zoom.x(), 0.001f);
        assertEquals(750f, zoom.y(), 0.001f);
        assertFalse(zoom.isZoomed());
    }

    @Test
    public void zoomKeepsTheFocusedPointInPlace() {
        ZoomState zoom = state();
        float imageX = (300 - zoom.x()) / zoom.drawScale();
        zoom.zoomBy(2f, 300, 1000);
        assertEquals(imageX, (300 - zoom.x()) / zoom.drawScale(), 0.01f);
        assertTrue(zoom.isZoomed());
    }

    @Test
    public void scaleIsLimitedAndNeverSmallerThanFit() {
        ZoomState zoom = state();
        zoom.zoomBy(100f, 500, 1000);
        assertEquals(ZoomState.MAX, zoom.scale(), 0.001f);
        zoom.zoomBy(0.0001f, 500, 1000);
        assertEquals(1f, zoom.scale(), 0.001f);
        assertEquals(0f, zoom.x(), 0.001f);
        assertEquals(750f, zoom.y(), 0.001f);
    }

    @Test
    public void panningStopsAtTheImageEdges() {
        ZoomState zoom = state();
        zoom.zoomBy(2f, 500, 1000);
        zoom.panBy(99999, 99999);
        assertEquals(0f, zoom.x(), 0.001f);
        // 高度 1000 仍小于视图 2000，竖直方向保持居中
        assertEquals(500f, zoom.y(), 0.001f);
        zoom.panBy(-99999, 0);
        assertEquals(-1000f, zoom.x(), 0.001f);
    }

    @Test
    public void doubleTapTogglesBetweenFitAndEnlarged() {
        ZoomState zoom = state();
        zoom.toggle(500, 1000);
        assertEquals(ZoomState.DOUBLE_TAP, zoom.scale(), 0.001f);
        zoom.toggle(500, 1000);
        assertEquals(1f, zoom.scale(), 0.001f);
    }
}
