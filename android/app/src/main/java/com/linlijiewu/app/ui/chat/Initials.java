package com.linlijiewu.app.ui.chat;

/** 头像首字：跳过“【测试】”这类方括号前缀和开头的标点，取第一个文字或数字。 */
public final class Initials {
    private Initials() {
    }

    public static String of(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "";
        }
        String trimmed = name.trim();
        String rest = trimmed.replaceFirst("^[【\\[(（][^】\\])）]*[】\\])）]", "");
        for (String candidate : new String[]{rest, trimmed}) {
            for (int i = 0; i < candidate.length(); ) {
                int point = candidate.codePointAt(i);
                if (Character.isLetterOrDigit(point)) {
                    return new String(Character.toChars(point));
                }
                i += Character.charCount(point);
            }
        }
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, 1));
    }
}
