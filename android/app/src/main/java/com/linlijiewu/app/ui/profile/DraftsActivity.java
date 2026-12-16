package com.linlijiewu.app.ui.profile;

import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.local.DraftStore;
import com.linlijiewu.app.data.model.Category;
import com.linlijiewu.app.databinding.ActivityDraftsBinding;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.publish.PublishActivity;

/** 草稿箱：发布页“存草稿”保存在本机 SQLite，每个账户一份；可继续编辑或删除。 */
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
        binding.edit.setOnClickListener(v -> PublishActivity.open(this));
        binding.publish.setOnClickListener(v -> PublishActivity.open(this));
        binding.delete.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.profile_draft_delete_confirm)
                .setPositiveButton(R.string.profile_draft_delete, (d, w) -> {
                    store.clear(Session.userId(this));
                    render();
                })
                .setNegativeButton(R.string.profile_cancel, null).show());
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
        DraftStore.Draft draft = store.load(Session.userId(this));
        boolean has = draft != null;
        binding.draftCard.setVisibility(has ? View.VISIBLE : View.GONE);
        binding.actions.setVisibility(has ? View.VISIBLE : View.GONE);
        binding.empty.setVisibility(has ? View.GONE : View.VISIBLE);
        binding.publish.setVisibility(has ? View.GONE : View.VISIBLE);
        if (!has) {
            return;
        }
        Category category = Ui.category(draft.category);
        binding.draftIcon.setImageResource(category.icon);
        binding.draftTitle.setText(blank(draft.title) ? getString(R.string.profile_draft_untitled) : draft.title.trim());
        binding.draftSaved.setText(draft.updatedAt <= 0 ? ""
                : getString(R.string.drafts_saved_at, DateFormat.format("yyyy-MM-dd HH:mm", draft.updatedAt)));
        binding.draftCategory.setText(category.label);
        binding.draftPlace.setText(blank(draft.pickupLabel) ? getString(R.string.profile_draft_no_place) : draft.pickupLabel);
        binding.draftDesc.setText(blank(draft.description) ? getString(R.string.drafts_desc_empty) : draft.description.trim());
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
