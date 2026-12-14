package com.linlijiewu.app.ui.discover;

import android.Manifest;
import android.app.Activity;
import android.graphics.Point;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.location.LocationManagerCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import com.amap.api.maps.AMap;
import com.amap.api.maps.CameraUpdateFactory;
import com.amap.api.maps.MapView;
import com.amap.api.maps.model.BitmapDescriptorFactory;
import com.amap.api.maps.model.Circle;
import com.amap.api.maps.model.CircleOptions;
import com.amap.api.maps.model.LatLng;
import com.amap.api.maps.model.Marker;
import com.amap.api.maps.model.MarkerOptions;
import com.amap.api.maps.model.MyLocationStyle;
import com.amap.api.maps.model.animation.ScaleAnimation;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.model.Category;
import com.linlijiewu.app.data.model.ItemStatus;
import com.linlijiewu.app.data.remote.*;
import com.linlijiewu.app.ui.common.SearchLocation;
import retrofit2.Call;
import com.linlijiewu.app.databinding.FragmentDiscoverBinding;
import com.linlijiewu.app.databinding.ItemCategoryBinding;
import com.linlijiewu.app.databinding.ItemNearbyBinding;
import com.linlijiewu.app.databinding.ViewMapPinBinding;
import com.linlijiewu.app.ui.browse.BrowseActivity;
import com.linlijiewu.app.ui.common.LoadingDialog;
import com.linlijiewu.app.ui.common.Motion;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.item.ItemDetailActivity;
import com.linlijiewu.app.ui.publish.PickupActivity;
import com.linlijiewu.app.ui.publish.PublishActivity;
import com.linlijiewu.app.util.AmapPrivacy;
import com.linlijiewu.app.util.LocationErrors;
import com.linlijiewu.app.util.PlaceSearch;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 发现页：高德地图 + 当前位置 + 附近物品。
 * 地图流程不变：隐私合规弹窗 → 创建 MapView → 申请定位权限 → 持续定位，首次成功时把视角移到当前位置。
 * 物品来自真实附近检索接口，标记使用物品交接点坐标。
 * 地图与列表联动：点标记或列表行先选中（标记显示名称、地图移到可见区域、列表行高亮），再点一次进入详情。
 * “切换”可改为在地图任意位置附近检索，定位按钮回到当前位置。
 */
public class DiscoverFragment extends Fragment {
    private static final String KEY_MAP_STATE = "map_state";
    private static final float DEFAULT_ZOOM = 15.5f;
    private static final long LOCATION_INTERVAL_MS = 5000;
    private static final String[] LOCATION_PERMISSIONS = {
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
    };
    private static final int[] RADII = {500, 1000, 3000, 5000};

    private enum State { PRIVACY_REQUIRED, PERMISSION_DENIED, SERVICE_OFF, LOCATING, LOCATED, FAILED }

    private FragmentDiscoverBinding binding;
    private MapView mapView;
    private AMap map;
    private State state;
    private boolean permissionPermanentlyDenied;
    private boolean hasCentered;
    private LatLng center;
    private int radius = 1000;
    private Circle radiusCircle;
    private final List<Marker> markers = new ArrayList<>();
    private boolean entered;
    private final List<ItemData> items = new ArrayList<>();
    private long total;
    private int querySequence;
    private Call<?> searchCall;
    /** 最近一次真实定位（或调试固定坐标），用于从自选位置回到当前位置。 */
    @Nullable private LatLng gpsCenter;
    /** 非空表示正在自选位置附近检索。 */
    @Nullable private String customLabel;
    private long selectedId = -1;
    private final Map<Long, Marker> markerById = new HashMap<>();
    private PlaceSearch placeSearch;

