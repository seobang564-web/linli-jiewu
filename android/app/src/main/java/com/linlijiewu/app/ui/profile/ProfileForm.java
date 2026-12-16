package com.linlijiewu.app.ui.profile;

import androidx.annotation.Nullable;

/**
 * 编辑资料表单的本地校验，与服务端 PUT /users/me 一致：
 * 昵称去首尾空格后 1–32 字；联系方式可空，最多 64 字，留空表示清空（传 null）。纯 Java，便于单元测试。
 */
public final class ProfileForm {
    public static final int NICKNAME_MAX = 32;
    public static final int CONTACT_MAX = 64;

    public enum Error { NICKNAME_EMPTY, NICKNAME_TOO_LONG, CONTACT_TOO_LONG }

    public final String nickname;
    @Nullable public final String contact;
    @Nullable public final Error error;

    private ProfileForm(String nickname, @Nullable String contact, @Nullable Error error) {
        this.nickname = nickname;
        this.contact = contact;
        this.error = error;
    }

    public static ProfileForm of(@Nullable String rawNickname, @Nullable String rawContact) {
        String nickname = rawNickname == null ? "" : rawNickname.trim();
        String contact = rawContact == null ? "" : rawContact.trim();
        Error error = null;
        if (nickname.isEmpty()) {
            error = Error.NICKNAME_EMPTY;
        } else if (nickname.length() > NICKNAME_MAX) {
            error = Error.NICKNAME_TOO_LONG;
        } else if (contact.length() > CONTACT_MAX) {
            error = Error.CONTACT_TOO_LONG;
        }
        return new ProfileForm(nickname, contact.isEmpty() ? null : contact, error);
    }

    /** 与服务端返回的资料相比是否有改动，没改动时不发请求。 */
    public boolean sameAs(@Nullable String savedNickname, @Nullable String savedContact) {
        String saved = savedContact == null ? null : (savedContact.trim().isEmpty() ? null : savedContact.trim());
        return nickname.equals(savedNickname == null ? "" : savedNickname.trim())
                && (contact == null ? saved == null : contact.equals(saved));
    }
}
