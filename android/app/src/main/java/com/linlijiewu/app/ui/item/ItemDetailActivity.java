package com.linlijiewu.app.ui.item;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import com.amap.api.maps.model.LatLng;
import com.linlijiewu.app.util.AmapPrivacy;
import com.linlijiewu.app.util.MapNavigator;
import com.linlijiewu.app.util.PlaceSearch;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.bumptech.glide.Glide;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.local.FavoriteStore;
import com.linlijiewu.app.data.model.Category;
import com.linlijiewu.app.data.model.ItemStatus;
import com.linlijiewu.app.data.remote.*;
import com.linlijiewu.app.databinding.ActivityItemDetailBinding;
import com.linlijiewu.app.ui.common.*;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.chat.ChatActivity;
import com.linlijiewu.app.ui.publish.PublishActivity;
import retrofit2.Call;

/** Real item details and entry to the borrowing flow. */
public class ItemDetailActivity extends AppCompatActivity {
    private PlaceSearch places;
    private static final String EXTRA_ID = "item_id";
    private ActivityItemDetailBinding binding;
    private long id;
    private ItemData item;
    private Call<?> activeCall;
    private Call<?> chatCall;
    private LoadingDialog loading;
    private FavoriteStore favorites;

    public static Intent intent(Context context, long id) {
        return new Intent(context, ItemDetailActivity.class).putExtra(EXTRA_ID, id);
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state); EdgeToEdge.enable(this);
        binding = ActivityItemDetailBinding.inflate(getLayoutInflater()); setContentView(binding.getRoot());
        Ui.padTop(binding.topBar); Ui.padBottom(binding.bottomBar); Ui.back(this, binding.back);
        id = getIntent().getLongExtra(EXTRA_ID, 0);
        binding.more.setOnClickListener(v -> menu());
        favorites = new FavoriteStore(this);
        binding.favorite.setOnClickListener(v -> toggleFavorite());
        binding.contact.setEnabled(false); binding.apply.setEnabled(false);
        binding.scroll.setOnScrollChangeListener((androidx.core.widget.NestedScrollView.OnScrollChangeListener)
                (v, x, y, ox, oy) -> {
                    if (Motion.enabled(this)) {
                        binding.hero.setTranslationY(-y * 0.35f);
                        binding.hero.setAlpha(1f - Math.min(y, 300) / 600f);
                    }
                });
    }
    @Override protected void onResume() { super.onResume(); renderFavorite(); load(); }
    private void load() {
        if (id <= 0) { error(getString(R.string.item_id_invalid)); return; }
        if (activeCall != null) { activeCall.cancel(); }
        if (loading != null) { loading.dismiss(); }
        loading = new LoadingDialog(this); loading.show(R.string.item_load);
        var call = ApiClient.authenticated(this).item(id); activeCall = call;
        call.enqueue(new ApiCallback<>(this, this::render, this::error, loading::dismiss));
    }
    /** 收藏按账户存在本机，与“我的收藏”页同一份数据。 */
    private void toggleFavorite() {
        if (!Session.isLoggedIn(this)) { later(R.string.auth_login_needed); return; }
        if (item == null) { return; }
        long userId = Session.userId(this);
        boolean add = !favorites.contains(userId, item.id);
        if (add) { favorites.add(userId, item); } else { favorites.remove(userId, item.id); }
        renderFavorite(); Motion.bounce(binding.favorite);
        Toast.makeText(this, add ? R.string.favorite_added : R.string.favorite_removed, Toast.LENGTH_SHORT).show();
    }
    private void renderFavorite() {
        boolean on = Session.isLoggedIn(this) && favorites.contains(Session.userId(this), id);
        binding.favorite.setSelected(on);
        binding.favorite.setContentDescription(getString(on ? R.string.cd_favorite_on : R.string.cd_favorite));
    }
    private void render(ItemData value) {
        item = value;
        if (Session.isLoggedIn(this)) { favorites.refresh(Session.userId(this), item); }
        Category category = Category.valueOf(item.category);
        ItemStatus status = ItemStatus.valueOf(item.status);
        binding.hero.setBackgroundColor(ContextCompat.getColor(this, R.color.tone_olive));
        Glide.with(this).load(FileUrls.resolve(BuildConfig.SERVER_BASE_URL, item.coverUrl))
                .placeholder(category.illustration).error(category.illustration).into(binding.heroImage);
        boolean hasCover = item.coverUrl != null && !item.coverUrl.isEmpty();
        binding.heroTap.setVisibility(hasCover ? android.view.View.VISIBLE : android.view.View.INVISIBLE);
        binding.heroTap.setOnClickListener(hasCover ? v -> ImageViewerActivity.open(this, FileUrls.resolve(BuildConfig.SERVER_BASE_URL, item.coverUrl)) : null);
        binding.title.setText(item.title); Ui.statusPill(binding.status, status);
        binding.tags.removeAllViews(); binding.tags.addView(Ui.tag(this, getString(category.label)));
        binding.tags.addView(Ui.tag(this, getString(R.string.item_number, item.id)));
        binding.distance.setText(item.distanceM == null ? item.pickupLabel
                : getString(R.string.detail_distance, item.distanceM, Math.max(1, Math.round(item.distanceM / 70f))));
        binding.description.setText(item.description); binding.pickupLabel.setText(item.pickupLabel);
        binding.pickupAddress.setText(getString(R.string.item_coordinates, item.pickupLat, item.pickupLng));
        binding.miniPinIcon.setImageResource(category.pinIcon);
        String nick = item.owner == null || item.owner.nickname == null ? "" : item.owner.nickname;
        Avatars.bind(binding.ownerAvatar, nick, item.owner == null ? null : item.owner.avatarUrl); binding.ownerName.setText(nick);
        String bio = item.owner == null || item.owner.bio == null ? "" : item.owner.bio.trim();
        binding.ownerBio.setText(bio); binding.ownerBio.setVisibility(bio.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
        binding.ownerMeta.setText(getString(R.string.item_created, item.createdAt == null ? "" : item.createdAt.substring(0, Math.min(10, item.createdAt.length()))));
        binding.navigate.setOnClickListener(v -> MapNavigator.walkTo(this, item.pickupLat, item.pickupLng, item.pickupLabel));
        resolveAddress(item.pickupLat, item.pickupLng);
        binding.ownerRow.setOnClickListener(item.owner == null ? null : v -> com.linlijiewu.app.ui.profile.UserProfileActivity
                .open(this, item.owner.id, item.owner.nickname, item.owner.avatarUrl));
        binding.ownerRow.setContentDescription(getString(R.string.user_profile_open_cd, nick));
        binding.contact.setEnabled(true); binding.contact.setText(item.isMine ? R.string.item_manage : R.string.detail_chat);
        binding.contact.setOnClickListener(v -> { if (item.isMine) { menu(); } else { chat(); } });
        boolean available = !item.isMine && status == ItemStatus.AVAILABLE;
        binding.apply.setEnabled(available); binding.apply.setAlpha(available ? 1f : 0.45f);
        binding.apply.setOnClickListener(v -> ApplyActivity.open(this, item.id));
        Motion.stagger(binding.content, 80);
    }
    /** 交接点坐标反查成地址；未同意地图隐私政策或查询失败时保留坐标显示。 */
    private void resolveAddress(double lat, double lng) {
        if (!AmapPrivacy.isAgreed(this)) { return; }
        if (places == null) { places = new PlaceSearch(this); }
        places.reverse(new LatLng(lat, lng), 100, (result, code) -> {
            if (isDestroyed() || item == null || item.pickupLat != lat || item.pickupLng != lng
                    || result == null || result.formatted == null || result.formatted.isEmpty()) { return; }
            binding.pickupAddress.setText(result.formatted);
        });
    }
    private void later(int message) {
        if (!Session.isLoggedIn(this)) {
            startActivity(new Intent(this, AuthActivity.class).putExtra("relogin", true));
            Toast.makeText(this, R.string.auth_login_needed, Toast.LENGTH_LONG).show();
        } else { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    }
    private void menu() {
        if (item == null) { return; }
        boolean canEdit = item.isMine && !"OFFLINE".equals(item.status);
        String[] options = canEdit ? new String[]{getString(R.string.edit_item), getString(R.string.item_offline), getString(R.string.item_share)}
                : new String[]{getString(R.string.item_share)};
        new MaterialAlertDialogBuilder(this).setTitle(item.title).setItems(options, (dialog, which) -> {
            if (canEdit && which == 0) {
                startActivity(new Intent(this, PublishActivity.class).putExtra(PublishActivity.EXTRA_EDIT_ID, item.id));
            } else if (canEdit && which == 1) {
                new MaterialAlertDialogBuilder(this).setMessage(R.string.item_offline_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok, (d, w) -> offline()).show();
            } else {
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, getString(R.string.item_share_text, item.title, item.id)), getString(R.string.item_share)));
            }
        }).show();
    }
    private void offline() {
        loading = new LoadingDialog(this); loading.show(R.string.item_load);
        var call = ApiClient.authenticated(this).offline(id); activeCall = call;
        call.enqueue(new ApiCallback<>(this, value -> {
            render(value); Toast.makeText(this, R.string.item_offline_done, Toast.LENGTH_SHORT).show();
        }, this::error, loading::dismiss));
    }
    /** 聊一聊：先用 POST /conversations 获取或创建“物品 + 借用者”会话，再进入聊天页。 */
    private void chat() {
        if (item == null) { return; }
        if (!Session.isLoggedIn(this)) { later(R.string.auth_login_needed); return; }
        if (chatCall != null) { chatCall.cancel(); }
        binding.contact.setEnabled(false);
        var call = ApiClient.authenticated(this).openConversation(new ChatData.Open(item.id)); chatCall = call;
        call.enqueue(new ApiCallback<>(this, value -> {
            binding.contact.setEnabled(true);
            startActivity(ChatActivity.intent(this, value.id,
                    value.peer == null ? null : value.peer.nickname,
                    value.item == null ? item.id : value.item.id,
                    value.item == null ? item.title : value.item.title,
                    value.item == null ? item.coverUrl : value.item.coverUrl, 0)
                    .putExtra(ChatActivity.EXTRA_PEER_AVATAR, value.peer == null ? null : value.peer.avatarUrl)
                    .putExtra(ChatActivity.EXTRA_PEER_ID, value.peer == null ? 0L : value.peer.id));
        }, message -> {
            binding.contact.setEnabled(true);
            Toast.makeText(this, getString(R.string.chat_open_failed, message), Toast.LENGTH_LONG).show();
        }, () -> { }));
    }
    private void error(String message) {
        Snackbar.make(binding.getRoot(), message, Snackbar.LENGTH_INDEFINITE).setAction(R.string.item_retry, v -> load()).show();
    }
    @Override protected void onDestroy() {
        if (places != null) { places.cancel(); }
        if (activeCall != null) { activeCall.cancel(); }
        if (chatCall != null) { chatCall.cancel(); }
        if (loading != null) { loading.dismiss(); }
        super.onDestroy();
    }
}
