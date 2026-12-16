package com.linlijiewu.app.ui.profile;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.AuthData;
import com.linlijiewu.app.databinding.ActivityProfileEditBinding;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import retrofit2.Call;

/** 编辑资料（GET / PUT /users/me）：修改昵称与联系方式；用户名不可改。 */
public class ProfileEditActivity extends AppCompatActivity {
    private static final String EXTRA_FOCUS_CONTACT = "focus_contact";

    private ActivityProfileEditBinding binding;
    private Call<?> call;
    private AuthData.User loaded;
    private static final String KEY_LOADED = "loaded";
    private static final String KEY_USERNAME = "loaded_username";
    private static final String KEY_NICKNAME = "loaded_nickname";
    private static final String KEY_CONTACT = "loaded_contact";

    /** 未登录时转到登录页。 */
    public static void open(Context context, boolean focusContact) {
        if (!Session.isLoggedIn(context)) {
            context.startActivity(new Intent(context, AuthActivity.class).putExtra("relogin", true));
            return;
        }
        context.startActivity(new Intent(context, ProfileEditActivity.class).putExtra(EXTRA_FOCUS_CONTACT, focusContact));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        binding = ActivityProfileEditBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        binding.top.title.setText(R.string.profile_edit_title);
        Ui.back(this, binding.top.back);
        counter(binding.nicknameInput, binding.nicknameCounter, ProfileForm.NICKNAME_MAX);
        counter(binding.contactInput, binding.contactCounter, ProfileForm.CONTACT_MAX);
        binding.username.setText(getString(R.string.profile_edit_username_value, Session.username(this)));
        binding.save.setOnClickListener(v -> save());
        if (state != null && state.getBoolean(KEY_LOADED)) {
            // 旋转等重建：服务端基准值从状态里恢复，输入框里未保存的修改由系统恢复，不再重新 GET 覆盖
            loaded = new AuthData.User();
            loaded.username = state.getString(KEY_USERNAME);
            loaded.nickname = state.getString(KEY_NICKNAME);
            loaded.contact = state.getString(KEY_CONTACT);
            binding.username.setText(getString(R.string.profile_edit_username_value, loaded.username));
            binding.state.setVisibility(View.GONE);
            setBusy(false, 0);
            return;
        }
        binding.nicknameInput.setText(Session.nickname(this));
        load();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (loaded != null) {
            out.putBoolean(KEY_LOADED, true);
            out.putString(KEY_USERNAME, loaded.username);
            out.putString(KEY_NICKNAME, loaded.nickname);
            out.putString(KEY_CONTACT, loaded.contact);
        }
    }

    private void counter(EditText input, TextView counter, int max) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { counter.setText(getString(R.string.profile_edit_counter, s.length(), max)); }
        });
        counter.setText(getString(R.string.profile_edit_counter, input.length(), max));
    }

    /** 先取服务端最新资料（联系方式只存在服务端），取到前不允许保存，避免把未知的联系方式清空。 */
    private void load() {
        setBusy(true, R.string.profile_edit_loading);
        var request = ApiClient.authenticated(this).me();
        call = request;
        request.enqueue(new ApiCallback<>(this, user -> {
            loaded = user;
            binding.username.setText(getString(R.string.profile_edit_username_value, user.username));
            binding.nicknameInput.setText(user.nickname);
            binding.contactInput.setText(user.contact == null ? "" : user.contact);
            Session.updateNickname(this, user.nickname);
            binding.state.setVisibility(View.GONE);
            setBusy(false, 0);
            EditText focus = getIntent().getBooleanExtra(EXTRA_FOCUS_CONTACT, false) ? binding.contactInput : binding.nicknameInput;
            focus.requestFocus();
            focus.setSelection(focus.length());
        }, message -> {
            binding.state.setVisibility(View.VISIBLE);
            binding.state.setText(getString(R.string.profile_edit_load_failed, message));
            binding.save.setEnabled(true);
            binding.save.setText(R.string.profile_edit_retry);
            binding.save.setOnClickListener(v -> {
                binding.save.setOnClickListener(x -> save());
                load();
            });
        }, () -> { }));
    }

    private void save() {
        if (loaded == null) {
            load();
            return;
        }
        ProfileForm form = ProfileForm.of(binding.nicknameInput.getText().toString(), binding.contactInput.getText().toString());
        if (form.error != null) {
            switch (form.error) {
                case NICKNAME_EMPTY: binding.nicknameInput.setError(getString(R.string.profile_edit_nickname_empty)); break;
                case NICKNAME_TOO_LONG: binding.nicknameInput.setError(getString(R.string.profile_edit_too_long, ProfileForm.NICKNAME_MAX)); break;
                default: binding.contactInput.setError(getString(R.string.profile_edit_too_long, ProfileForm.CONTACT_MAX)); break;
            }
            return;
        }
        if (form.sameAs(loaded.nickname, loaded.contact)) {
            finish();
            return;
        }
        setBusy(true, R.string.profile_edit_saving);
        var request = ApiClient.authenticated(this).updateMe(new AuthData.Profile(form.nickname, form.contact));
        call = request;
        request.enqueue(new ApiCallback<>(this, user -> {
            Session.updateNickname(this, user.nickname);
            Toast.makeText(this, R.string.profile_edit_saved, Toast.LENGTH_SHORT).show();
            finish();
        }, message -> {
            setBusy(false, 0);
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }, () -> { }));
    }

    private void setBusy(boolean busy, int label) {
        binding.save.setEnabled(!busy);
        binding.save.setText(busy ? label : R.string.profile_edit_save);
        binding.nicknameInput.setEnabled(!busy);
        binding.contactInput.setEnabled(!busy);
    }

    @Override
    protected void onDestroy() {
        if (call != null) {
            call.cancel();
        }
        super.onDestroy();
    }
}
