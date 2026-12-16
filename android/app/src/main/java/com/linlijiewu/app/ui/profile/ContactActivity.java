package com.linlijiewu.app.ui.profile;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.AuthData;
import com.linlijiewu.app.databinding.ActivityContactBinding;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import retrofit2.Call;

/** 联系方式：只管交接时给对方看的微信或电话，说明可见范围；公开资料在 ProfileEditActivity 修改。 */
public class ContactActivity extends AppCompatActivity {
    private ActivityContactBinding binding;
    private Call<?> call;
    /** 服务端当前昵称；PUT 要求带昵称，没取到前不允许保存。 */
    private String nickname;
    private String savedContact;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Session.isLoggedIn(this)) {
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        binding = ActivityContactBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        binding.top.title.setText(R.string.contact_title);
        Ui.back(this, binding.top.back);
        binding.contactInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { renderCounter(); }
        });
        renderCounter();
        if (state != null && state.getString("nickname") != null) {
            nickname = state.getString("nickname");
            savedContact = state.getString("contact");
            ready();
            return;
        }
        load();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("nickname", nickname);
        out.putString("contact", savedContact);
    }

    private void renderCounter() {
        binding.contactCounter.setText(getString(R.string.profile_edit_counter, binding.contactInput.length(), ProfileForm.CONTACT_MAX));
    }

    private void load() {
        setBusy(true, R.string.profile_edit_loading);
        binding.state.setVisibility(View.GONE);
        var request = ApiClient.authenticated(this).me();
        call = request;
        request.enqueue(new ApiCallback<>(this, user -> {
            nickname = user.nickname;
            savedContact = user.contact;
            binding.contactInput.setText(user.contact);
            binding.contactInput.setSelection(binding.contactInput.length());
            ready();
        }, message -> {
            binding.state.setVisibility(View.VISIBLE);
            binding.state.setText(getString(R.string.profile_edit_load_failed, message));
            binding.save.setEnabled(true);
            binding.save.setText(R.string.profile_edit_retry);
            binding.save.setOnClickListener(v -> load());
        }, () -> { }));
    }

    private void ready() {
        setBusy(false, 0);
        binding.save.setOnClickListener(v -> save());
    }

    private void save() {
        ProfileForm form = ProfileForm.of(nickname, binding.contactInput.getText().toString());
        if (form.error != null) {
            binding.contactInput.setError(getString(R.string.profile_edit_too_long, ProfileForm.CONTACT_MAX));
            return;
        }
        if (form.sameAs(nickname, savedContact)) {
            finish();
            return;
        }
        setBusy(true, R.string.profile_edit_saving);
        // 不带 bio、avatarImageId：服务端保持原值
        var request = ApiClient.authenticated(this).updateMe(new AuthData.Profile(form.nickname, form.contact));
        call = request;
        request.enqueue(new ApiCallback<>(this, user -> {
            Toast.makeText(this, form.contact == null ? R.string.contact_cleared : R.string.contact_saved, Toast.LENGTH_SHORT).show();
            finish();
        }, message -> {
            setBusy(false, 0);
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }, () -> { }));
    }

    private void setBusy(boolean busy, int label) {
        binding.save.setEnabled(!busy);
        binding.save.setText(busy ? label : R.string.profile_edit_save);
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
