package com.linlijiewu.app.ui.auth;

import android.content.Context;
import android.widget.EditText;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.linlijiewu.app.R;

/** 密保问题的常用选项，选中后填进输入框，仍可修改。 */
public final class SecurityQuestions {
    private SecurityQuestions() {
    }

    public static void pick(Context context, EditText target) {
        String[] options = context.getResources().getStringArray(R.array.security_questions);
        new MaterialAlertDialogBuilder(context).setTitle(R.string.auth_question_pick).setItems(options, (dialog, which) -> {
            target.setError(null);
            target.setText(options[which]);
            target.setSelection(target.length());
        }).show();
    }
}
