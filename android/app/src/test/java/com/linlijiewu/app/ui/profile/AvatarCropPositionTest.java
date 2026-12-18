package com.linlijiewu.app.ui.profile;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

/** 头像裁剪页重建时保存哪一份取景位置。 */
public class AvatarCropPositionTest {
    private final float[] live = {0.3f, 0.6f, 2f};
    private final float[] restoring = {0.5f, 0.5f, 1f};

    @Test
    public void usesLivePositionOnceTheViewIsReady() {
        assertSame(live, AvatarCropActivity.position(live, restoring));
        assertSame(live, AvatarCropActivity.position(live, null));
    }

    /** 图片还在重新解码时再旋转一次：上一轮的位置必须原样带下去。 */
    @Test
    public void keepsThePendingPositionWhileTheImageIsStillDecoding() {
        assertSame(restoring, AvatarCropActivity.position(null, restoring));
        assertNull("第一次打开还没取景，没有可保存的", AvatarCropActivity.position(null, null));
    }
}
