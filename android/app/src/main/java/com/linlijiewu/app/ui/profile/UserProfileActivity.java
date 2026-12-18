package com.linlijiewu.app.ui.profile;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.model.ItemStatus;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.AuthData;
import com.linlijiewu.app.data.remote.FileUrls;
import com.linlijiewu.app.data.remote.ItemData;
import com.linlijiewu.app.databinding.ActivityUserProfileBinding;
import com.linlijiewu.app.databinding.ItemUserItemBinding;
import com.linlijiewu.app.ui.common.Avatars;
import com.linlijiewu.app.ui.common.ImageViewerActivity;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.item.ItemDetailActivity;
import retrofit2.Call;

/**
 * 邻居主页（GET /users/{id}、GET /users/{id}/items）：头像、昵称、简介和发布的物品，游客也能看。
 * 打开自己的 id 就是“别人看到的样子”，底部多一个编辑入口。联系方式不在这里展示。
 */
public class UserProfileActivity extends AppCompatActivity {
    private static final String EXTRA_ID = "user_id";
    private static final String EXTRA_NAME = "nickname";
    private static final String EXTRA_AVATAR = "avatar_url";
    private static final int PAGE_SIZE = 20;

    private ActivityUserProfileBinding binding;
    private long userId;
    private boolean mine;
    private String nickname;
    private String avatarUrl;
    private Call<?> profileCall;
    private Call<?> itemsCall;
    private int page = 1;
    private long shown;

    /** nickname、avatarUrl 是入口处已经知道的信息，用来在请求返回前先显示；userId 无效时不打开。 */
    public static void open(Context context, long userId, @Nullable String nickname, @Nullable String avatarUrl) {
        if (userId <= 0) {
            return;
        }
        context.startActivity(new Intent(context, UserProfileActivity.class).putExtra(EXTRA_ID, userId)
                .putExtra(EXTRA_NAME, nickname).putExtra(EXTRA_AVATAR, avatarUrl));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        binding = ActivityUserProfileBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        Ui.back(this, binding.top.back);
        userId = getIntent().getLongExtra(EXTRA_ID, 0);
        nickname = getIntent().getStringExtra(EXTRA_NAME);
        avatarUrl = getIntent().getStringExtra(EXTRA_AVATAR);
        binding.more.setOnClickListener(v -> loadItems());
        binding.edit.setOnClickListener(v -> ProfileEditActivity.open(this));
        renderHeader(null);
    }

    /** 每次回到前台都重新取：从这里去编辑资料或物品详情再回来，内容可能已经变了。 */
    @Override
    protected void onResume() {
        super.onResume();
        mine = Session.isLoggedIn(this) && Session.userId(this) == userId;
        binding.top.title.setText(mine ? R.string.user_profile_title_me : R.string.user_profile_title);
        binding.edit.setVisibility(mine ? View.VISIBLE : View.GONE);
        binding.meNote.setVisibility(mine ? View.VISIBLE : View.GONE);
        loadProfile();
        page = 1;
        shown = 0;
        binding.list.removeAllViews();
        binding.itemsTitle.setText(R.string.user_profile_items);
        loadItems();
    }

    private void loadProfile() {
        if (profileCall != null) {
            profileCall.cancel();
        }
        var request = ApiClient.authenticated(this).user(userId);
        profileCall = request;
        request.enqueue(new ApiCallback<>(this, this::renderHeader, message -> {
            binding.bio.setText(getString(R.string.user_profile_failed, message));
            binding.bio.setOnClickListener(v -> loadProfile());
        }, () -> { }));
    }

    /** profile 为 null 时只用入口带来的昵称和头像。 */
    private void renderHeader(@Nullable AuthData.PublicProfile profile) {
        if (profile != null) {
            nickname = profile.nickname;
            avatarUrl = profile.avatarUrl;
            String bio = profile.bio == null ? "" : profile.bio.trim();
            binding.bio.setOnClickListener(null);
            binding.bio.setClickable(false);
            binding.bio.setText(!bio.isEmpty() ? bio
                    : getString(mine ? R.string.user_profile_bio_empty_me : R.string.user_profile_bio_empty));
            binding.bio.setAlpha(bio.isEmpty() ? 0.6f : 1f);
            boolean dated = profile.joinedAt != null && profile.joinedAt.length() >= 10;
            binding.joined.setVisibility(dated ? View.VISIBLE : View.GONE);
            if (dated) {
                binding.joined.setText(getString(R.string.user_profile_joined, profile.joinedAt.substring(0, 10)));
            }
        } else {
            binding.bio.setText(R.string.user_profile_items_loading);
            binding.bio.setAlpha(0.6f);
        }
        binding.nickname.setText(nickname == null ? "" : nickname);
        Avatars.bind(binding.avatar, nickname, avatarUrl);
        String large = FileUrls.resolve(BuildConfig.SERVER_BASE_URL, avatarUrl);
        boolean hasAvatar = avatarUrl != null && !avatarUrl.isEmpty() && large != null;
        binding.avatar.setOnClickListener(hasAvatar ? v -> ImageViewerActivity.open(this, large) : null);
        binding.avatar.setClickable(hasAvatar);
        binding.avatar.setContentDescription(hasAvatar ? getString(R.string.user_profile_avatar_cd) : null);
        binding.avatar.setImportantForAccessibility(hasAvatar ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private void loadItems() {
        if (itemsCall != null) {
            itemsCall.cancel();
        }
        binding.more.setEnabled(false);
        binding.state.setVisibility(View.VISIBLE);
        binding.state.setOnClickListener(null);
        binding.state.setClickable(false);
        binding.state.setText(R.string.user_profile_items_loading);
        var request = ApiClient.authenticated(this).userItems(userId, page, PAGE_SIZE);
        itemsCall = request;
        request.enqueue(new ApiCallback<>(this, data -> {
            if (data.list == null) {
                itemsFailed(getString(R.string.network_response_failed));
                return;
            }
            for (ItemData item : data.list) {
                binding.list.addView(row(item));
            }
            shown += data.list.size();
            page++;
            binding.itemsTitle.setText(getString(R.string.user_profile_items_count, data.total));
            binding.state.setText(R.string.user_profile_items_empty);
            binding.state.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
            binding.more.setVisibility(shown < data.total && !data.list.isEmpty() ? View.VISIBLE : View.GONE);
        }, this::itemsFailed, () -> binding.more.setEnabled(true)));
    }

    private void itemsFailed(String message) {
        binding.state.setVisibility(View.VISIBLE);
        binding.state.setText(getString(R.string.user_profile_items_failed, message));
        binding.state.setOnClickListener(v -> loadItems());
    }

    private View row(ItemData item) {
        ItemUserItemBinding row = ItemUserItemBinding.inflate(getLayoutInflater(), binding.list, false);
        Ui.thumb(row.thumb, item, 14, 0);
        row.title.setText(item.title);
        row.place.setText(item.pickupLabel);
        try {
            Ui.statusPill(row.status, ItemStatus.valueOf(item.status));
        } catch (IllegalArgumentException | NullPointerException unknown) {
            row.status.setVisibility(View.GONE);
        }
        row.getRoot().setOnClickListener(v -> startActivity(ItemDetailActivity.intent(this, item.id)));
        return row.getRoot();
    }

    @Override
    protected void onDestroy() {
        if (profileCall != null) {
            profileCall.cancel();
        }
        if (itemsCall != null) {
            itemsCall.cancel();
        }
        super.onDestroy();
    }
}
