package com.linlijiewu.app.ui.auth;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.snackbar.Snackbar;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.AuthData;
import com.linlijiewu.app.data.remote.LinliApi;
import com.linlijiewu.app.databinding.ActivityRecoveryBinding;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.main.HomeActivity;
import retrofit2.Call;

/** 找回账号：输入用户名 → 回答密保问题并设置新密码 → 直接登录。 */
public class RecoveryActivity extends AppCompatActivity {
    private static final String EXTRA_USERNAME = "username";

    private ActivityRecoveryBinding binding;
    private LinliApi api;
    private Call<?> call;
    /** 已查到密保问题的用户名；为 null 时停在第一步。 */
    private String username;

    public static void open(Context context, String username) {
        context.startActivity(new Intent(context, RecoveryActivity.class).putExtra(EXTRA_USERNAME, username));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        binding = ActivityRecoveryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        binding.top.title.setText(R.string.recovery_title);
        Ui.back(this, binding.top.back);
        api = ApiClient.create(BuildConfig.SERVER_BASE_URL, () -> null);
        binding.change.setOnClickListener(v -> show(null, null));
        binding.submit.setOnClickListener(v -> {
            if (username == null) {
                lookup();
            } else {
                reset();
            }
        });
        if (state == null) {
            binding.username.setText(getIntent().getStringExtra(EXTRA_USERNAME));
            show(null, null);
        } else {
            show(state.getString("username"), state.getString("question"));
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("username", username);
        out.putString("question", binding.question.getText().toString());
    }

    private void show(String name, String question) {
        username = name;
        boolean found = name != null;
        binding.username.setEnabled(!found);
        binding.answerCard.setVisibility(found ? View.VISIBLE : View.GONE);
        binding.change.setVisibility(found ? View.VISIBLE : View.GONE);
        binding.question.setText(question);
        binding.submit.setText(found ? R.string.recovery_submit : R.string.recovery_next);
        if (!found) {
            binding.answer.setText("");
            binding.password.setText("");
            binding.confirm.setText("");
        }
    }

    private void lookup() {
        String name = binding.username.getText().toString().trim();
        if (error(binding.username, PasswordRules.username(name))) {
            return;
        }
        setBusy(true);
        var request = api.recoveryQuestion(new AuthData.RecoveryLookup(name));
        call = request;
        request.enqueue(new ApiCallback<>(this, data -> {
            show(data.username, data.question);
            binding.answer.requestFocus();
        }, this::message, () -> setBusy(false)));
    }

    private void reset() {
        String answer = binding.answer.getText().toString().trim();
        String password = binding.password.getText().toString();
        if (error(binding.answer, answer.isEmpty() ? R.string.auth_answer_hint : 0)
                || error(binding.password, PasswordRules.password(password))
                || error(binding.confirm, password.equals(binding.confirm.getText().toString()) ? 0 : R.string.recovery_mismatch)) {
            return;
        }
        setBusy(true);
        var request = api.resetPassword(new AuthData.RecoveryReset(username, answer, password));
        call = request;
        request.enqueue(new ApiCallback<>(this, data -> {
            if (!AuthActivity.valid(data)) {
                message(getString(R.string.network_response_failed));
                return;
            }
            Session.login(this, data);
            Toast.makeText(this, R.string.recovery_done, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, HomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        }, this::message, () -> setBusy(false)));
    }

    private void setBusy(boolean busy) {
        binding.submit.setEnabled(!busy);
        binding.change.setEnabled(!busy);
        binding.submit.setText(busy ? R.string.recovery_busy : username == null ? R.string.recovery_next : R.string.recovery_submit);
    }

    private boolean error(TextView field, int message) {
        if (message == 0) {
            return false;
        }
        field.setError(getString(message));
        field.requestFocus();
        return true;
    }

    private void message(String text) {
        Snackbar.make(binding.getRoot(), text, Snackbar.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        if (call != null) {
            call.cancel();
        }
        super.onDestroy();
    }
}
