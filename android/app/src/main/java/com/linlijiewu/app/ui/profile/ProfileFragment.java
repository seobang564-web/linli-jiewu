package com.linlijiewu.app.ui.profile;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import com.linlijiewu.app.R;
import com.linlijiewu.app.databinding.FragmentProfileBinding;
import com.linlijiewu.app.databinding.ItemCategoryBinding;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.bootstrap.MainActivity;
import com.linlijiewu.app.ui.common.Avatars;
import com.linlijiewu.app.ui.common.Motion;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.main.HomeActivity;
import com.linlijiewu.app.ui.item.MyItemsActivity;
import com.linlijiewu.app.data.model.BorrowStatus;
import com.linlijiewu.app.data.remote.*;
import java.util.Arrays;
import java.util.stream.Collectors;
import retrofit2.Call;

/** 个人中心（GET /users/me、GET /users/me/items）：三项数字概览、功能宫格、两张线稿卡片。 */
public class ProfileFragment extends Fragment {
    private FragmentProfileBinding binding;
    private Call<?> activeCall;
    private Call<?> borrowedCountCall, lentCountCall, profileCall;
    /** “借入中 / 借出中”只数进行中的订单，已完成和已取消的不算。 */
    private static final String ACTIVE_STATES = Arrays.stream(BorrowStatus.values()).filter(BorrowStatus::isActive)
            .map(Enum::name).collect(Collectors.joining(","));

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        binding = FragmentProfileBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        Ui.padTop(binding.bannerText);
        boolean loggedIn = Session.isLoggedIn(requireContext());
        String nick = loggedIn ? Session.nickname(requireContext()) : getString(R.string.profile_guest);
        binding.avatar.setOnClickListener(v -> ProfileEditActivity.open(requireContext()));
        binding.securityTip.setOnClickListener(v -> ProfilePages.open(requireContext(), SecurityActivity.class, true));
        binding.nickname.setText(nick);
        binding.meta.setText(loggedIn ? "@" + Session.username(requireContext()) : getString(R.string.profile_guest_meta));
        binding.weekCount.setText(R.string.profile_real_session);
        binding.findItem.setOnClickListener(v -> MyItemsActivity.openId(requireContext()));
        binding.edit.setOnClickListener(v -> ProfileEditActivity.open(requireContext()));
        // 点名片看“别人看到的样子”；头像和右侧按钮仍是编辑
        binding.userCard.setOnClickListener(v -> {
            if (Session.isLoggedIn(requireContext())) {
                UserProfileActivity.open(requireContext(), Session.userId(requireContext()),
                        Session.nickname(requireContext()), Session.avatarUrl(requireContext()));
            } else {
                ProfileEditActivity.open(requireContext());
            }
        });
        binding.statIn.setOnClickListener(v -> openOrders(false));
        binding.statOut.setOnClickListener(v -> openOrders(true));
        binding.statItems.setOnClickListener(v -> openMine());
        binding.guide.setOnClickListener(v -> ArticleActivity.openGuide(requireContext()));
        binding.pact.setOnClickListener(v -> ArticleActivity.openPact(requireContext()));
        binding.logout.setOnClickListener(v -> {
            Session.logout(requireContext());
            startActivity(new Intent(requireContext(), AuthActivity.class).putExtra("relogin", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        });
        renderFeatures();
        animateIn();
    }

    private void renderFeatures() {
        int[][] features = {
                {R.drawable.ic_other, R.string.profile_f_items}, {R.drawable.ic_draft, R.string.profile_f_draft},
                {R.drawable.ic_star, R.string.profile_f_favorite}, {R.drawable.ic_history, R.string.profile_f_history},
                {R.drawable.ic_in, R.string.profile_f_in}, {R.drawable.ic_out, R.string.profile_f_out},
                {R.drawable.ic_card, R.string.profile_f_contact}, {R.drawable.ic_lock, R.string.profile_f_security},
                {R.drawable.ic_gps, R.string.profile_f_location}, {R.drawable.ic_shield, R.string.profile_f_server},
                {R.drawable.ic_book, R.string.terms_title}, {R.drawable.ic_file, R.string.privacy_policy_title}};
        LayoutInflater inflater = getLayoutInflater();
        for (int[] f : features) {
            ItemCategoryBinding cell = ItemCategoryBinding.inflate(inflater, binding.features, false);
            cell.icon.setImageResource(f[0]);
            cell.label.setText(f[1]);
            cell.label.setTextSize(13);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            lp.width = 0;
            lp.bottomMargin = Ui.dp(requireContext(), 14);
            cell.getRoot().setLayoutParams(lp);
            final int label = f[1];
            cell.getRoot().setOnClickListener(v -> {
                if (label == R.string.profile_f_in || label == R.string.profile_f_out) {
                    openOrders(label == R.string.profile_f_out);
                } else if (label == R.string.profile_f_server) {
                    startActivity(new Intent(requireContext(), MainActivity.class));
                } else if (label == R.string.profile_f_items) {
                    openMine();
                } else if (label == R.string.profile_f_draft) {
                    ProfilePages.open(requireContext(), DraftsActivity.class, true);
                } else if (label == R.string.profile_f_contact) {
                    ProfilePages.open(requireContext(), ContactActivity.class, true);
                } else if (label == R.string.profile_f_security) {
                    ProfilePages.open(requireContext(), SecurityActivity.class, true);
                } else if (label == R.string.profile_f_favorite) {
                    ProfilePages.open(requireContext(), FavoritesActivity.class, true);
                } else if (label == R.string.terms_title) {
                    ArticleActivity.openTerms(requireContext());
                } else if (label == R.string.privacy_policy_title) {
                    ArticleActivity.openPrivacy(requireContext());
                } else if (label == R.string.profile_f_history) {
                    ProfilePages.open(requireContext(), SearchHistoryActivity.class, true);
                } else if (label == R.string.profile_f_location) {
                    ProfilePages.open(requireContext(), LocationStatusActivity.class, false);
                }
            });
            binding.features.addView(cell.getRoot());
        }
    }

    private void openOrders(boolean owner) {
        startActivity(HomeActivity.intent(requireContext(), HomeActivity.TAB_ORDERS).putExtra("orders_owner", owner));
    }

    private void openMine() {
        startActivity(Session.isLoggedIn(requireContext()) ? new Intent(requireContext(), MyItemsActivity.class)
                : new Intent(requireContext(), AuthActivity.class).putExtra("relogin", true));
    }

    @Override public void onResume() { super.onResume(); refreshAccount(); }

    private void refreshAccount() {
        if (binding == null) { return; }
        boolean loggedIn = Session.isLoggedIn(requireContext());
        String nick = loggedIn ? Session.nickname(requireContext()) : getString(R.string.profile_guest);
        binding.nickname.setText(nick);
        Avatars.bind(binding.avatar, nick, loggedIn ? Session.avatarUrl(requireContext()) : null);
        binding.meta.setText(loggedIn ? "@" + Session.username(requireContext()) : getString(R.string.profile_guest_meta));
        binding.statItemsValue.setText("0");
        binding.statInValue.setText(R.string.stats_pending); binding.statOutValue.setText(R.string.stats_pending);
        if (activeCall != null) { activeCall.cancel(); }
        if (borrowedCountCall != null) { borrowedCountCall.cancel(); }
        if (lentCountCall != null) { lentCountCall.cancel(); }
        if (profileCall != null) { profileCall.cancel(); }
        if (!loggedIn) { binding.bio.setVisibility(View.GONE); binding.securityTip.setVisibility(View.GONE); }
        if (loggedIn) {
            // 以服务端最新资料为准：其他设备改了昵称、头像后，回到本页自动同步
            var me = ApiClient.authenticated(requireContext()).me(); profileCall = me;
            me.enqueue(new ApiCallback<>(requireActivity(), this::renderMe, message -> {
                if (binding != null && !Session.isLoggedIn(requireContext())) { renderGuest(); }
            }, () -> { }));
            var borrowed = ApiClient.authenticated(requireContext()).borrows("borrower", ACTIVE_STATES, 1, 1); borrowedCountCall = borrowed;
            borrowed.enqueue(new ApiCallback<>(requireActivity(), data -> { if (binding != null) { binding.statInValue.setText(Long.toString(data.total)); } }, m -> { }, () -> { }));
            var lent = ApiClient.authenticated(requireContext()).borrows("owner", ACTIVE_STATES, 1, 1); lentCountCall = lent;
            lent.enqueue(new ApiCallback<>(requireActivity(), data -> { if (binding != null) { binding.statOutValue.setText(Long.toString(data.total)); } }, m -> { }, () -> { }));
            var call = ApiClient.authenticated(requireContext()).mine(1, 1); activeCall = call;
            call.enqueue(new ApiCallback<>(requireActivity(), data -> {
                if (binding != null) { binding.statItemsValue.setText(Long.toString(data.total)); }
            }, message -> {
                if (binding != null) {
                    binding.statItemsValue.setText(R.string.stats_pending);
                    if (!Session.isLoggedIn(requireContext())) { renderGuest(); }
                }
            }, () -> { }));
        }
    }

    /** 登录失效后恢复成游客显示。 */
    private void renderGuest() {
        binding.nickname.setText(R.string.profile_guest);
        Avatars.bind(binding.avatar, "邻", null);
        binding.meta.setText(R.string.profile_guest_meta);
        binding.bio.setVisibility(View.GONE); binding.securityTip.setVisibility(View.GONE);
    }

    private void renderMe(AuthData.User user) {
        if (binding == null || user == null) { return; }
        Session.updateProfile(requireContext(), user);
        boolean named = user.nickname != null && !user.nickname.trim().isEmpty();
        String nickname = named ? user.nickname.trim() : getString(R.string.profile_guest);
        binding.nickname.setText(nickname);
        Avatars.bind(binding.avatar, nickname, user.avatarUrl);
        if (user.username != null && !user.username.isEmpty()) { binding.meta.setText("@" + user.username); }
        boolean hasBio = user.bio != null && !user.bio.isEmpty();
        binding.bio.setText(user.bio); binding.bio.setVisibility(hasBio ? View.VISIBLE : View.GONE);
        // bio 为 null 是还不支持密保的旧服务端，不提示
        binding.securityTip.setVisibility(user.bio != null && user.securityQuestion == null ? View.VISIBLE : View.GONE);
    }

    private void animateIn() {
        Motion.stagger(binding.content, 60);
        if (Motion.enabled(requireContext())) {
            binding.bannerArt.setTranslationY(Ui.dp(requireContext(), 24));
            binding.bannerArt.setAlpha(0f);
            binding.bannerArt.animate().translationY(0).alpha(1f).setStartDelay(150).setDuration(800)
                    .setInterpolator(Motion.easeOut(requireContext())).start();
        }
        // 下拉时头图轻微放大，上滑时视差
        binding.scroll.setOnScrollChangeListener((androidx.core.widget.NestedScrollView.OnScrollChangeListener)
                (v, x, y, ox, oy) -> binding.bannerArt.setTranslationY(y * 0.3f));
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden && binding != null) {
            refreshAccount();
        }
    }

    @Override
    public void onDestroyView() {
        if (activeCall != null) { activeCall.cancel(); }
        if (borrowedCountCall != null) { borrowedCountCall.cancel(); }
        if (lentCountCall != null) { lentCountCall.cancel(); }
        if (profileCall != null) { profileCall.cancel(); }
        binding = null;
        super.onDestroyView();
    }
}
