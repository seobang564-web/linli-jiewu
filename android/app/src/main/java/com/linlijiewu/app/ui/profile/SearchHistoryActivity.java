package com.linlijiewu.app.ui.profile;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.local.SearchHistoryStore;
import com.linlijiewu.app.databinding.ActivitySearchHistoryBinding;
import com.linlijiewu.app.ui.browse.BrowseActivity;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import java.util.List;

/** 搜索历史：浏览页确认过的关键词（每个账户最多 20 条），点词直接搜索，可单条删除或全部清空。 */
public class SearchHistoryActivity extends AppCompatActivity {
    private ActivitySearchHistoryBinding binding;
    private SearchHistoryStore store;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        binding = ActivitySearchHistoryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        binding.top.title.setText(R.string.profile_f_history);
        Ui.back(this, binding.top.back);
        store = new SearchHistoryStore(this);
        binding.go.setOnClickListener(v -> startActivity(new Intent(this, BrowseActivity.class)));
        binding.clear.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.profile_history_clear_confirm)
                .setPositiveButton(R.string.profile_history_clear, (d, w) -> {
                    store.clear(Session.userId(this));
                    render();
                })
                .setNegativeButton(R.string.profile_cancel, null).show());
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
        long userId = Session.userId(this);
        List<String> keywords = store.recent(userId, 20);
        boolean has = !keywords.isEmpty();
        binding.list.setVisibility(has ? View.VISIBLE : View.GONE);
        binding.clear.setVisibility(has ? View.VISIBLE : View.GONE);
        binding.empty.setVisibility(has ? View.GONE : View.VISIBLE);
        binding.go.setVisibility(has ? View.GONE : View.VISIBLE);
        binding.note.setVisibility(has ? View.VISIBLE : View.GONE);
        binding.list.removeAllViews();
        for (int i = 0; i < keywords.size(); i++) {
            if (i > 0) {
                View divider = new View(this, null, 0, R.style.FormDivider);
                binding.list.addView(divider, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
            }
            binding.list.addView(row(userId, keywords.get(i)));
        }
    }

    private View row(long userId, String keyword) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(this, 52));
        row.setBackgroundResource(android.R.drawable.list_selector_background);
        row.setOnClickListener(v -> startActivity(BrowseActivity.search(this, keyword)));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_history);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = Ui.dp(this, 18);
        row.addView(icon, new LinearLayout.LayoutParams(size, size));

        TextView text = new TextView(this, null, 0, R.style.T_Body);
        text.setText(keyword);
        text.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(Ui.dp(this, 12));
        row.addView(text, lp);

        ImageButton remove = new ImageButton(this, null, 0, R.style.CircleBtn_Ghost);
        remove.setImageResource(R.drawable.ic_close);
        remove.setContentDescription(getString(R.string.history_remove, keyword));
        remove.setOnClickListener(v -> {
            store.remove(userId, keyword);
            render();
        });
        row.addView(remove, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        return row;
    }
}