    private final ActivityResultLauncher<Intent> placeLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (binding == null || result.getResultCode() != Activity.RESULT_OK || data == null
                        || !data.hasExtra(PickupActivity.EXTRA_LAT)) {
                    return;
                }
                LatLng chosen = new LatLng(data.getDoubleExtra(PickupActivity.EXTRA_LAT, 0),
                        data.getDoubleExtra(PickupActivity.EXTRA_LNG, 0));
                String label = data.getStringExtra(PickupActivity.EXTRA_LABEL);
                useCustomCenter(chosen, label == null ? getString(R.string.pickup_center_default) : label);
            });

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (binding == null) {
                    return;
                }
                if (hasLocationPermission()) {
                    startLocating();
                } else {
                    permissionPermanentlyDenied =
                            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION);
                    showState(State.PERMISSION_DENIED, null);
                }
            });

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentDiscoverBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        Ui.padTop(binding.topOverlay);
        ViewCompat.setOnApplyWindowInsetsListener(binding.sheet, (sheet, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            sheet.setPadding(0, 0, 0, Ui.dp(requireContext(), 110) + bars.bottom);
            return insets;
        });
        setupSheet();
        setupRadius();
        renderCategories();
        renderList();

        binding.statusAction.setOnClickListener(v -> onStatusAction());
        binding.locateButton.setOnClickListener(v -> recenter());
        binding.searchBar.setOnClickListener(v -> startActivity(new Intent(requireContext(), BrowseActivity.class)));
        binding.goBorrow.setOnClickListener(v -> startActivity(new Intent(requireContext(), BrowseActivity.class)));
        binding.goLend.setOnClickListener(v -> PublishActivity.open(requireActivity()));
        binding.switchPlace.setOnClickListener(v -> switchPlace());
        placeSearch = new PlaceSearch(requireContext());

        if (AmapPrivacy.isAgreed(requireContext())) {
            initMap(savedInstanceState == null ? null : savedInstanceState.getBundle(KEY_MAP_STATE));
        } else {
            showState(State.PRIVACY_REQUIRED, null);
            showPrivacyDialog();
        }
    }

    private void setupSheet() {
        BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(binding.sheet);
        binding.getRoot().post(() -> {
            if (binding != null) {
                behavior.setPeekHeight(Math.round(binding.getRoot().getHeight() * 0.5f));
            }
        });
        if (!entered && Motion.enabled(requireContext())) {
            entered = true;
            binding.sheet.setTranslationY(Ui.dp(requireContext(), 80));
            binding.sheet.setAlpha(0f);
            binding.sheet.animate().translationY(0f).alpha(1f).setStartDelay(120).setDuration(620)
                    .setInterpolator(Motion.easeOut(requireContext())).start();
            Motion.stagger(binding.sheetContent, 220);
        }
    }

    private void setupRadius() {
        TextView[] chips = {binding.radius500, binding.radius1000, binding.radius3000, binding.radius5000};
        for (int i = 0; i < chips.length; i++) {
            final int r = RADII[i];
            chips[i].setSelected(r == radius);
            chips[i].setOnClickListener(v -> {
                if (r == radius) {
                    return;
                }
                for (TextView c : chips) {
                    c.setSelected(c == v);
                }
                Motion.bounce(v);
                applyRadius(r);
            });
        }
    }

    private void applyRadius(int newRadius) {
        if (binding == null) {
            return;
        }
        int old = radius;
        radius = newRadius;
        reloadItems();
        Motion.stagger(binding.nearbyList, 0);
        if (map != null && center != null) {
            if (radiusCircle != null) {
                ValueAnimator a = ValueAnimator.ofFloat(old, newRadius);
                a.setDuration(Motion.enabled(requireContext()) ? 600 : 0);
                a.setInterpolator(Motion.spring(requireContext()));
                a.addUpdateListener(v -> {
                    if (radiusCircle != null) {
                        radiusCircle.setRadius((float) v.getAnimatedValue());
                    }
                });
                a.start();
            }
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(center, zoomFor(newRadius)), 600, null);
            placeMarkers();
        }
    }

    private static float zoomFor(int radius) {
        if (radius <= 500) return 16.4f;
        if (radius <= 1000) return 15.5f;
        if (radius <= 3000) return 14f;
        return 13.2f;
    }

    private void renderCategories() {
        LayoutInflater inflater = getLayoutInflater();
        binding.categoryRow.removeAllViews();
        for (Category c : Category.values()) {
            ItemCategoryBinding row = ItemCategoryBinding.inflate(inflater, binding.categoryRow, false);
            row.icon.setImageResource(c.icon);
            row.label.setText(c.label);
            row.getRoot().setOnClickListener(v -> startActivity(BrowseActivity.intent(requireContext(), c)));
            binding.categoryRow.addView(row.getRoot());
        }
    }

    private void renderList() {
        binding.summary.setText(center == null ? getString(R.string.nearby_locating)
                : getString(R.string.nearby_count, radiusLabel(radius), total));
        binding.nearbyList.removeAllViews();
        if (items.isEmpty()) {
            binding.nearbyList.addView(Ui.message(requireContext(), center == null ? getString(R.string.nearby_locating)
                    : getString(R.string.nearby_empty), this::reloadItems));
        }
        LayoutInflater inflater = getLayoutInflater();
        for (int i = 0; i < items.size(); i++) {
            ItemData item = items.get(i);
            ItemNearbyBinding row = ItemNearbyBinding.inflate(inflater, binding.nearbyList, false);
            boolean on = item.id == selectedId;
            Ui.thumb(row.thumb, item, 18, 0.2f);
            row.title.setText(item.title);
            row.tags.addView(Ui.tag(requireContext(), item.pickupLabel));
            if (!"AVAILABLE".equals(item.status)) {
                TextView pill = new TextView(requireContext(), null, 0, R.style.T_Pill);
                Ui.statusPill(pill, ItemStatus.valueOf(item.status));
                row.tags.addView(pill);
            }
            if (on) {
                row.getRoot().setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.olive_soft));
                row.distance.setText(R.string.nearby_open_detail);
                row.distance.setTextColor(ContextCompat.getColor(requireContext(), R.color.olive_deep));
            } else {
                row.distance.setText(Ui.distance(requireContext(), item.distanceM, 20));
            }
            row.getRoot().setTag(item.id);
            row.getRoot().setOnClickListener(v -> select(item, false));
            binding.nearbyList.addView(row.getRoot());
        }
        if (!items.isEmpty()) {
            binding.nearbyList.addView(Ui.message(requireContext(), getString(R.string.nearby_all),
                    () -> startActivity(new Intent(requireContext(), BrowseActivity.class))));
        }
    }

    private void reloadItems() {
        if (binding == null || center == null) { return; }
        SearchLocation.save(requireContext(), center.latitude, center.longitude, radius);
        int sequence = ++querySequence;
        if (searchCall != null) { searchCall.cancel(); }
        items.clear(); total = 0; selectedId = -1; renderList(); placeMarkers();
        binding.summary.setText(R.string.nearby_loading);
        var call = ApiClient.authenticated(requireContext()).nearby(center.latitude, center.longitude, radius, null, null, 1, 50);
        searchCall = call;
        call.enqueue(new ApiCallback<>(requireActivity(), data -> {
            if (binding == null || sequence != querySequence) { return; }
            items.clear(); if (data.list != null) { items.addAll(data.list); } total = data.total;
            binding.summary.setOnClickListener(null);
            renderList(); placeMarkers();
        }, message -> {
            if (binding == null || sequence != querySequence) { return; }
            binding.summary.setText(getString(R.string.nearby_retry, message));
            binding.summary.setOnClickListener(v -> reloadItems());
            binding.nearbyList.removeAllViews();
            binding.nearbyList.addView(Ui.message(requireContext(), getString(R.string.nearby_retry, message), this::reloadItems));
        }, () -> { }));
    }

    private String radiusLabel(int r) {
        return r < 1000 ? getString(R.string.radius_500) : (r / 1000) + "km";
    }

    private void openItem(ItemData item) {
        startActivity(ItemDetailActivity.intent(requireContext(), item.id));
    }

    // ---------------------------------------------------------------- 地图与定位

    private void showPrivacyDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.privacy_title)
                .setMessage(R.string.privacy_message)
                .setCancelable(false)
                .setPositiveButton(R.string.privacy_agree, (dialog, which) -> {
                    AmapPrivacy.agree(requireContext());
                    initMap(null);
                })
                .setNegativeButton(R.string.privacy_disagree, (dialog, which) ->
                        showState(State.PRIVACY_REQUIRED, null))
                .show();
    }

    /** 只有在用户同意隐私政策后才能调用，否则高德 SDK 不工作。 */
    private void initMap(@Nullable Bundle mapState) {
        if (binding == null || mapView != null) {
            return;
        }
        AmapPrivacy.syncToSdk(requireContext());
        mapView = new MapView(requireContext());
        binding.mapContainer.addView(mapView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mapView.onCreate(mapState);
        if (getViewLifecycleOwner().getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
            mapView.onResume();
        }

        map = mapView.getMap();
        map.getUiSettings().setZoomControlsEnabled(false);
        map.getUiSettings().setMyLocationButtonEnabled(false);
        map.getUiSettings().setLogoBottomMargin(Ui.dp(requireContext(), 300));
        map.moveCamera(CameraUpdateFactory.zoomTo(DEFAULT_ZOOM));
        map.setOnMyLocationChangeListener(this::onMyLocationChanged);
        map.setOnMarkerClickListener(marker -> {
            Object tag = marker.getObject();
            if (tag instanceof ItemData) {
                select((ItemData) tag, true);
                return true;
            }
            return false;
        });
        map.setOnMapClickListener(latLng -> clearSelection());
        showState(State.LOCATING, null);
        requestLocation();
    }

    private void requestLocation() {
        if (hasLocationPermission()) {
            startLocating();
        } else {
            permissionLauncher.launch(LOCATION_PERMISSIONS);
        }
    }

    private void startLocating() {
        if (map == null) {
            return;
        }
        LatLng mock = mockLocation();
        if (mock != null) {
            useMockLocation(mock);
            return;
        }
        // 先核对应用权限，再核对系统定位开关；任一不满足都不启动高德定位
        if (showBlockedState(LocationErrors.preflight(hasLocationPermission(), locationServiceEnabled()))) {
            return;
        }
        showState(State.LOCATING, null);
        hasCentered = false;
        MyLocationStyle style = new MyLocationStyle()
                // 持续定位但不自动拉回视角：网络定位失败时，GPS 结果到达后仍能恢复；
                // 首次成功时由 onMyLocationChanged 把视角移到当前位置
                .myLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE_NO_CENTER)
                .interval(LOCATION_INTERVAL_MS)
                .strokeColor(0x403E8EF7)
                .radiusFillColor(0x183E8EF7)
                .showMyLocation(true);
        map.setMyLocationStyle(style);
        map.setMyLocationEnabled(false);
        map.setMyLocationEnabled(true);
    }

    /** 本机 local.properties 配置的调试坐标；未配置或非 debug 包时返回 null。 */
    @Nullable
    private static LatLng mockLocation() {
        if (!BuildConfig.DEBUG || BuildConfig.MOCK_LOCATION.isEmpty()) {
            return null;
        }
        String[] parts = BuildConfig.MOCK_LOCATION.split(",");
        return new LatLng(Double.parseDouble(parts[0]), Double.parseDouble(parts[1]));
    }

    /** 不调用高德定位，直接把固定坐标当作当前位置（海外无法使用高德网络定位时调试用）。 */
    private void useMockLocation(LatLng mock) {
        map.setMyLocationEnabled(false);
        map.addMarker(new MarkerOptions().position(mock).title(getString(R.string.location_mock_marker))
                .icon(BitmapDescriptorFactory.fromView(myLocationDot())).anchor(0.5f, 0.5f));
        gpsCenter = mock;
        hasCentered = true;
        if (customLabel == null) {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(mock, zoomFor(radius)));
            onCenterKnown(mock);
        }
        showState(State.LOCATED, null);
    }

    /** 调试坐标用的“我的位置”蓝点。 */
    private View myLocationDot() {
        View dot = new View(requireContext());
        int size = Ui.dp(requireContext(), 20);
        dot.setLayoutParams(new ViewGroup.LayoutParams(size, size));
        dot.setBackgroundResource(R.drawable.bg_my_location);
        return dot;
    }

    private void onMyLocationChanged(Location location) {
        if (binding == null || location == null) {
            return;
        }
        Bundle extras = location.getExtras();
        int errorCode = extras == null ? -1 : extras.getInt("errorCode", -1);
        if (errorCode == 0 && (location.getLatitude() != 0 || location.getLongitude() != 0)) {
            // 高德返回 GCJ-02 坐标，与接口约定一致，可直接作为检索中心
            LatLng here = new LatLng(location.getLatitude(), location.getLongitude());
            gpsCenter = here;
            if (!hasCentered) {
                hasCentered = true;
                if (customLabel == null) {
                    map.animateCamera(CameraUpdateFactory.newLatLngZoom(here, zoomFor(radius)));
                    onCenterKnown(here);
                }
            }
            if (state != State.LOCATED) {
                showState(State.LOCATED, null);
            }
        } else {
            // 错误码 12 在高德表中是“缺少定位权限”，不能直接当作系统开关关闭：先实际核对权限与开关
            LocationErrors.Kind kind = LocationErrors.classify(errorCode, hasLocationPermission(), locationServiceEnabled());
            // 已经定位成功过的话，偶发失败不打扰用户、保留上次位置；但中途关闭系统定位或收回权限必须提示
            if (!LocationErrors.shouldReport(kind, hasCentered)) {
                return;
            }
            if (!showBlockedState(kind)) {
                showState(State.FAILED, getString(R.string.location_failed_detail,
                        getString(LocationErrors.message(kind)), errorCode));
            }
        }
    }

    private void onCenterKnown(LatLng here) {
        center = here;
        if (radiusCircle != null) {
            radiusCircle.remove();
        }
        radiusCircle = map.addCircle(new CircleOptions().center(here).radius(radius)
                .fillColor(0x126A8A14).strokeColor(0xB06A8A14).strokeWidth(Ui.dp(requireContext(), 1.5f)));
        reloadItems();
        updatePlaceTitle();
    }

    // ---------------------------------------------------------------- 检索中心

    private void switchPlace() {
        if (map == null) {
            showPrivacyDialog();
            return;
        }
        placeLauncher.launch(PickupActivity.searchCenter(requireContext(), center));
    }

    /** 在自选位置附近检索：不再跟随定位，直到点定位按钮。 */
    private void useCustomCenter(LatLng chosen, String label) {
        customLabel = label;
        if (map == null) {
            return;
        }
        hasCentered = true;
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(chosen, zoomFor(radius)), 500, null);
        onCenterKnown(chosen);
    }

    private void updatePlaceTitle() {
        if (binding == null || center == null) {
            return;
        }
        if (customLabel != null) {
            binding.placeTitle.setText(getString(R.string.place_custom, customLabel));
            return;
        }
        binding.placeTitle.setText(R.string.place_current);
        LatLng at = center;
        placeSearch.reverse(at, 200, (result, code) -> {
            if (binding == null || customLabel != null || at != center || result == null
                    || result.shortName == null || result.shortName.isEmpty()) {
                return;
            }
            binding.placeTitle.setText(getString(R.string.place_near, result.shortName));
        });
    }

    // ---------------------------------------------------------------- 地图与列表联动

    /** 第一次点选中并在地图上定位；再点同一件进入详情。 */
    private void select(ItemData item, boolean fromMap) {
        if (item.id == selectedId) {
            openItem(item);
            return;
        }
        long previous = selectedId;
        selectedId = item.id;
        refreshPin(previous);
        if (previous < 0 && !items.isEmpty()) {
            refreshPin(items.get(0).id); // 收起最近一件的默认名称
        }
        refreshPin(item.id);
        renderList();
        BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(binding.sheet);
        if (behavior.getState() != BottomSheetBehavior.STATE_COLLAPSED) {
            behavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
        focus(new LatLng(item.pickupLat, item.pickupLng));
        Marker marker = markerById.get(item.id);
        if (marker != null && Motion.enabled(requireContext())) {
            ScaleAnimation pop = new ScaleAnimation(0.7f, 1f, 0.7f, 1f);
            pop.setDuration(360);
            pop.setInterpolator(Motion.spring(requireContext()));
            marker.setAnimation(pop);
            marker.startAnimation();
        }
        if (fromMap) {
            scrollToRow(item.id);
        }
    }

    private void clearSelection() {
        if (selectedId < 0) {
            return;
        }
        long previous = selectedId;
        selectedId = -1;
        refreshPin(previous);
        if (!items.isEmpty()) {
            refreshPin(items.get(0).id);
        }
        renderList();
    }

    /** 把点移到顶部搜索栏与底部面板之间可见区域的中间，而不是被面板挡住的屏幕正中。 */
    private void focus(LatLng pos) {
        if (map == null || mapView == null) {
            return;
        }
        int w = mapView.getWidth();
        int h = mapView.getHeight();
        if (w == 0 || h == 0) {
            map.animateCamera(CameraUpdateFactory.newLatLng(pos), 400, null);
            return;
        }
        int top = binding.topOverlay.getBottom();
        int bottom = h - BottomSheetBehavior.from(binding.sheet).getPeekHeight();
        int targetY = bottom - top > h / 5 ? (top + bottom) / 2 : h / 3;
        Point p = map.getProjection().toScreenLocation(pos);
        Point camera = new Point(p.x, h / 2 + (p.y - targetY));
        map.animateCamera(CameraUpdateFactory.newLatLng(map.getProjection().fromScreenLocation(camera)), 400, null);
    }

    private void scrollToRow(long id) {
        binding.nearbyList.post(() -> {
            if (binding == null) {
                return;
            }
            for (int i = 0; i < binding.nearbyList.getChildCount(); i++) {
                View row = binding.nearbyList.getChildAt(i);
                if (Long.valueOf(id).equals(row.getTag())) {
                    int y = binding.sheetContent.getTop() + binding.nearbyList.getTop() + row.getTop()
                            - Ui.dp(requireContext(), 96);
                    binding.sheet.smoothScrollTo(0, Math.max(0, y));
                    return;
                }
            }
        });
    }

    /** 在当前位置周围摆放半径内的物品标记，依次弹出。 */
    private void placeMarkers() {
        if (map == null || binding == null || center == null) { return; }
        for (Marker m : markers) {
            m.remove();
        }
        markers.clear();
        markerById.clear();
        for (int i = 0; i < items.size(); i++) {
            ItemData item = items.get(i);
            LatLng pos = new LatLng(item.pickupLat, item.pickupLng);
            Marker marker = map.addMarker(new MarkerOptions().position(pos).anchor(0.5f, 1f)
                    .icon(BitmapDescriptorFactory.fromView(pinView(item, i == 0))));
            marker.setObject(item);
            markerById.put(item.id, marker);
            if (Motion.enabled(requireContext())) {
                ScaleAnimation drop = new ScaleAnimation(0f, 1f, 0f, 1f);
                drop.setDuration(520 + i * 70L);
                drop.setInterpolator(Motion.spring(requireContext()));
                marker.setAnimation(drop);
                marker.startAnimation();
            }
            markers.add(marker);
        }
    }

    /** 选中的标记显示名称并置顶；没有选中时最近的一件显示名称。 */
    private View pinView(ItemData item, boolean nearest) {
        ViewMapPinBinding pin = ViewMapPinBinding.inflate(getLayoutInflater());
        pin.pinIcon.setImageResource(Ui.category(item.category).pinIcon);
        if (!"AVAILABLE".equals(item.status)) {
            pin.pinBody.setBackgroundResource(R.drawable.bg_pin_gray);
        }
        boolean on = item.id == selectedId;
        if (on || (selectedId < 0 && nearest)) {
            pin.pinLabel.setVisibility(View.VISIBLE);
            String title = on ? item.title : item.title.substring(0, Math.min(4, item.title.length()));
            pin.pinLabel.setText(getString(R.string.pin_label, title, item.distanceM));
        }
        if (on) {
            pin.pinBody.setScaleX(1.15f);
            pin.pinBody.setScaleY(1.15f);
        }
        return pin.getRoot();
    }

    private void refreshPin(long id) {
        Marker marker = markerById.get(id);
        if (marker == null || !(marker.getObject() instanceof ItemData)) {
            return;
        }
        ItemData item = (ItemData) marker.getObject();
        boolean nearest = !items.isEmpty() && items.get(0).id == id;
        marker.setIcon(BitmapDescriptorFactory.fromView(pinView(item, nearest)));
        marker.setZIndex(id == selectedId ? 10f : 0f);
    }

    private void recenter() {
        Motion.bounce(binding.locateButton);
        if (customLabel != null && map != null && gpsCenter != null) {
            // 从自选位置回到当前位置
            customLabel = null;
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(gpsCenter, zoomFor(radius)), 500, null);
            onCenterKnown(gpsCenter);
            return;
        }
        if (map != null && center != null) {
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(center, zoomFor(radius)), 500, null);
        } else if (map != null) {
            requestLocation();
        } else {
            showPrivacyDialog();
        }
    }

    private void onStatusAction() {
        if (state == null) {
            return;
        }
        switch (state) {
            case PRIVACY_REQUIRED:
                showPrivacyDialog();
                break;
            case PERMISSION_DENIED:
                if (permissionPermanentlyDenied) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", requireContext().getPackageName(), null)));
                } else {
                    permissionLauncher.launch(LOCATION_PERMISSIONS);
                }
                break;
            case SERVICE_OFF:
                try {
                    startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                } catch (ActivityNotFoundException exception) {
                    requestLocation();
                }
                break;
            case FAILED:
                requestLocation();
                break;
            default:
                break;
        }
    }

    /**
     * 缺权限 → PERMISSION_DENIED（按钮请求授权）；系统开关关闭 → SERVICE_OFF（按钮去系统定位设置）。
     * 两种都停止高德持续定位，避免后台反复回调。返回是否已处理。
     */
    private boolean showBlockedState(@Nullable LocationErrors.Kind kind) {
        if (kind == LocationErrors.Kind.NO_PERMISSION) {
            if (map != null) {
                map.setMyLocationEnabled(false);
            }
            // 运行中被收回权限时还没被拒绝过，先弹系统授权；授权结果回调里会重新判断是否永久拒绝
            if (state != State.PERMISSION_DENIED) {
                permissionPermanentlyDenied = false;
            }
            showState(State.PERMISSION_DENIED, null);
            return true;
        }
        if (kind == LocationErrors.Kind.SERVICE_OFF) {
            if (map != null) {
                map.setMyLocationEnabled(false);
            }
            showState(State.SERVICE_OFF, null);
            return true;
        }
        return false;
    }

    /** 从系统设置（应用权限页或系统定位开关页）返回后重新核对，两项都满足才自动重新定位。 */
    private void recheckAfterSettings() {
        LocationErrors.Kind blocked = LocationErrors.preflight(hasLocationPermission(), locationServiceEnabled());
        if (blocked == null) {
            startLocating();
        } else if (!(blocked == LocationErrors.Kind.NO_PERMISSION && state == State.PERMISSION_DENIED)) {
            // 状态变了才刷新（如在定位开关页顺手收回了权限）；没变则保持原提示和按钮
            showBlockedState(blocked);
        }
    }

    private boolean locationServiceEnabled() {
        LocationManager manager = (LocationManager) requireContext().getSystemService(Context.LOCATION_SERVICE);
        // 拿不到系统服务时按“已开启”处理，交给高德的错误码兜底
        return manager == null || LocationManagerCompat.isLocationEnabled(manager);
    }

    private void showState(State newState, @Nullable String detail) {
        state = newState;
        if (binding == null) {
            return;
        }
        binding.statusCard.setVisibility(newState == State.LOCATED ? View.GONE : View.VISIBLE);
        binding.statusProgress.setVisibility(newState == State.LOCATING ? View.VISIBLE : View.GONE);
        binding.statusAction.setVisibility(newState == State.LOCATING ? View.GONE : View.VISIBLE);
        switch (newState) {
            case PRIVACY_REQUIRED:
                binding.statusText.setText(R.string.privacy_required);
                binding.statusAction.setText(R.string.privacy_review);
                break;
            case PERMISSION_DENIED:
                binding.statusText.setText(R.string.location_permission_denied);
                binding.statusAction.setText(permissionPermanentlyDenied
                        ? R.string.location_open_settings : R.string.location_grant);
                break;
            case SERVICE_OFF:
                binding.statusText.setText(R.string.location_service_off);
                binding.statusAction.setText(R.string.location_open_service);
                break;
            case LOCATING:
                binding.statusText.setText(R.string.location_loading);
                break;
            case FAILED:
                binding.statusText.setText(detail);
                binding.statusAction.setText(R.string.location_retry);
                break;
            default:
                break;
        }
    }

    private boolean hasLocationPermission() {
        for (String permission : LOCATION_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(requireContext(), permission)
                    == PackageManager.PERMISSION_GRANTED) {
                return true; // 用户只给“大致位置”也可以定位
            }
        }
        return false;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mapView != null) {
            mapView.onResume();
        }
        // 从应用权限页或系统定位开关页返回：分别核对权限与开关，都满足才自动重新定位
        if (state == State.PERMISSION_DENIED || state == State.SERVICE_OFF) {
            recheckAfterSettings();
        } else if (state == State.LOCATED && mockLocation() == null) {
            // 定位成功后切到后台关了系统定位或收回权限：回来立即提示，不必等下一次定位回调
            showBlockedState(LocationErrors.preflight(hasLocationPermission(), locationServiceEnabled()));
        }
        if (center != null && !isHidden()) { reloadItems(); }
    }

    @Override public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden) { reloadItems(); }
    }

    @Override
    public void onPause() {
        if (mapView != null) {
            mapView.onPause();
        }
        super.onPause();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mapView != null) {
            Bundle mapState = new Bundle();
            mapView.onSaveInstanceState(mapState);
            outState.putBundle(KEY_MAP_STATE, mapState);
        }
    }

    @Override
    public void onDestroyView() {
        querySequence++;
        if (searchCall != null) { searchCall.cancel(); }
        if (mapView != null) {
            map.setMyLocationEnabled(false);
            mapView.onDestroy();
            mapView = null;
            map = null;
        }
        markers.clear();
        markerById.clear();
        if (placeSearch != null) { placeSearch.cancel(); }
        radiusCircle = null;
        binding = null;
        center = null;
        super.onDestroyView();
    }
}
