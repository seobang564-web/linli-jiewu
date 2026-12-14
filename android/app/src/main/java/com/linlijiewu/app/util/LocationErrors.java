package com.linlijiewu.app.util;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import com.linlijiewu.app.R;

/**
 * 定位失败 → 用户能看懂、能照着做的提示。
 * 原来直接显示“定位失败（错误码 N）：英文/技术描述”，用户不知道该怎么办；
 * 这里结合高德错误码、应用定位权限和系统定位开关判断原因，错误码保留在括号里方便反馈问题。
 * 纯 Java，便于单元测试。错误码含义见高德定位 SDK 错误码表
 * （https://lbs.amap.com/api/android-location-sdk/guide/utilities/errorcode）。
 */
public final class LocationErrors {
    private LocationErrors() {
    }

    public enum Kind {
        /** 应用没有定位权限（高德错误码 12 的官方含义），引导授权。 */
        NO_PERMISSION,
        /** 已授权，但系统定位开关关闭，引导去系统定位设置。 */
        SERVICE_OFF,
        /** 错误码 12，但权限和系统开关都正常：多为只给了“大致位置”或被系统限制，提示核对应用权限。 */
        PERMISSION_LIMITED,
        /** 4 请求服务器异常、13 无 Wi-Fi/基站且 GPS 不可用、18 飞行模式且关了 Wi-Fi、19 无 SIM 卡且关了 Wi-Fi。 */
        NETWORK,
        /** 14：GPS 信号差。 */
        WEAK_SIGNAL,
        /** 15：定位结果被模拟（系统层面的模拟位置应用）。 */
        MOCKED,
        /** 7：Key 鉴权失败，通常是 Key 与包名/签名 SHA1 不匹配。 */
        KEY_INVALID,
        UNKNOWN
    }

    /**
     * 开始定位前、从系统设置返回时的检查：先看应用权限，再看系统定位开关。
     * 两者都满足返回 null，可以开始定位。
     */
    @Nullable
    public static Kind preflight(boolean hasPermission, boolean serviceEnabled) {
        if (!hasPermission) {
            return Kind.NO_PERMISSION;
        }
        return serviceEnabled ? null : Kind.SERVICE_OFF;
    }

    /**
     * 定位回调失败时的归类。权限或开关有问题时以它们为准（用户能直接处理），
     * 否则再按错误码区分；错误码 12 不再直接当作“系统定位关闭”。
     */
    public static Kind classify(int errorCode, boolean hasPermission, boolean serviceEnabled) {
        Kind blocked = preflight(hasPermission, serviceEnabled);
        if (blocked != null) {
            return blocked;
        }
        switch (errorCode) {
            case 12: return Kind.PERMISSION_LIMITED;
            case 4:
            case 13:
            case 18:
            case 19: return Kind.NETWORK;
            case 14: return Kind.WEAK_SIGNAL;
            case 15: return Kind.MOCKED;
            case 7: return Kind.KEY_INVALID;
            default: return Kind.UNKNOWN;
        }
    }

    /** 缺权限或系统定位关闭：用户不处理就无法再定位，需要提示并给出操作入口。 */
    public static boolean isBlocking(@Nullable Kind kind) {
        return kind == Kind.NO_PERMISSION || kind == Kind.SERVICE_OFF;
    }

    /**
     * 定位失败是否要提示用户。还没定位成功过时都提示；已经定位成功过的话，
     * 网络波动、信号弱等偶发失败保留上次位置、不打扰用户，但中途关闭系统定位或收回权限必须提示。
     */
    public static boolean shouldReport(Kind kind, boolean locatedBefore) {
        return !locatedBefore || isBlocking(kind);
    }

    @StringRes
    public static int message(Kind kind) {
        switch (kind) {
            case NO_PERMISSION: return R.string.location_permission_denied;
            case SERVICE_OFF: return R.string.location_service_off;
            case PERMISSION_LIMITED: return R.string.location_error_permission_limited;
            case NETWORK: return R.string.location_error_network;
            case WEAK_SIGNAL: return R.string.location_error_weak_signal;
            case MOCKED: return R.string.location_error_mocked;
            case KEY_INVALID: return R.string.location_error_key;
            default: return R.string.location_error_unknown;
        }
    }
}
