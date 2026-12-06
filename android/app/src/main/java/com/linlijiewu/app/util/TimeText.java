package com.linlijiewu.app.util;

import android.content.Context;
import com.linlijiewu.app.R;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 聊天与会话列表的时间文字。
 * 服务端时间统一为上海时区的 ISO 字符串（如 2026-11-23T16:48:00+08:00），
 * 这里直接按字符串里的日期/时间显示，不做时区换算，避免设备时区与服务端不一致时来回跳。
 */
public final class TimeText {
    private TimeText() {
    }

    /** 会话列表右侧时间：今天显示 HH:mm，昨天显示“昨天”，当年显示 MM-dd，跨年显示 yyyy-MM-dd。 */
    public static String list(Context context, String iso) {
        String[] parts = split(iso);
        if (parts == null) {
            return "";
        }
        String date = parts[0];
        if (date.equals(day(0))) {
            return parts[1];
        }
        if (date.equals(day(-1))) {
            return context.getString(R.string.time_yesterday);
        }
        if (date.substring(0, 4).equals(day(0).substring(0, 4))) {
            return date.substring(5);
        }
        return date;
    }

    /** 消息之间的时间分隔：今天/昨天带时间，更早显示 MM-dd HH:mm。 */
    public static String divider(Context context, String iso) {
        String[] parts = split(iso);
        if (parts == null) {
            return "";
        }
        String date = parts[0];
        if (date.equals(day(0))) {
            return context.getString(R.string.time_today_at, parts[1]);
        }
        if (date.equals(day(-1))) {
            return context.getString(R.string.time_yesterday_at, parts[1]);
        }
        return date.substring(5) + " " + parts[1];
    }

    /** 两条消息间隔超过 5 分钟时插入时间分隔。 */
    public static boolean needsDivider(String previousIso, String currentIso) {
        if (previousIso == null || currentIso == null) {
            return true;
        }
        return Math.abs(minutes(currentIso) - minutes(previousIso)) >= 5;
    }

    private static long minutes(String iso) {
        String[] parts = split(iso);
        if (parts == null) {
            return 0;
        }
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
            Date date = format.parse(parts[0] + " " + parts[1]);
            return date == null ? 0 : date.getTime() / 60000L;
        } catch (java.text.ParseException exception) {
            return 0;
        }
    }

    /** 拆成 [yyyy-MM-dd, HH:mm]；格式不符合时返回 null，由调用方降级显示。 */
    private static String[] split(String iso) {
        if (iso == null || iso.length() < 16) {
            return null;
        }
        String value = iso.replace('T', ' ');
        String date = value.substring(0, 10);
        String time = value.substring(11, 16);
        if (date.length() != 10 || time.length() != 5) {
            return null;
        }
        return new String[]{date, time};
    }

    private static String day(int offset) {
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.DAY_OF_YEAR, offset);
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(calendar.getTime());
    }
}
