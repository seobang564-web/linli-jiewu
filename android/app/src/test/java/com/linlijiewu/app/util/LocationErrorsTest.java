package com.linlijiewu.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.linlijiewu.app.R;
import com.linlijiewu.app.util.LocationErrors.Kind;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

public class LocationErrorsTest {
    @Test
    public void preflightChecksPermissionBeforeSystemSwitch() {
        assertEquals(Kind.NO_PERMISSION, LocationErrors.preflight(false, true));
        assertEquals(Kind.NO_PERMISSION, LocationErrors.preflight(false, false));
        assertEquals(Kind.SERVICE_OFF, LocationErrors.preflight(true, false));
        assertNull(LocationErrors.preflight(true, true));
    }

    @Test
    public void code12IsNotTreatedAsSwitchOffWhenSwitchIsOn() {
        // 高德错误码表：12 = 缺少定位权限
        assertEquals(Kind.NO_PERMISSION, LocationErrors.classify(12, false, true));
        // 系统开关确实关了才引导去系统定位设置
        assertEquals(Kind.SERVICE_OFF, LocationErrors.classify(12, true, false));
        // 权限、开关都正常仍报 12：提示核对应用权限，而不是跳系统定位开关
        assertEquals(Kind.PERMISSION_LIMITED, LocationErrors.classify(12, true, true));
    }

    @Test
    public void missingPermissionOrSwitchWinsOverOtherCodes() {
        assertEquals(Kind.NO_PERMISSION, LocationErrors.classify(13, false, true));
        assertEquals(Kind.SERVICE_OFF, LocationErrors.classify(4, true, false));
    }

    @Test
    public void afterFirstFixOnlyBlockingFailuresAreReported() {
        // 还没定位成功过：任何失败都提示
        for (Kind kind : Kind.values()) {
            assertTrue(kind.name(), LocationErrors.shouldReport(kind, false));
        }
        // 定位成功后中途关闭系统定位、收回权限：必须提示
        assertTrue(LocationErrors.shouldReport(LocationErrors.classify(12, true, false), true));
        assertTrue(LocationErrors.shouldReport(LocationErrors.classify(12, false, true), true));
        // 定位成功后的偶发网络、信号问题：保留上次位置，不打扰
        assertFalse(LocationErrors.shouldReport(LocationErrors.classify(13, true, true), true));
        assertFalse(LocationErrors.shouldReport(LocationErrors.classify(14, true, true), true));
        assertFalse(LocationErrors.shouldReport(LocationErrors.classify(12, true, true), true));
        assertFalse(LocationErrors.isBlocking(null));
    }

    @Test
    public void commonAmapCodesMapToActionableKinds() {
        for (int code : new int[]{4, 13, 18, 19}) {
            assertEquals("code " + code, Kind.NETWORK, LocationErrors.classify(code, true, true));
        }
        assertEquals(Kind.WEAK_SIGNAL, LocationErrors.classify(14, true, true));
        assertEquals(Kind.MOCKED, LocationErrors.classify(15, true, true));
        assertEquals(Kind.KEY_INVALID, LocationErrors.classify(7, true, true));
    }

    @Test
    public void unknownCodesFallBackToGenericHint() {
        for (int code : new int[]{-1, 0, 1, 6, 33, 999}) {
            assertEquals("code " + code, Kind.UNKNOWN, LocationErrors.classify(code, true, true));
        }
        assertEquals(R.string.location_error_unknown, LocationErrors.message(Kind.UNKNOWN));
    }

    @Test
    public void everyKindHasItsOwnMessage() {
        Set<Integer> seen = new HashSet<>();
        for (Kind kind : Kind.values()) {
            int message = LocationErrors.message(kind);
            assertNotEquals(0, message);
            assertTrue("duplicate message for " + kind, seen.add(message));
        }
    }
}
