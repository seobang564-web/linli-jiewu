package com.linlijiewu.app.util;

import androidx.annotation.StringRes;
import com.linlijiewu.app.R;

/**
 * 高德定位错误码 → 用户能看懂、能照着做的提示。
 * 原来直接显示“定位失败（错误码 N）：英文/技术描述”，用户不知道该怎么办；
 * 这里按原因归类，错误码保留在括号里方便反馈问题。纯 Java，便于单元测试。
 * 错误码含义见高德定位 SDK 的 AMapLocation 错误码说明。
 */
public final class LocationErrors {
    private LocationErrors() {
    }

    public enum Kind {
        /** 12：已授权时出现，说明系统定位开关关闭（未授权的情况在请求权限时就处理了）。 */
        SERVICE_OFF,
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

    public static Kind classify(int errorCode) {
        switch (errorCode) {
            case 12: return Kind.SERVICE_OFF;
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

    @StringRes
    public static int message(Kind kind) {
        switch (kind) {
            case SERVICE_OFF: return R.string.location_service_off;
            case NETWORK: return R.string.location_error_network;
            case WEAK_SIGNAL: return R.string.location_error_weak_signal;
            case MOCKED: return R.string.location_error_mocked;
            case KEY_INVALID: return R.string.location_error_key;
            default: return R.string.location_error_unknown;
        }
    }
}
