package com.linlijiewu.app.ui.profile;

import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.ImageView;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import com.bumptech.glide.Glide;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.local.DraftStore;
import com.linlijiewu.app.data.model.Category;
import com.linlijiewu.app.data.remote.FileUrls;
import com.linlijiewu.app.databinding.ActivityDraftsBinding;
import com.linlijiewu.app.databinding.ItemDraftBinding;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.publish.PublishActivity;
import java.util.List;

/** 草稿箱：发布页“存草稿”保存的全部草稿，保存在本机 SQLite；每份可单独继续编辑或删除。 */
public class DraftsActivity extends AppCompatActivity {
    private ActivityDraftsBinding binding;
    private DraftStore store;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        binding = ActivityDraftsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        binding.top.title.setText(R.string.profile_f_draft);
        Ui.back(this, binding.top.back);
        store = new DraftStore(this);
        binding.publish.setOnClickListener(v -> PublishActivity.open(this));
    }

    /** 从发布页返回时草稿可能已更新、已发布清除，每次回到本页都重新读取。 */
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
        List<DraftStore.Draft> drafts = store.list(Session.userId(this));
        boolean has = !drafts.isEmpty();
        binding.empty.setVisibility(has ? View.GONE : View.VISIBLE);
        binding.publish.setVisibility(has ? View.GONE : View.VISIBLE);
        binding.list.removeAllViews();
        for (DraftStore.Draft draft : drafts) {
            binding.list.addView(row(draft));
        }
    }

    private View row(DraftStore.Draft draft) {
        ItemDraftBinding row = ItemDraftBinding.inflate(getLayoutInflater(), binding.list, false);
        Category category = Ui.category(draft.category);
        row.title.setText(blank(draft.title) ? getString(R.string.profile_draft_untitled) : draft.title.trim());
        row.summary.setText(getString(R.string.drafts_summary, getString(category.label),
                blank(draft.pickupLabel) ? getString(R.string.drafts_no_place) : draft.pickupLabel));
        row.description.setText(blank(draft.description) ? "" : draft.description.trim());
        row.description.setVisibility(blank(draft.description) ? View.GONE : View.VISIBLE);
        row.saved.setText(getString(R.string.drafts_saved_at, DateFormat.format("yyyy-MM-dd HH:mm", draft.updatedAt)));
        Object photo = draft.photoFile != null && store.photo(draft.photoFile).isFile() ? store.photo(draft.photoFile)
                : draft.imageId != null ? FileUrls.resolve(BuildConfig.SERVER_BASE_URL, "/files/" + draft.imageId + ".png") : null;
        row.thumb.setClipToOutline(true);
        if (photo == null) {
            row.thumb.setImageResource(category.illustration);
        } else {
            row.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Glide.with(this).load(photo).error(category.illustration).into(row.thumb);
        }
        row.getRoot().setOnClickListener(v -> PublishActivity.openDraft(this, draft.id));
        row.edit.setOnClickListener(v -> PublishActivity.openDraft(this, draft.id));
        row.delete.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.profile_draft_delete_confirm)
                .setPositiveButton(R.string.profile_draft_delete, (d, w) -> {
                    store.delete(Session.userId(this), draft.id);
                    render();
                })
                .setNegativeButton(R.string.profile_cancel, null).show());
        return row.getRoot();
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
