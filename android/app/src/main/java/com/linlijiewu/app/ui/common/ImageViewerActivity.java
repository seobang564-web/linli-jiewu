package com.linlijiewu.app.ui.common;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.linlijiewu.app.R;
import com.linlijiewu.app.databinding.ActivityImageViewerBinding;
import com.linlijiewu.app.util.GallerySaver;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 全屏看图：双指或双击缩放，拖动查看，单击关闭，可保存到相册。物品图、订单图、聊天图片共用。 */
public class ImageViewerActivity extends AppCompatActivity {
    private static final int MAX_EDGE = 2560;

    private ActivityImageViewerBinding binding;
    private Uri image;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ActivityResultLauncher<String> permission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    save();
                } else {
                    Toast.makeText(this, R.string.image_viewer_permission, Toast.LENGTH_LONG).show();
                }
            });

    /** model 为图片的网络地址或本机 content:// Uri；为空时不打开。 */
    public static void open(Context context, @Nullable Object model) {
        if (model == null) {
            return;
        }
        Intent intent = new Intent(context, ImageViewerActivity.class).setData(Uri.parse(model.toString()))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this, SystemBarStyle.dark(0), SystemBarStyle.dark(0));
        binding = ActivityImageViewerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.topBar);
        Ui.padBottom(binding.bottomBar);
        image = getIntent().getData();
        if (image == null) {
            finish();
            return;
        }
        Ui.back(this, binding.close);
        binding.image.setOnClickListener(v -> finish());
        binding.failed.setOnClickListener(v -> load());
        binding.save.setOnClickListener(v -> trySave());
        load();
    }

    private void load() {
        binding.progress.setVisibility(View.VISIBLE);
        binding.failed.setVisibility(View.GONE);
        binding.save.setVisibility(View.INVISIBLE);
        Glide.with(this).load(image).downsample(DownsampleStrategy.CENTER_INSIDE).dontTransform().override(MAX_EDGE)
                .listener(new RequestListener<Drawable>() {
                    @Override public boolean onLoadFailed(@Nullable GlideException error, Object model,
                            @NonNull Target<Drawable> target, boolean first) {
                        binding.progress.setVisibility(View.GONE);
                        binding.failed.setVisibility(View.VISIBLE);
                        return false;
                    }

                    @Override public boolean onResourceReady(@NonNull Drawable resource, @NonNull Object model,
                            Target<Drawable> target, @NonNull DataSource source, boolean first) {
                        binding.progress.setVisibility(View.GONE);
                        binding.save.setVisibility(View.VISIBLE);
                        return false;
                    }
                }).into(binding.image);
    }

    private void trySave() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && ContextCompat.checkSelfPermission(this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            return;
        }
        save();
    }

    private void save() {
        binding.save.setEnabled(false);
        binding.save.setText(R.string.image_viewer_saving);
        worker.execute(() -> {
            String error = null;
            try {
                GallerySaver.save(this, image);
            } catch (Exception exception) {
                error = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            }
            String failure = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                // 保存成功后保持禁用，避免连点存出多张相同的图
                binding.save.setEnabled(failure != null);
                binding.save.setText(failure == null ? R.string.image_viewer_saved : R.string.image_viewer_save);
                Toast.makeText(this, failure == null ? getString(R.string.image_viewer_saved)
                        : getString(R.string.image_viewer_save_failed, failure), Toast.LENGTH_LONG).show();
            });
        });
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
