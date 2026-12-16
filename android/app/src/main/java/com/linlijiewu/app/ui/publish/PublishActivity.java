package com.linlijiewu.app.ui.publish;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.bumptech.glide.Glide;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.local.DraftStore;
import com.linlijiewu.app.data.model.Category;
import com.linlijiewu.app.data.remote.*;
import com.linlijiewu.app.databinding.ActivityPublishBinding;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.common.*;
import com.linlijiewu.app.ui.item.ItemDetailActivity;
import com.linlijiewu.app.ui.profile.DraftsActivity;
import com.linlijiewu.app.util.ImageCompressor;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import retrofit2.Call;

/**
 * 发布 / 编辑物品。点“发布”总是打开空白表单；只有用户点“存草稿”（或离开时选择保存）才写入草稿箱，
 * 从草稿箱打开的草稿再次保存时只更新它自己。旋转、进程重建由 onSaveInstanceState 恢复，不借用草稿。
 */
public class PublishActivity extends AppCompatActivity {
    public static final String EXTRA_EDIT_ID = "edit_item_id";
    private static final String EXTRA_DRAFT_ID = "draft_id";
    private ActivityPublishBinding binding;
    private Category category = Category.CAMPING;
    private String pickupLabel;
    private Double pickupLat;
    private Double pickupLng;
    private String imageId;
    /** 本次选的封面文件名；编辑已发布物品且没换图时为 null，用 coverUrl 显示。 */
    private String photoFile;
    private String coverUrl;
    /** 已存草稿引用的封面，离开时不能删。 */
    private String savedPhoto;
    /** 上次保存（或打开）时的表单内容，用来判断有没有未保存的改动。 */
    private String baseline;
    private long draftId;
    private long editId;
    private boolean editLoaded;
    private boolean busy;
    private LinliApi api;
    private Call<?> activeCall;
    private LoadingDialog loading;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private DraftStore drafts;

