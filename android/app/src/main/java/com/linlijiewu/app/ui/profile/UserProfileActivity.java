package com.linlijiewu.app.ui.profile;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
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
import java.util.ArrayList;
import java.util.List;
import retrofit2.Call;

/**
 * 邻居主页（GET /users/{id}、GET /users/{id}/items）：头像、昵称、简介和发布的物品，游客也能看。
 * 打开自己的 id 就是“别人看到的样子”，底部多一个编辑入口。联系方式不在这里展示。
 *
 * <p>物品列表只在首次进入时清空加载。从物品详情、头像大图、编辑资料回来时，已加载的页和滚动位置都保留，
 * 后台把已加载的范围重新取一遍，内容确实变了才替换；旋转屏幕后按原来的页数和位置恢复。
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
    private static final String STATE_PAGES = "pages";
    private static final String STATE_SCROLL = "scroll";

    /** 页面上正在显示的物品，与 binding.list 的子视图一一对应。 */
    private List<ItemData> items = new ArrayList<>();
    /** 下一次“加载更多”要取的页码；已加载 page - 1 页。 */
    private int page = 1;
    /** 物品列表是否已经成功显示过。之后的刷新都在后台进行，失败也不打扰。 */
    private boolean listed;
    private boolean profiled;
    private boolean started;
    /** 旋转屏幕后要恢复的页数和滚动位置，恢复一次后清掉。 */
    private int restorePages = 1;
    private int restoreScroll = -1;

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
        binding.more.setOnClickListener(v -> loadMore());
        if (state != null) {
            restorePages = Math.max(1, state.getInt(STATE_PAGES, 1));
            restoreScroll = state.getInt(STATE_SCROLL, -1);
        }
        binding.edit.setOnClickListener(v -> ProfileEditActivity.open(this));
        renderHeader(null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mine = Session.isLoggedIn(this) && Session.userId(this) == userId;
        binding.top.title.setText(mine ? R.string.user_profile_title_me : R.string.user_profile_title);
        binding.edit.setVisibility(mine ? View.VISIBLE : View.GONE);
        binding.meNote.setVisibility(mine ? View.VISIBLE : View.GONE);
        loadProfile();
        if (!started) {
            started = true;
            reload(restorePages);
        } else {
            // 回到页面：不清空、不回顶，把已加载的范围重新取一遍
            reload(Math.max(1, page - 1));
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        // 列表还没恢复出来就又被重建时，沿用上一次要恢复的值
        out.putInt(STATE_PAGES, listed ? Math.max(1, page - 1) : restorePages);
        out.putInt(STATE_SCROLL, listed && restoreScroll < 0 ? binding.scroll.getScrollY() : restoreScroll);
    }

    private void loadProfile() {
        if (profileCall != null) {
            profileCall.cancel();
        }
        var request = ApiClient.authenticated(this).user(userId);
        profileCall = request;
        request.enqueue(new ApiCallback<>(this, this::renderHeader, message -> {
            if (profiled) {
                return; // 已经显示过资料，后台刷新失败时保留原样
            }
            binding.bio.setText(getString(R.string.user_profile_failed, message));
            binding.bio.setOnClickListener(v -> loadProfile());
        }, () -> { }));
    }

    /** profile 为 null 时只用入口带来的昵称和头像。 */
    private void renderHeader(@Nullable AuthData.PublicProfile profile) {
        if (profile != null) {
            profiled = true;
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

    /**
     * 取前 pages 页。首次进入时显示“正在加载”；列表已经显示过之后在后台进行：
     * 取完再和页面上的比较，一样就什么都不动，失败也保留原列表。
     */
    private void reload(int pages) {
        if (itemsCall != null) {
            itemsCall.cancel();
        }
        binding.more.setEnabled(true);
        if (!listed) {
            showLoading();
        } else {
            // 被打断的“加载更多”可能留下“正在加载”或失败提示，后台刷新不显示这些
            binding.state.setOnClickListener(null);
            binding.state.setClickable(false);
            binding.state.setText(R.string.user_profile_items_empty);
            binding.state.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        }
        fetch(new ArrayList<>(), 1, pages);
    }

    private void fetch(List<ItemData> loaded, int index, int pages) {
        var request = ApiClient.authenticated(this).userItems(userId, index, PAGE_SIZE);
        itemsCall = request;
        request.enqueue(new ApiCallback<>(this, data -> {
            if (data.list == null) {
                reloadFailed(getString(R.string.network_response_failed));
                return;
            }
            List<ItemData> merged = UserItems.append(loaded, data.list);
            if (index < pages && !data.list.isEmpty() && merged.size() < data.total) {
                fetch(merged, index + 1, pages);
            } else {
                show(merged, data.total, index + 1, !listed || !UserItems.same(items, merged));
            }
        }, this::reloadFailed, () -> { }));
    }

    private void reloadFailed(String message) {
        if (!listed) {
            itemsFailed(message, v -> reload(restorePages));
        }
    }

    private void loadMore() {
        if (itemsCall != null) {
            itemsCall.cancel(); // 可能有一次后台刷新还没回来；以用户的操作为准
        }
        binding.more.setEnabled(false);
        showLoading();
        var request = ApiClient.authenticated(this).userItems(userId, page, PAGE_SIZE);
        itemsCall = request;
        request.enqueue(new ApiCallback<>(this, data -> {
            if (data.list == null) {
                itemsFailed(getString(R.string.network_response_failed), v -> loadMore());
                return;
            }
            List<ItemData> merged = UserItems.append(items, data.list);
            for (ItemData item : merged.subList(items.size(), merged.size())) {
                binding.list.addView(row(item));
            }
            show(merged, data.total, page + 1, false);
            // 这一页没有新东西（列表在别处变短了）时不再提供“加载更多”
            binding.more.setVisibility(!data.list.isEmpty() && merged.size() < data.total ? View.VISIBLE : View.GONE);
        }, message -> itemsFailed(message, v -> loadMore()), () -> binding.more.setEnabled(true)));
    }

    /** rebuild 为 false 时只更新数量和按钮，列表的视图和滚动位置都不动。 */
    private void show(List<ItemData> list, long total, int nextPage, boolean rebuild) {
        items = list;
        page = nextPage;
        listed = true;
        if (rebuild) {
            binding.list.removeAllViews();
            for (ItemData item : list) {
                binding.list.addView(row(item));
            }
        }
        binding.itemsTitle.setText(getString(R.string.user_profile_items_count, total));
        binding.state.setOnClickListener(null);
        binding.state.setClickable(false);
        binding.state.setText(R.string.user_profile_items_empty);
        binding.state.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        binding.more.setVisibility(list.size() < total ? View.VISIBLE : View.GONE);
        if (restoreScroll >= 0) {
            int y = restoreScroll;
            restoreScroll = -1;
            binding.scroll.post(() -> binding.scroll.scrollTo(0, y));
        }
    }

    private void showLoading() {
        binding.state.setVisibility(View.VISIBLE);
        binding.state.setOnClickListener(null);
        binding.state.setClickable(false);
        binding.state.setText(R.string.user_profile_items_loading);
    }

    private void itemsFailed(String message, View.OnClickListener retry) {
        binding.state.setVisibility(View.VISIBLE);
        binding.state.setText(getString(R.string.user_profile_items_failed, message));
        binding.state.setOnClickListener(retry);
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
