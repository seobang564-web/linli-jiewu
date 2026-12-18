package com.linlijiewu.app.ui.profile;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.activity.result.contract.ActivityResultContract;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import com.linlijiewu.app.R;
import com.linlijiewu.app.databinding.ActivityAvatarCropBinding;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.util.ImageCompressor;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 选好图片后在这里取景：拖动、缩放，方框内的部分成为头像（别人点开大图看到的就是这一块）。
 * 确认后把裁好的正方形（不超过 512）写到缓存目录并返回文件；取消或失败不留文件。
 */
public class AvatarCropActivity extends AppCompatActivity {
    private static final int AVATAR_SIZE = 512;
    private static final String EXTRA_FILE = "file";
    private static final String STATE_POSITION = "position";

    /** 输入为所选图片的 Uri，输出为裁好的头像文件；取消返回 null。 */
    public static final class Contract extends ActivityResultContract<Uri, File> {
        @NonNull @Override public Intent createIntent(@NonNull Context context, Uri input) {
            return new Intent(context, AvatarCropActivity.class).setData(input)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }

        @Override public File parseResult(int resultCode, @Nullable Intent intent) {
            String path = resultCode == RESULT_OK && intent != null ? intent.getStringExtra(EXTRA_FILE) : null;
            File file = path == null ? null : new File(path);
            return file != null && file.isFile() ? file : null;
        }
    }

    private ActivityAvatarCropBinding binding;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Bitmap source;
    private boolean saving;
    /**
     * 重建前的取景位置。图片要重新解码，取景控件就绪前它是唯一的一份：
     * 这期间再旋转一次，要把它原样写回去，否则会回到默认居中。
     */
    @Nullable private float[] restoring;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this, SystemBarStyle.dark(0), SystemBarStyle.dark(0));
        binding = ActivityAvatarCropBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.topBar);
        Ui.padBottom(binding.bottomBar);
        Ui.back(this, binding.close);
        binding.done.setOnClickListener(v -> save());
        Uri uri = getIntent().getData();
        if (uri == null) {
            finish();
            return;
        }
        restoring = state == null ? null : state.getFloatArray(STATE_POSITION);
        worker.execute(() -> {
            Bitmap decoded = null;
            try {
                // 压缩器负责按 EXIF 摆正方向并把最长边缩到 1280，足够裁出 512 的头像
                byte[] jpeg = ImageCompressor.compress(getApplicationContext(), uri).jpeg;
                decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            } catch (IOException | RuntimeException | OutOfMemoryError unreadable) {
                // 下面统一按读取失败处理
            }
            Bitmap bitmap = decoded;
            runOnUiThread(() -> loaded(bitmap));
        });
    }

    private void loaded(@Nullable Bitmap bitmap) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.progress.setVisibility(View.GONE);
        if (bitmap == null) {
            Toast.makeText(this, R.string.profile_edit_avatar_failed, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        source = bitmap;
        binding.crop.setBitmap(bitmap);
        binding.crop.restore(restoring);
        binding.done.setEnabled(true);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        float[] position = position(binding.crop.hasBitmap() ? binding.crop.position() : null, restoring);
        if (position != null) {
            out.putFloatArray(STATE_POSITION, position);
        }
    }

    /** 要保存的取景位置：控件就绪后用实时位置，否则沿用还没来得及生效的那一份。 */
    @Nullable static float[] position(@Nullable float[] live, @Nullable float[] restoring) {
        return live != null ? live : restoring;
    }

    private void save() {
        if (saving || source == null || !binding.crop.hasBitmap()) {
            return;
        }
        saving = true;
        binding.done.setEnabled(false);
        binding.done.setText(R.string.avatar_crop_saving);
        int[] area = binding.crop.crop();
        Bitmap bitmap = source;
        File target = new File(getCacheDir(), "avatar-" + System.currentTimeMillis() + ".jpg");
        worker.execute(() -> {
            boolean written = false;
            try {
                write(bitmap, area, target);
                written = true;
            } catch (IOException | RuntimeException | OutOfMemoryError failed) {
                target.delete();
            }
            boolean success = written;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    // 页面已经不在了（比如保存时旋转屏幕），结果交不出去，不留临时文件
                    target.delete();
                    return;
                }
                if (!success) {
                    saving = false;
                    binding.done.setEnabled(true);
                    binding.done.setText(R.string.avatar_crop_done);
                    Toast.makeText(this, R.string.profile_edit_avatar_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                setResult(RESULT_OK, new Intent().putExtra(EXTRA_FILE, target.getPath()));
                finish();
            });
        });
    }

    private static void write(Bitmap source, int[] area, File target) throws IOException {
        Bitmap square = Bitmap.createBitmap(source, area[0], area[1], area[2], area[2]);
        Bitmap scaled = area[2] <= AVATAR_SIZE ? square : Bitmap.createScaledBitmap(square, AVATAR_SIZE, AVATAR_SIZE, true);
        try (FileOutputStream output = new FileOutputStream(target)) {
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, output)) {
                throw new IOException("头像编码失败");
            }
        }
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