    private final ActivityResultLauncher<Intent> pickupLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    if (data.hasExtra(PickupActivity.EXTRA_LAT) && data.hasExtra(PickupActivity.EXTRA_LNG)) {
                        pickupLabel = data.getStringExtra(PickupActivity.EXTRA_LABEL);
                        pickupLat = data.getDoubleExtra(PickupActivity.EXTRA_LAT, 0);
                        pickupLng = data.getDoubleExtra(PickupActivity.EXTRA_LNG, 0);
                        binding.pickupValue.setText(pickupLabel);
                        Motion.bounce(binding.pickupValue);
                    }
                }
            });
    private final ActivityResultLauncher<PickVisualMediaRequest> photoLauncher = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), this::processPhoto);

    /** 打开空白发布页。 */
    public static void open(Activity from) {
        openDraft(from, 0);
    }

    /** 继续编辑草稿箱里的一份草稿。 */
    public static void openDraft(Activity from, long draftId) {
        from.startActivity(new Intent(from, PublishActivity.class).putExtra(EXTRA_DRAFT_ID, draftId));
        from.overridePendingTransition(R.anim.sheet_up, R.anim.scale_back);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Session.isLoggedIn(this)) {
            startActivity(new Intent(this, AuthActivity.class).putExtra("relogin", true));
            Toast.makeText(this, R.string.auth_login_needed, Toast.LENGTH_LONG).show();
            finish(); return;
        }
        editId = getIntent().getLongExtra(EXTRA_EDIT_ID, 0);
        drafts = new DraftStore(this);
        api = ApiClient.authenticated(this);
        EdgeToEdge.enable(this);
        binding = ActivityPublishBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.topBar); Ui.padBottom(binding.bottomBar);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leave(PublishActivity.this::finish); }
        });
        binding.close.setOnClickListener(v -> leave(this::finish));
        binding.titleInput.setText(""); binding.descInput.setText("");
        if (state != null) { restoreState(state); }
        else {
            drafts.cleanOrphanPhotos(Session.userId(this));
            if (editId == 0) { openDraftFromIntent(); }
            baseline = snapshot();
        }
        binding.pickupValue.setText(pickupLabel == null ? getString(R.string.publish_pickup_choose) : pickupLabel);
        renderCategories();
        counter(binding.titleInput, binding.titleCounter, R.string.publish_counter_title);
        counter(binding.descInput, binding.descCounter, R.string.publish_counter_desc);
        previewPhoto();
        binding.photo.setOnClickListener(v -> photoLauncher.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build()));
        binding.pickupRow.setOnClickListener(v -> pickupLauncher.launch(PickupActivity.pickup(this, pickupLat, pickupLng, pickupLabel)));
        binding.saveDraft.setVisibility(editId == 0 ? View.VISIBLE : View.GONE);
        binding.saveDraft.setOnClickListener(v -> {
            if (saveDraft()) { Toast.makeText(this, R.string.publish_draft_toast_box, Toast.LENGTH_SHORT).show(); }
        });
        binding.draftBox.setOnClickListener(v -> leave(() -> {
            startActivity(new Intent(this, DraftsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            finish();
        }));
        binding.submit.setOnClickListener(v -> submit());
        if (editId != 0) { binding.submit.setText(R.string.edit_save); if (!editLoaded) { loadEdit(); } }
        renderDraftBar(draftId == 0 ? null : getString(R.string.publish_draft_opened));
        Motion.stagger(binding.content, 200);
    }

    @Override protected void onResume() {
        super.onResume();
        if (binding != null) { renderDraftBox(); }
    }

    private void openDraftFromIntent() {
        DraftStore.Draft draft = drafts.get(Session.userId(this), getIntent().getLongExtra(EXTRA_DRAFT_ID, 0));
        if (draft == null) { return; }
        draftId = draft.id;
        binding.titleInput.setText(draft.title);
        binding.descInput.setText(draft.description);
        category = Ui.category(draft.category);
        pickupLabel = draft.pickupLabel;
        pickupLat = draft.pickupLat;
        pickupLng = draft.pickupLng;
        imageId = draft.imageId;
        photoFile = savedPhoto = draft.photoFile;
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (binding == null) { return; }
        out.putString("category", category.name());
        out.putString("pickup_label", pickupLabel);
        if (pickupLat != null && pickupLng != null) { out.putDouble("pickup_lat", pickupLat); out.putDouble("pickup_lng", pickupLng); }
        out.putString("image_id", imageId); out.putString("photo_file", photoFile); out.putString("saved_photo", savedPhoto);
        out.putString("cover_url", coverUrl); out.putString("baseline", baseline);
        out.putLong("draft_id", draftId); out.putBoolean("edit_loaded", editLoaded);
    }

    /** 标题和描述由系统按控件 id 恢复，这里恢复其余字段。 */
    private void restoreState(Bundle state) {
        category = Ui.category(state.getString("category"));
        pickupLabel = state.getString("pickup_label");
        if (state.containsKey("pickup_lat")) { pickupLat = state.getDouble("pickup_lat"); pickupLng = state.getDouble("pickup_lng"); }
        imageId = state.getString("image_id"); photoFile = state.getString("photo_file"); savedPhoto = state.getString("saved_photo");
        coverUrl = state.getString("cover_url"); baseline = state.getString("baseline");
        draftId = state.getLong("draft_id"); editLoaded = state.getBoolean("edit_loaded");
    }

    private void loadEdit() {
        setBusy(true);
        var call = api.item(editId); activeCall = call;
        call.enqueue(new ApiCallback<>(this, item -> {
            if (!item.isMine) { showError(getString(R.string.auth_login_needed)); finish(); return; }
            binding.titleInput.setText(item.title); binding.descInput.setText(item.description);
            category = Ui.category(item.category); renderCategories();
            pickupLat = item.pickupLat; pickupLng = item.pickupLng; pickupLabel = item.pickupLabel;
            binding.pickupValue.setText(pickupLabel);
            if (item.coverUrl != null && item.coverUrl.matches("/files/[a-f0-9]{32}\\.png")) {
                coverUrl = item.coverUrl; imageId = item.coverUrl.substring(7, 39);
                previewPhoto();
            }
            editLoaded = true; baseline = snapshot();
        }, message -> { showError(message); binding.submit.setEnabled(false); }, () -> setBusy(false)));
    }
    private void processPhoto(Uri uri) {
        if (uri == null) { return; }
        setBusy(true);
        String name = DraftStore.newPhotoName(Session.userId(this));
        File target = drafts.photo(name);
        worker.execute(() -> {
            try {
                byte[] bytes = ImageCompressor.compress(getApplicationContext(), uri).jpeg;
                try (var output = new java.io.FileOutputStream(target)) { output.write(bytes); }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) { target.delete(); return; }
                    dropUnsavedPhoto();
                    photoFile = name; imageId = null; setBusy(false); previewPhoto();
                    Toast.makeText(this, R.string.publish_photo_ready, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception exception) {
                target.delete();
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) { setBusy(false); showError(getString(R.string.publish_photo_failed)); }
                });
            }
        });
    }
    /** 删除本次选了但没有被草稿引用的封面。 */
    private void dropUnsavedPhoto() {
        if (photoFile != null && !photoFile.equals(savedPhoto)) { drafts.deletePhoto(photoFile); }
    }
    /** 优先显示本机封面；只有已上传的图片编号时（旧草稿、编辑已发布物品）从服务器显示。 */
    private void previewPhoto() {
        Object model = photoFile != null && drafts.photo(photoFile).isFile() ? drafts.photo(photoFile)
                : imageId != null ? FileUrls.resolve(BuildConfig.SERVER_BASE_URL, coverUrl != null ? coverUrl : "/files/" + imageId + ".png") : null;
        if (model == null) { return; }
        android.view.ViewGroup.LayoutParams lp = binding.photoImage.getLayoutParams();
        lp.width = lp.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT; binding.photoImage.setLayoutParams(lp);
        binding.photo.setClipToOutline(true);
        binding.photoImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Glide.with(this).load(model).into(binding.photoImage);
    }
    private void submit() {
        if (busy) { return; }
        if (!Session.isLoggedIn(this)) { showError(getString(R.string.auth_login_needed)); return; }
        if (binding.titleInput.getText().toString().trim().isEmpty()) {
            binding.titleInput.setError(getString(R.string.publish_err_title)); return;
        }
        if (pickupLat == null || pickupLng == null || pickupLabel == null || pickupLabel.trim().isEmpty()) {
            showError(getString(R.string.publish_pickup_needed)); return;
        }
        setBusy(true);
        loading = new LoadingDialog(this); loading.show(R.string.loading_publish);
        if (imageId == null && photoFile != null && drafts.photo(photoFile).isFile()) {
            var part = MultipartBody.Part.createFormData("file", "publish.jpg",
                    RequestBody.create(drafts.photo(photoFile), MediaType.parse("image/jpeg")));
            var call = api.upload(part); activeCall = call;
            call.enqueue(new ApiCallback<>(this, uploaded -> {
                imageId = uploaded.imageId; sendItem();
            }, message -> { finishRequest(); showError(message); }, () -> { }));
        } else { sendItem(); }
    }
    private void sendItem() {
        ItemData.Write request = new ItemData.Write();
        request.title = binding.titleInput.getText().toString().trim();
        request.category = category.name(); request.description = binding.descInput.getText().toString();
        request.imageId = imageId; request.pickupLat = pickupLat; request.pickupLng = pickupLng; request.pickupLabel = pickupLabel;
        var call = editId == 0 ? api.publish(request) : api.edit(editId, request); activeCall = call;
        call.enqueue(new ApiCallback<>(this, item -> {
            dropUnsavedPhoto();
            if (draftId != 0) { drafts.delete(Session.userId(this), draftId); }
            startActivity(ItemDetailActivity.intent(this, item.id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
            finish();
        }, this::showError, this::finishRequest));
    }
    private void finishRequest() { setBusy(false); if (loading != null) { loading.dismiss(); } }
    private void setBusy(boolean value) {
        busy = value; binding.submit.setEnabled(!value); binding.photo.setEnabled(!value);
        binding.pickupRow.setEnabled(!value); binding.titleInput.setEnabled(!value); binding.descInput.setEnabled(!value);
        binding.saveDraft.setEnabled(!value);
        for (int i = 0; i < binding.categoryGroup.getChildCount(); i++) { binding.categoryGroup.getChildAt(i).setEnabled(!value); }
    }
    private void showError(String message) { Snackbar.make(binding.getRoot(), message, Snackbar.LENGTH_LONG).show(); }
    private void renderCategories() {
        binding.categoryGroup.removeAllViews();
        for (Category c : Category.values()) {
            TextView chip = new TextView(this, null, 0, R.style.Chip); chip.setText(c.label);
            chip.setCompoundDrawablesRelativeWithIntrinsicBounds(c.icon, 0, 0, 0);
            chip.setCompoundDrawablePadding(Ui.dp(this, 5));
            chip.getCompoundDrawablesRelative()[0].setBounds(0, 0, Ui.dp(this, 16), Ui.dp(this, 16));
            chip.setCompoundDrawablesRelative(chip.getCompoundDrawablesRelative()[0], null, null, null);
            chip.setSelected(c == category);
            chip.setOnClickListener(v -> { category = c; renderCategories(); });
            binding.categoryGroup.addView(chip);
        }
    }
    private void counter(TextView input, TextView counter, int format) {
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { counter.setText(getString(format, s.length())); }
        };
        input.addTextChangedListener(watcher); watcher.afterTextChanged(input.getEditableText());
    }

    /** 表单内容的快照。imageId 不参与：同一张封面上传后才有编号，不算用户改动。 */
    private String snapshot() {
        return Arrays.toString(new String[]{binding.titleInput.getText().toString(), binding.descInput.getText().toString(),
                category.name(), pickupLabel, String.valueOf(pickupLat), String.valueOf(pickupLng), photoFile});
    }
    /** 空白表单只切换过分类时不算有内容。 */
    private boolean isBlank() {
        return binding.titleInput.getText().toString().trim().isEmpty() && binding.descInput.getText().toString().trim().isEmpty()
                && pickupLabel == null && photoFile == null && imageId == null;
    }
    private boolean hasUnsavedChanges() {
        if (editId != 0) { return editLoaded && !snapshot().equals(baseline); }
        return draftId == 0 && isBlank() ? false : !snapshot().equals(baseline);
    }
    /** 离开发布页：有未保存内容时由用户决定存草稿、不保存还是继续编辑，不再自动写草稿。 */
    private void leave(Runnable then) {
        if (!hasUnsavedChanges()) { dropUnsavedPhoto(); then.run(); return; }
        boolean edit = editId != 0;
        Runnable discard = () -> { dropUnsavedPhoto(); then.run(); };
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(edit ? R.string.publish_leave_edit_title : draftId == 0 ? R.string.publish_leave_title : R.string.publish_leave_draft_title)
                .setMessage(edit ? R.string.publish_leave_edit_message : R.string.publish_leave_message)
                .setNeutralButton(R.string.publish_leave_stay, null)
                .setNegativeButton(edit ? R.string.publish_leave_abandon : R.string.publish_leave_discard, (d, w) -> discard.run());
        if (!edit) {
            dialog.setPositiveButton(R.string.publish_save_draft, (d, w) -> { if (saveDraft()) { then.run(); } });
        }
        dialog.show();
    }
    /** 新表单存为一份新草稿；从草稿箱打开或已存过的，只更新这一份。 */
    private boolean saveDraft() {
        if (draftId == 0 && isBlank()) {
            Toast.makeText(this, R.string.publish_draft_blank, Toast.LENGTH_SHORT).show();
            return false;
        }
        DraftStore.Draft draft = new DraftStore.Draft();
        draft.id = draftId;
        draft.title = binding.titleInput.getText().toString();
        draft.description = binding.descInput.getText().toString();
        draft.category = category.name();
        draft.pickupLabel = pickupLabel; draft.pickupLat = pickupLat; draft.pickupLng = pickupLng;
        draft.imageId = imageId; draft.photoFile = photoFile;
        draftId = drafts.save(Session.userId(this), draft);
        savedPhoto = photoFile; baseline = snapshot();
        renderDraftBar(getString(R.string.publish_draft_saved, new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date())));
        renderDraftBox();
        return true;
    }
    private void renderDraftBar(String status) {
        binding.draftStatus.setText(status);
        binding.draftStatus.setVisibility(status == null ? View.GONE : View.VISIBLE);
        binding.draftDot.setVisibility(status == null ? View.GONE : View.VISIBLE);
    }
    private void renderDraftBox() {
        int count = editId != 0 || !Session.isLoggedIn(this) ? 0 : drafts.list(Session.userId(this)).size();
        binding.draftBox.setText(getString(R.string.publish_draft_box, count));
        binding.draftBox.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
    }
    @Override protected void onDestroy() {
        if (activeCall != null) { activeCall.cancel(); }
        if (loading != null) { loading.dismiss(); }
        worker.shutdownNow(); super.onDestroy();
    }
    @Override public void finish() { super.finish(); overridePendingTransition(R.anim.scale_forward, R.anim.sheet_down); }
}
