package com.linlijiewu.app.ui.auth;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.snackbar.Snackbar;
import com.linlijiewu.app.R;
import com.linlijiewu.app.databinding.ActivityAuthBinding;
import com.linlijiewu.app.ui.common.LoadingDialog;
import com.linlijiewu.app.ui.common.Motion;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.main.HomeActivity;
import com.linlijiewu.app.ui.profile.ArticleActivity;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiResponse;
import com.linlijiewu.app.data.remote.AuthData;
import retrofit2.Call;

/**
 * 启动页兼登录注册页。已登录或已选择游客时直接进入首页。
 * 注册、登录由服务端验证，成功后保存 Token。
 */
public class AuthActivity extends AppCompatActivity {
    private ActivityAuthBinding binding;
    private boolean registerMode = true;
    private Call<ApiResponse<AuthData>> activeCall;
    private LoadingDialog loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean relogin = getIntent().getBooleanExtra("relogin", false);
        if (!relogin && Session.hasEntered(this)) {
            enterHome(false);
            return;
        }
        EdgeToEdge.enable(this);
        binding = ActivityAuthBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.content);
        Ui.padBottom(binding.content);

        binding.tabRegister.setOnClickListener(v -> setMode(true));
        binding.tabLogin.setOnClickListener(v -> setMode(false));
        binding.submit.setOnClickListener(v -> submit());
        binding.guest.setOnClickListener(v -> {
            Session.guest(this);
            enterHome(true);
        });
        binding.agreeText.setOnClickListener(v -> binding.agree.toggle());
        binding.agreeTerms.setOnClickListener(v -> ArticleActivity.openTerms(this));
        binding.agreePrivacy.setOnClickListener(v -> ArticleActivity.openPrivacy(this));
        binding.pickQuestion.setOnClickListener(v -> SecurityQuestions.pick(this, binding.question));
        binding.forgot.setOnClickListener(v -> RecoveryActivity.open(this, binding.username.getText().toString().trim()));
        String last = Session.lastUsername(this);
        if (savedInstanceState == null && !last.isEmpty()) { binding.username.setText(last); }
        // 这台手机登录过账号时默认进登录页，避免误以为要重新注册
        setMode(savedInstanceState == null ? !relogin && last.isEmpty() : savedInstanceState.getBoolean("register"));
        Motion.stagger(binding.content, 80);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("register", registerMode);
    }

    private void setMode(boolean register) {
        registerMode = register;
        style(binding.tabRegister, register);
        style(binding.tabLogin, !register);
        binding.registerFields.setVisibility(register ? View.VISIBLE : View.GONE);
        binding.forgot.setVisibility(register ? View.GONE : View.VISIBLE);
        binding.submit.setText(register ? R.string.auth_submit_register : R.string.auth_submit_login);
    }

    private void style(TextView tab, boolean on) {
        tab.setSelected(on);
        tab.setTextSize(on ? 20 : 17);
        tab.setTypeface(null, on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }

    private void submit() {
        String username = binding.username.getText().toString().trim();
        String password = binding.password.getText().toString();
        String nickname = binding.nickname.getText().toString().trim();
        String question = binding.question.getText().toString().trim();
        String answer = binding.answer.getText().toString().trim();
        int usernameError = PasswordRules.username(username);
        if (usernameError != 0) {
            error(binding.username, usernameError);
            return;
        }
        int passwordError = PasswordRules.password(password);
        if (passwordError != 0) {
            error(binding.password, passwordError);
            return;
        }
        if (registerMode && (nickname.isEmpty() || nickname.length() > 32)) {
            error(binding.nickname, R.string.auth_err_nickname);
            return;
        }
        if (registerMode && question.isEmpty() != answer.isEmpty()) {
            error(question.isEmpty() ? binding.question : binding.answer, R.string.auth_question_pair);
            return;
        }
        if (!binding.agree.isChecked()) {
            Snackbar.make(binding.getRoot(), R.string.auth_err_agree, Snackbar.LENGTH_SHORT).show();
            return;
        }
        setBusy(true);
        loading = new LoadingDialog(this);
        loading.show(registerMode ? R.string.loading_register : R.string.loading_login);
        var api = ApiClient.create(BuildConfig.SERVER_BASE_URL, () -> null);
        AuthData.Register register = new AuthData.Register(username, password, nickname, binding.contact.getText().toString().trim());
        if (!question.isEmpty()) {
            register.securityQuestion = question;
            register.securityAnswer = answer;
        }
        activeCall = registerMode ? api.register(register) : api.login(new AuthData.Login(username, password));
        activeCall.enqueue(new ApiCallback<>(this, data -> {
            if (!valid(data)) {
                Snackbar.make(binding.getRoot(), R.string.network_response_failed, Snackbar.LENGTH_LONG).show();
                return;
            }
            Session.login(this, data);
            enterHome(true);
        }, message -> Snackbar.make(binding.getRoot(), message, Snackbar.LENGTH_LONG).show(), () -> {
            setBusy(false);
            loading.dismiss();
        }));
    }

    static boolean valid(AuthData data) {
        return data.token != null && !data.token.isEmpty() && data.expiresIn > 0 && data.user != null
                && data.user.id > 0 && data.user.username != null && data.user.nickname != null;
    }

    private void setBusy(boolean busy) {
        binding.submit.setEnabled(!busy);
        binding.guest.setEnabled(!busy);
        binding.tabLogin.setEnabled(!busy);
        binding.tabRegister.setEnabled(!busy);
        binding.username.setEnabled(!busy);
        binding.password.setEnabled(!busy);
        binding.nickname.setEnabled(!busy);
        binding.contact.setEnabled(!busy);
        binding.question.setEnabled(!busy);
        binding.answer.setEnabled(!busy);
        binding.pickQuestion.setEnabled(!busy);
        binding.forgot.setEnabled(!busy);
    }

    @Override
    protected void onDestroy() {
        if (activeCall != null) { activeCall.cancel(); }
        if (loading != null) { loading.dismiss(); }
        super.onDestroy();
    }

    private void error(TextView field, int message) {
        field.setError(getString(message));
        field.requestFocus();
        if (Motion.enabled(this)) {
            binding.formCard.animate().translationX(Ui.dp(this, 8)).setDuration(60)
                    .withEndAction(() -> binding.formCard.animate().translationX(0)
                            .setInterpolator(Motion.spring(this)).setDuration(360).start()).start();
        }
    }

    private void enterHome(boolean animate) {
        startActivity(new Intent(this, HomeActivity.class));
        if (animate) {
            overridePendingTransition(R.anim.tab_enter, R.anim.tab_exit);
        } else {
            overridePendingTransition(0, 0);
        }
        finish();
    }
}
