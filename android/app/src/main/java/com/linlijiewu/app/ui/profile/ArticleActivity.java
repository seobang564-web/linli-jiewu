package com.linlijiewu.app.ui.profile;

import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import com.linlijiewu.app.R;
import com.linlijiewu.app.databinding.ActivityArticleBinding;
import com.linlijiewu.app.ui.common.Ui;

/** 使用须知、邻里公约两个说明页：头图 + 导语 + 分节卡片，正文来自字符串数组资源。 */
public class ArticleActivity extends AppCompatActivity {
    private static final String EXTRA_KIND = "kind";
    private static final String KIND_GUIDE = "guide";
    private static final String KIND_PACT = "pact";

    public static void openGuide(Context context) {
        context.startActivity(new Intent(context, ArticleActivity.class).putExtra(EXTRA_KIND, KIND_GUIDE));
    }

    public static void openPact(Context context) {
        context.startActivity(new Intent(context, ArticleActivity.class).putExtra(EXTRA_KIND, KIND_PACT));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        ActivityArticleBinding binding = ActivityArticleBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        Ui.back(this, binding.top.back);
        boolean pact = KIND_PACT.equals(getIntent().getStringExtra(EXTRA_KIND));
        binding.top.title.setText(pact ? R.string.profile_pact : R.string.profile_guide);
        binding.art.setImageResource(pact ? R.drawable.ill_pact : R.drawable.ill_guide);
        binding.intro.setText(pact ? R.string.pact_intro : R.string.guide_intro);
        Resources res = getResources();
        String[] titles = res.getStringArray(pact ? R.array.pact_titles : R.array.guide_titles);
        String[] bodies = res.getStringArray(pact ? R.array.pact_bodies : R.array.guide_bodies);
        for (int i = 0; i < titles.length; i++) {
            binding.sections.addView(section(pact ? titles[i] : getString(R.string.guide_step, i + 1, titles[i]),
                    i < bodies.length ? bodies[i] : ""));
        }
    }

    private LinearLayout section(String title, String body) {
        LinearLayout card = new LinearLayout(this, null, 0, R.style.Card);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 18);
        card.setPadding(pad, Ui.dp(this, 16), pad, Ui.dp(this, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(getResources().getDimensionPixelSize(R.dimen.gutter));
        lp.setMarginEnd(getResources().getDimensionPixelSize(R.dimen.gutter));
        lp.bottomMargin = Ui.dp(this, 12);
        card.setLayoutParams(lp);
        TextView head = new TextView(this, null, 0, R.style.T_Title);
        head.setText(title);
        card.addView(head);
        TextView text = new TextView(this, null, 0, R.style.T_Body);
        text.setText(body);
        text.setLineSpacing(0, 1.35f);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Ui.dp(this, 6);
        card.addView(text, tp);
        return card;
    }
}
