package com.linlijiewu.app.ui.profile;

import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.AuthData;
import com.linlijiewu.app.databinding.ActivitySecurityBinding;
import com.linlijiewu.app.ui.auth.PasswordRules;
import com.linlijiewu.app.ui.auth.SecurityQuestions;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import retrofit2.Call;

/** 账号安全（PUT /users/me/security）：设置或更换找回账号用的密保问题，需要验证当前密码。 */
public class SecurityActivity extends AppCompatActivity {
    private ActivitySecurityBinding binding;
    private Call<?> call;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Session.isLoggedIn(this)) {
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        binding = ActivitySecurityBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        binding.top.title.setText(R.string.profile_f_security);
        Ui.back(this, binding.top.back);
        binding.pickQuestion.setOnClickListener(v -> SecurityQuestions.pick(this, binding.question));
        binding.save.setOnClickListener(v -> save());
        load();
    }

    private void load() {
        binding.save.setEnabled(false);
        binding.state.setText(R.string.profile_edit_loading);
        binding.state.setOnClickListener(null);
        var request = ApiClient.authenticated(this).me();
        call = request;
        request.enqueue(new ApiCallback<>(this, user -> {
            boolean supported = user.bio != null;
            binding.save.setEnabled(supported);
            binding.state.setText(!supported ? getString(R.string.security_state_old)
                    : user.securityQuestion == null ? getString(R.string.security_state_off)
                    : getString(R.string.security_state_on, user.securityQuestion));
        }, message -> {
            binding.state.setText(getString(R.string.messages_retry, message));
            binding.state.setOnClickListener(v -> load());
        }, () -> { }));
    }

    private void save() {
        String question = binding.question.getText().toString().trim();
        String answer = binding.answer.getText().toString().trim();
        String password = binding.password.getText().toString();
        if (missing(binding.question, question, R.string.auth_question_hint)
                || missing(binding.answer, answer, R.string.auth_answer_hint)
                || missing(binding.password, password, R.string.security_password_hint)) {
            return;
        }
        int invalid = PasswordRules.password(password);
        if (invalid != 0) {
            binding.password.setError(getString(invalid));
            binding.password.requestFocus();
            return;
        }
        binding.save.setEnabled(false);
        binding.save.setText(R.string.profile_edit_saving);
        var request = ApiClient.authenticated(this).updateSecurity(new AuthData.Security(password, question, answer));
        call = request;
        request.enqueue(new ApiCallback<>(this, user -> {
            Toast.makeText(this, R.string.security_saved, Toast.LENGTH_SHORT).show();
            finish();
        }, message -> Toast.makeText(this, message, Toast.LENGTH_LONG).show(), () -> {
            binding.save.setEnabled(true);
            binding.save.setText(R.string.security_save);
        }));
    }

    private boolean missing(TextView field, String value, int message) {
        if (!value.isEmpty()) {
            return false;
        }
        field.setError(getString(message));
        field.requestFocus();
        return true;
    }

    @Override
    protected void onDestroy() {
        if (call != null) {
            call.cancel();
        }
        super.onDestroy();
    }
}
