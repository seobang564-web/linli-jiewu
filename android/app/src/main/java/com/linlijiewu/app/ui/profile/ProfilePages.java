package com.linlijiewu.app.ui.profile;

import android.content.Context;
import android.content.Intent;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.common.Session;

/** 个人中心各功能页的公共入口：需要登录的页面在未登录时转到登录页。 */
final class ProfilePages {
    private ProfilePages() {
    }

    static void open(Context context, Class<?> page, boolean needLogin) {
        if (needLogin && !Session.isLoggedIn(context)) {
            context.startActivity(new Intent(context, AuthActivity.class).putExtra("relogin", true));
            return;
        }
        context.startActivity(new Intent(context, page));
    }
}
