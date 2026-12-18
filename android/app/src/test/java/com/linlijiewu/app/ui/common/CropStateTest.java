package com.linlijiewu.app.ui.common;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 头像裁剪：图片始终盖满裁剪框，裁出的区域是图片内的正方形。 */
public class CropStateTest {
    private static CropState state(float imageW, float imageH) {
        CropState state = new CropState();
        state.setSize(1000, 1600, 800, imageW, imageH);
        return state;
    }

    @Test
    public void startsCenteredTakingTheLargestSquare() {
        assertArrayEquals("横图取中间", new int[]{200, 0, 800}, state(1200, 800).crop());
        assertArrayEquals("竖图取中间", new int[]{0, 300, 600}, state(600, 1200).crop());
        assertArrayEquals("小图也放大到盖满", new int[]{0, 0, 100}, state(100, 100).crop());
    }

    @Test
    public void draggingMovesTheCropButNeverPastTheEdge() {
        CropState state = state(1200, 800);
        state.panBy(-150, 0);
        assertArrayEquals("图片左移 150，取景右移 150", new int[]{350, 0, 800}, state.crop());
        state.panBy(-5000, -5000);
        assertArrayEquals("最多移到右边缘", new int[]{400, 0, 800}, state.crop());
        state.panBy(9000, 9000);
        assertArrayEquals("最多移到左边缘", new int[]{0, 0, 800}, state.crop());
    }

    @Test
    public void zoomKeepsThePointUnderTheFingersAndStaysInRange() {
        CropState state = state(1200, 800);
        state.zoomBy(2f, 500, 800);
        assertArrayEquals("绕中心放大一倍，取中间一半", new int[]{400, 200, 400}, state.crop());
        state.zoomBy(100f, 500, 800);
        assertEquals(CropState.MAX_ZOOM, state.zoom(), 0.001f);
        state.panBy(-9000, -9000);
        int[] corner = state.crop();
        assertEquals(1200, corner[0] + corner[2]);
        assertEquals(800, corner[1] + corner[2]);
        state.zoomBy(0.0001f, 0, 0);
        assertEquals("不能缩到露出黑边", 1f, state.zoom(), 0.001f);
        int[] crop = state.crop();
        assertTrue(crop[0] >= 0 && crop[1] == 0 && crop[2] == 800 && crop[0] + crop[2] <= 1200);
    }

    /** 旋转屏幕后视图尺寸变了，取景位置按比例还原。 */
    @Test
    public void positionSurvivesAViewSizeChange() {
        CropState state = state(1200, 800);
        state.zoomBy(2f, 500, 800);
        state.panBy(-120, 60);
        int[] before = state.crop();
        float centerX = state.centerX(), centerY = state.centerY(), zoom = state.zoom();

        CropState rotated = new CropState();
        rotated.setSize(1600, 1000, 600, 1200, 800);
        rotated.restore(centerX, centerY, zoom);
        int[] after = rotated.crop();
        for (int i = 0; i < 3; i++) {
            assertEquals(before[i], after[i], 1);
        }
        rotated.restore(5f, -3f, 99f);
        int[] clamped = rotated.crop();
        assertTrue("异常的还原值也不会越界", clamped[0] + clamped[2] <= 1200 && clamped[1] == 0 && clamped[2] >= 1);
    }
}
