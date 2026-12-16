package com.linlijiewu.app.ui.profile;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.TextView;
import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.location.LocationManagerCompat;
import com.google.android.material.button.MaterialButton;
import com.linlijiewu.app.R;
import com.linlijiewu.app.databinding.ActivityLocationStatusBinding;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.main.HomeActivity;
import com.linlijiewu.app.util.AmapPrivacy;

/**
 * 定位权限：发现页显示附近物品需要的三项条件——高德隐私政策、应用定位权限、系统定位开关，
 * 逐项显示当前状态并给出处理入口；从系统设置返回后自动刷新。
 */
public class LocationStatusActivity extends AppCompatActivity {
    private static final String[] PERMISSIONS = {
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};

    private ActivityLocationStatusBinding binding;
    /** 用户在系统授权框里选过“不允许”且不再询问时，只能去应用设置页开启。 */
    private boolean askedOnce;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                askedOnce = true;
                render();
            });

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        binding = ActivityLocationStatusBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.top.topBarRoot);
        Ui.padBottom(binding.getRoot());
        binding.top.title.setText(R.string.profile_f_location);
        Ui.back(this, binding.top.back);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        boolean privacy = AmapPrivacy.isAgreed(this);
        boolean fine = granted(Manifest.permission.ACCESS_FINE_LOCATION);
        boolean coarse = granted(Manifest.permission.ACCESS_COARSE_LOCATION);
        LocationManager manager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        boolean service = manager == null || LocationManagerCompat.isLocationEnabled(manager);

        status(binding.privacyStatus, privacy, privacy ? R.string.profile_location_privacy_yes : R.string.location_privacy_no_short);
        action(binding.privacyAction, privacy ? 0 : R.string.location_action_privacy, () ->
                startActivity(HomeActivity.intent(this, HomeActivity.TAB_DISCOVER)));

        status(binding.permissionStatus, fine || coarse,
                fine ? R.string.profile_location_fine : coarse ? R.string.profile_location_coarse : R.string.profile_location_denied);
        boolean canAsk = !askedOnce || shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION);
        if (fine) {
            action(binding.permissionAction, R.string.location_action_manage, this::openAppSettings);
        } else if (!coarse && canAsk) {
            action(binding.permissionAction, R.string.location_action_grant, () -> permissionLauncher.launch(PERMISSIONS));
        } else {
            // 仅大致位置，或已被拒绝且不再询问：到应用设置里调整
            action(binding.permissionAction, R.string.location_action_settings, this::openAppSettings);
        }

        status(binding.serviceStatus, service, service ? R.string.profile_location_on : R.string.profile_location_off);
        action(binding.serviceAction, service ? R.string.location_action_manage : R.string.location_action_turn_on, () -> {
            try {
                startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        });

        binding.summary.setText(privacy && (fine || coarse) && service
                ? R.string.location_summary_ready : R.string.location_summary_blocked);
    }

    private void status(TextView view, boolean ok, int text) {
        view.setText(text);
        view.setTextColor(ContextCompat.getColor(this, ok ? R.color.olive : R.color.error));
    }

    /** text 为 0 时隐藏按钮（该项已满足且无需操作）。 */
    private void action(MaterialButton button, int text, Runnable run) {
        button.setVisibility(text == 0 ? android.view.View.GONE : android.view.View.VISIBLE);
        if (text != 0) {
            button.setText(text);
            button.setOnClickListener(v -> run.run());
        }
    }

    private void openAppSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
    }

    private boolean granted(String permission) {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }
}
