package com.linlijiewu.app.ui.common;

import android.graphics.drawable.Drawable;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomViewTarget;
import com.bumptech.glide.request.transition.Transition;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.remote.FileUrls;
import com.linlijiewu.app.ui.chat.Initials;

/** 头像：有图片时显示圆形图片，没有、加载中或加载失败时显示昵称首字。 */
public final class Avatars {
    private Avatars() {
    }

    /** 需要自定义首字底色时，先给 view 设 backgroundTint 再调用。 */
    public static void bind(TextView view, @Nullable String name, @Nullable String avatarUrl) {
        show(view, name, avatarUrl == null || avatarUrl.isEmpty()
                ? null : FileUrls.resolve(BuildConfig.SERVER_BASE_URL, avatarUrl));
    }

    /** model 可以是网络地址或本地文件。 */
    public static void show(TextView view, @Nullable String name, @Nullable Object model) {
        Glide.with(view).clear(view);
        view.setBackgroundResource(R.drawable.bg_avatar);
        view.setText(Initials.of(name));
        if (model == null) {
            return;
        }
        Glide.with(view).load(model).circleCrop().into(new CustomViewTarget<TextView, Drawable>(view) {
            @Override public void onResourceReady(@NonNull Drawable image, @Nullable Transition<? super Drawable> transition) {
                view.setText("");
                view.setBackgroundTintList(null);
                view.setBackground(image);
            }

            @Override public void onLoadFailed(@Nullable Drawable error) { }

            @Override protected void onResourceCleared(@Nullable Drawable placeholder) {
                // 图片资源即将被回收，不能继续引用
                view.setBackgroundResource(R.drawable.bg_avatar);
                view.setText(Initials.of(name));
            }
        });
    }
}
