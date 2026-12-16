package com.linlijiewu.app.ui.profile;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.local.FavoriteStore;
import com.linlijiewu.app.data.model.ItemStatus;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.ApiResponse;
import com.linlijiewu.app.data.remote.ItemData;
import com.linlijiewu.app.databinding.ActivityFavoritesBinding;
import com.linlijiewu.app.databinding.ItemFavoriteBinding;
import com.linlijiewu.app.ui.browse.BrowseActivity;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.item.ItemDetailActivity;
import java.util.ArrayList;
import java.util.List;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/** 我的收藏：先显示本机保存的标题和封面，再逐个查询最新状态；断网时仍可查看列表。 */
public class FavoritesActivity extends AppCompatActivity {
    private ActivityFavoritesBinding binding;
    private FavoriteStore store;
    private final List<Call<?>> calls = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        binding = ActivityFavoritesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        binding.top.title.setText(R.string.profile_f_favorite);
        Ui.back(this, binding.top.back);
        store = new FavoriteStore(this);
        binding.go.setOnClickListener(v -> startActivity(new Intent(this, BrowseActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!Session.isLoggedIn(this)) {
            finish();
            return;
        }
        render();
    }

    private void render() {
        cancelCalls();
        binding.list.removeAllViews();
        List<ItemData> items = store.list(Session.userId(this));
        for (ItemData item : items) {
            ItemFavoriteBinding row = ItemFavoriteBinding.inflate(getLayoutInflater(), binding.list, false);
            show(row, item);
            row.getRoot().setOnClickListener(v -> startActivity(ItemDetailActivity.intent(this, item.id)));
            row.remove.setContentDescription(getString(R.string.favorite_remove_cd, item.title));
            row.remove.setOnClickListener(v -> {
                store.remove(Session.userId(this), item.id);
                binding.list.removeView(row.getRoot());
                renderEmpty();
            });
            binding.list.addView(row.getRoot());
            refresh(row, item);
        }
        renderEmpty();
    }

    private void renderEmpty() {
        boolean has = binding.list.getChildCount() > 0;
        binding.empty.setVisibility(has ? View.GONE : View.VISIBLE);
        binding.go.setVisibility(has ? View.GONE : View.VISIBLE);
        binding.note.setVisibility(has ? View.VISIBLE : View.GONE);
    }

    private void show(ItemFavoriteBinding row, ItemData item) {
        Ui.thumb(row.thumb, item, 14, 0);
        row.title.setText(item.title);
        row.place.setText(item.pickupLabel);
    }

    /** 不用 ApiCallback：这里要区分“物品已下架（404）”和普通网络失败，后者保留本机信息、不打扰用户。 */
    private void refresh(ItemFavoriteBinding row, ItemData saved) {
        Call<ApiResponse<ItemData>> call = ApiClient.authenticated(this).item(saved.id);
        calls.add(call);
        call.enqueue(new Callback<>() {
            @Override public void onResponse(@NonNull Call<ApiResponse<ItemData>> request, @NonNull Response<ApiResponse<ItemData>> response) {
                if (request.isCanceled() || isFinishing() || isDestroyed()) {
                    return;
                }
                ItemData item = response.body() == null ? null : response.body().getData();
                if (item != null) {
                    store.refresh(Session.userId(FavoritesActivity.this), item);
                    show(row, item);
                    try {
                        Ui.statusPill(row.status, ItemStatus.valueOf(item.status));
                        row.status.setVisibility(View.VISIBLE);
                    } catch (IllegalArgumentException | NullPointerException ignored) {
                        row.status.setVisibility(View.GONE);
                    }
                } else if (response.code() == 404) {
                    row.status.setVisibility(View.VISIBLE);
                    row.status.setText(R.string.favorites_gone);
                    row.status.setBackgroundResource(R.drawable.bg_pill_gray);
                    row.status.setTextColor(ContextCompat.getColor(FavoritesActivity.this, R.color.gray_pill_ink));
                    row.getRoot().setOnClickListener(null);
                    row.getRoot().setClickable(false);
                    row.thumb.setAlpha(0.5f);
                }
            }

            @Override public void onFailure(@NonNull Call<ApiResponse<ItemData>> request, @NonNull Throwable error) { }
        });
    }

    private void cancelCalls() {
        for (Call<?> call : calls) {
            call.cancel();
        }
        calls.clear();
    }

    @Override
    protected void onDestroy() {
        cancelCalls();
        super.onDestroy();
    }
}
