package com.linlijiewu.app.ui.profile;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.AuthData;
import com.linlijiewu.app.databinding.ActivityProfileEditBinding;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.common.Avatars;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.util.ImageCompressor;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import retrofit2.Call;

/** 编辑公开资料（GET / PUT /users/me）：头像、昵称、个人简介；联系方式在 ContactActivity 单独设置，用户名不可改。 */
public class ProfileEditActivity extends AppCompatActivity {
    private static final int BIO_MAX = 100;
    private static final int AVATAR_SIZE = 512;

    private ActivityProfileEditBinding binding;
    private Call<?> call;
    private AuthData.User loaded;
    /** 新选的头像（缓存目录里的文件），保存时才上传。 */
    private File pendingAvatar;
    private boolean removeAvatar;
    /** 正在后台裁剪的图片。 */
    private Uri processingAvatar;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<PickVisualMediaRequest> avatarLauncher = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), this::processAvatar);

    /** 未登录时转到登录页。 */
    public static void open(Context context) {
        if (!Session.isLoggedIn(context)) {
            context.startActivity(new Intent(context, AuthActivity.class).putExtra("relogin", true));
            return;
        }
        context.startActivity(new Intent(context, ProfileEditActivity.class));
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
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leave(); }
        });
        counter(binding.nicknameInput, binding.nicknameCounter, ProfileForm.NICKNAME_MAX);
        counter(binding.bioInput, binding.bioCounter, BIO_MAX);
        binding.username.setText(getString(R.string.profile_edit_username_value, Session.username(this)));
        binding.save.setOnClickListener(v -> save());
        binding.avatar.setOnClickListener(v -> pickAvatar());
        binding.changeAvatar.setOnClickListener(v -> pickAvatar());
        binding.removeAvatar.setOnClickListener(v -> {
            clearPending();
            removeAvatar = true;
            renderAvatar();
        });
        if (state != null && state.getBoolean("loaded")) {
            // 旋转等重建：服务端基准值从状态里恢复，输入框里未保存的修改由系统恢复，不再重新 GET 覆盖
            loaded = new AuthData.User();
            loaded.username = state.getString("username");
            loaded.nickname = state.getString("nickname");
            loaded.contact = state.getString("contact");
            loaded.avatarUrl = state.getString("avatar_url");
            loaded.bio = state.getString("bio");
            removeAvatar = state.getBoolean("remove_avatar");
            pendingAvatar = existing(state.getString("pending_avatar"));
            ready();
            if (state.getString("processing_avatar") != null) {
                // 图片还没处理完就旋转了屏幕，重新处理，不丢用户刚选的头像
                processAvatar(Uri.parse(state.getString("processing_avatar")));
            }
            return;
        }
        binding.nicknameInput.setText(Session.nickname(this));
        Avatars.bind(binding.avatar, Session.nickname(this), Session.avatarUrl(this));
        load();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (loaded != null) {
            out.putBoolean("loaded", true);
            out.putString("username", loaded.username);
            out.putString("nickname", loaded.nickname);
            out.putString("contact", loaded.contact);
            out.putString("avatar_url", loaded.avatarUrl);
            out.putString("bio", loaded.bio);
            out.putBoolean("remove_avatar", removeAvatar);
            out.putString("pending_avatar", pendingAvatar == null ? null : pendingAvatar.getPath());
            out.putString("processing_avatar", processingAvatar == null ? null : processingAvatar.toString());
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

    /** 先取服务端最新资料（PUT 要带上联系方式），取到前不允许保存，避免把未知的联系方式清空。 */
    private void load() {
        setBusy(true, R.string.profile_edit_loading);
        var request = ApiClient.authenticated(this).me();
        call = request;
        request.enqueue(new ApiCallback<>(this, user -> {
            loaded = user;
            binding.nicknameInput.setText(user.nickname);
            binding.nicknameInput.setSelection(binding.nicknameInput.length());
            binding.bioInput.setText(user.bio);
            Session.updateProfile(this, user);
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
        binding.username.setText(getString(R.string.profile_edit_username_value, loaded.username));
        binding.save.setOnClickListener(v -> save());
        boolean supported = loaded.bio != null;
        binding.bioRow.setVisibility(supported ? View.VISIBLE : View.GONE);
        binding.state.setVisibility(supported ? View.GONE : View.VISIBLE);
        if (!supported) {
            binding.state.setText(R.string.profile_edit_old_server);
        }
        setBusy(false, 0);
        renderAvatar();
    }

    private void renderAvatar() {
        boolean supported = loaded.bio != null;
        if (pendingAvatar != null) {
            Avatars.show(binding.avatar, loaded.nickname, pendingAvatar);
        } else {
            Avatars.bind(binding.avatar, loaded.nickname, removeAvatar ? null : loaded.avatarUrl);
        }
        binding.changeAvatar.setVisibility(supported ? View.VISIBLE : View.GONE);
        binding.avatar.setClickable(supported);
        binding.removeAvatar.setVisibility(supported && (pendingAvatar != null || loaded.avatarUrl != null && !removeAvatar)
                ? View.VISIBLE : View.GONE);
    }

    private void pickAvatar() {
        if (loaded != null && loaded.bio != null && binding.save.isEnabled()) {
            avatarLauncher.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
        }
    }

    private void processAvatar(Uri uri) {
        if (uri == null) {
            return;
        }
        processingAvatar = uri;
        setBusy(true, R.string.recovery_busy);
        File target = new File(getCacheDir(), "avatar-" + System.currentTimeMillis() + ".jpg");
        worker.execute(() -> {
            boolean done = false;
            try {
                writeSquare(ImageCompressor.compress(getApplicationContext(), uri).jpeg, target);
                done = true;
            } catch (Exception exception) {
                target.delete();
            }
            boolean success = done;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    target.delete();
                    return;
                }
                processingAvatar = null;
                setBusy(false, 0);
                if (!success) {
                    Toast.makeText(this, R.string.profile_edit_avatar_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                clearPending();
                pendingAvatar = target;
                removeAvatar = false;
                renderAvatar();
            });
        });
    }

    /** 进程被回收后缓存可能已被系统清掉，文件不在就当没选过。 */
    private static File existing(String path) {
        File file = path == null ? null : new File(path);
        return file != null && file.isFile() ? file : null;
    }

    /** 取中间的正方形并缩到不超过 512，头像不需要更大。 */
    private static void writeSquare(byte[] jpeg, File target) throws IOException {
        Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (source == null) {
            throw new IOException("图片解码失败");
        }
        int edge = Math.min(source.getWidth(), source.getHeight());
        Bitmap square = Bitmap.createBitmap(source, (source.getWidth() - edge) / 2, (source.getHeight() - edge) / 2, edge, edge);
        Bitmap scaled = edge <= AVATAR_SIZE ? square : Bitmap.createScaledBitmap(square, AVATAR_SIZE, AVATAR_SIZE, true);
        try (FileOutputStream output = new FileOutputStream(target)) {
            scaled.compress(Bitmap.CompressFormat.JPEG, 88, output);
        }
    }

    private void clearPending() {
        if (pendingAvatar != null) {
            pendingAvatar.delete();
            pendingAvatar = null;
        }
    }

    private String bio() {
        return binding.bioInput.getText().toString().trim();
    }

    private boolean changed(ProfileForm form) {
        return !form.sameAs(loaded.nickname, loaded.contact) || pendingAvatar != null || removeAvatar
                || loaded.bio != null && !bio().equals(loaded.bio);
    }

    private void save() {
        ProfileForm form = ProfileForm.of(binding.nicknameInput.getText().toString(), loaded.contact);
        if (form.error != null) {
            binding.nicknameInput.setError(form.error == ProfileForm.Error.NICKNAME_EMPTY ? getString(R.string.profile_edit_nickname_empty)
                    : getString(R.string.profile_edit_too_long, ProfileForm.NICKNAME_MAX));
            return;
        }
        if (!changed(form)) {
            finish();
            return;
        }
        setBusy(true, R.string.profile_edit_saving);
        if (pendingAvatar == null) {
            update(form, removeAvatar ? "" : null);
            return;
        }
        var upload = ApiClient.authenticated(this).upload(MultipartBody.Part.createFormData("file", "avatar.jpg",
                RequestBody.create(pendingAvatar, MediaType.parse("image/jpeg"))));
        call = upload;
        upload.enqueue(new ApiCallback<>(this, image -> update(form, image.imageId), this::failed, () -> { }));
    }

    /** avatarImageId：null 不改头像，空串恢复默认。 */
    private void update(ProfileForm form, String avatarImageId) {
        AuthData.Profile profile = new AuthData.Profile(form.nickname, form.contact);
        if (loaded.bio != null) {
            profile.bio = bio();
            profile.avatarImageId = avatarImageId;
        }
        var request = ApiClient.authenticated(this).updateMe(profile);
        call = request;
        request.enqueue(new ApiCallback<>(this, user -> {
            Session.updateProfile(this, user);
            clearPending();
            Toast.makeText(this, R.string.profile_edit_saved, Toast.LENGTH_SHORT).show();
            finish();
        }, this::failed, () -> { }));
    }

    private void failed(String message) {
        setBusy(false, 0);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void leave() {
        if (loaded == null || !changed(ProfileForm.of(binding.nicknameInput.getText().toString(), loaded.contact))) {
            finish();
            return;
        }
        new MaterialAlertDialogBuilder(this).setMessage(R.string.profile_edit_discard)
                .setNegativeButton(R.string.publish_leave_stay, null)
                .setPositiveButton(R.string.publish_leave_discard, (d, w) -> {
                    clearPending();
                    finish();
                }).show();
    }

    private void setBusy(boolean busy, int label) {
        binding.save.setEnabled(!busy);
        binding.save.setText(busy ? label : R.string.profile_edit_save);
        binding.nicknameInput.setEnabled(!busy);
        binding.bioInput.setEnabled(!busy);
        binding.removeAvatar.setEnabled(!busy);
    }

    @Override
    protected void onDestroy() {
        if (call != null) {
            call.cancel();
        }
        worker.shutdownNow();
        if (isFinishing()) {
            clearPending();
        }
        super.onDestroy();
    }
}
