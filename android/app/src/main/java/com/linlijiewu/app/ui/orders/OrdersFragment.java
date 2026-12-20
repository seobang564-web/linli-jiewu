package com.linlijiewu.app.ui.orders;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.model.BorrowStatus;
import com.linlijiewu.app.data.remote.*;
import com.linlijiewu.app.databinding.*;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.chat.ChatActivity;
import com.linlijiewu.app.ui.common.*;
import java.util.ArrayList;
import java.util.List;
import retrofit2.Call;

public class OrdersFragment extends Fragment {
    private FragmentOrdersBinding binding;
    private boolean ownerView;
    private BorrowStatus filter;
    private Call<?> active;
    private Call<?> chatCall;
    private int sequence, page;
    private long total;
    private boolean loading;
    private final List<BorrowData> orders = new ArrayList<>();
    private String keyword = "";
    private Call<?> deleteCall;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 停止输入片刻后再查；内容没变（如恢复输入框）时不重复请求。 */
    private final Runnable search = () -> {
        if (binding == null) { return; }
        String value = binding.search.getText().toString().trim();
        if (!value.equals(keyword)) { keyword = value; load(true); }
    };

    @Override public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        binding = FragmentOrdersBinding.inflate(inflater, container, false); return binding.getRoot();
    }
    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        Ui.padTop(binding.tabBar);
        ownerView = state != null ? state.getBoolean("owner") : getArguments() != null && getArguments().getBoolean("owner");
        if (state != null && state.getString("filter") != null) { filter = BorrowStatus.valueOf(state.getString("filter")); }
        binding.tabBorrower.setOnClickListener(v -> setRole(false));
        binding.tabOwner.setOnClickListener(v -> setRole(true));
        if (state != null) { keyword = state.getString("keyword", ""); }
        binding.searchClear.setVisibility(keyword.isEmpty() ? View.GONE : View.VISIBLE);
        binding.search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                binding.searchClear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                handler.removeCallbacks(search); handler.postDelayed(search, 350);
            }
        });
        binding.search.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) { return false; }
            handler.removeCallbacks(search); search.run(); v.clearFocus();
            ((InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
            return true;
        });
        binding.searchClear.setOnClickListener(v -> { binding.search.setText(""); handler.removeCallbacks(search); search.run(); });
        renderFilters(); binding.tabBar.post(() -> { if (binding != null) { setRole(ownerView); } });
    }
    private void setRole(boolean owner) {
        if (binding == null) { return; } ownerView = owner;
        binding.tabBorrower.setSelected(!owner); binding.tabOwner.setSelected(owner);
        TextView target = owner ? binding.tabOwner : binding.tabBorrower;
        binding.tabIndicator.setX(target.getX() + (target.getWidth() - binding.tabIndicator.getWidth()) / 2f);
        load(true);
    }
    /** 首页收到订单推送时调用：列表可见才刷新。 */
    public void refreshFromPush() { if (binding != null && !isHidden() && isResumed()) { load(true); } }
    public void showRole(boolean owner) { ownerView = owner; if (binding != null) { setRole(owner); } }
    private void renderFilters() {
        binding.filterRow.removeAllViews();
        addFilter(null); for (BorrowStatus state : BorrowStatus.values()) { addFilter(state); }
    }
    private void addFilter(BorrowStatus status) {
        TextView chip = new TextView(requireContext(), null, 0, R.style.Chip);
        chip.setText(status == null ? R.string.orders_filter_all : status.label); chip.setSelected(status == filter);
        chip.setOnClickListener(v -> { filter = status; renderFilters(); load(true); });
        ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(-2, -2); lp.setMarginEnd(Ui.dp(requireContext(), 8));
        binding.filterRow.addView(chip, lp);
    }
    private void load(boolean reset) {
        if (binding == null) { return; }
        if (!reset && loading) { return; }
        if (active != null) { active.cancel(); }
        int query = reset ? ++sequence : sequence;
        if (!Session.isLoggedIn(requireContext())) {
            orders.clear(); total = 0; binding.list.removeAllViews();
            binding.list.addView(Ui.message(requireContext(), getString(R.string.orders_login),
                    () -> startActivity(new Intent(requireContext(), AuthActivity.class).putExtra("relogin", true))));
            return;
        }
        if (reset) { orders.clear(); page = 0; total = 0; }
        loading = true; render();
        var call = ApiClient.authenticated(requireContext()).searchBorrows(ownerView ? "owner" : "borrower",
                filter == null ? null : filter.name(), keyword.isEmpty() ? null : keyword, page + 1, 20); active = call;
        call.enqueue(new ApiCallback<>(requireActivity(), data -> {
            if (binding == null || query != sequence) { return; }
            loading = false; page = data.page; total = data.total;
            if (data.list != null) { orders.addAll(data.list); } render();
        }, message -> {
            if (binding == null || query != sequence) { return; }
            loading = false; render();
            binding.list.addView(Ui.message(requireContext(), getString(R.string.nearby_retry, message), () -> load(reset)));
        }, () -> { }));
    }
    private void render() {
        binding.list.removeAllViews();
        if (loading) { binding.list.addView(Ui.message(requireContext(), getString(R.string.item_load), null)); }
        int shown = 0;
        for (BorrowData order : orders) {
            if (!OrderSearch.matches(order, ownerView, keyword)) { continue; }
            shown++;
            ItemOrderBinding row = ItemOrderBinding.inflate(getLayoutInflater(), binding.list, false);
            BorrowData.Person peer = ownerView ? order.borrower : order.owner;
            row.peer.setText(getString(R.string.order_peer, getString(ownerView ? R.string.orders_peer_borrower : R.string.orders_peer_owner), peer.nickname));
            BorrowStatus status = BorrowStatus.valueOf(order.status); row.status.setText(status.label);
            row.meta.setText(getString(R.string.order_meta_real, order.id, Ui.date(order.dueAt)));
            Ui.thumb(row.thumb, order.item, 14, 0); row.title.setText(order.item.title);
            row.hint.setText(order.overdue ? getString(R.string.order_overdue) : order.item.pickupLabel);
            row.chat.setVisibility(View.GONE);
            row.secondary.setText(R.string.orders_delete_short);
            row.secondary.setVisibility(status.isActive() ? View.GONE : View.VISIBLE);
            row.secondary.setOnClickListener(v -> confirmDelete(order));
            row.chat.setContentDescription(getString(OrderTexts.contact(ownerView)));
            bindChat(row.chat, order, peer);
            row.primary.setText(BorrowActions.forUser(order, Session.userId(requireContext())).isEmpty() ? R.string.order_view : R.string.order_handle);
            View.OnClickListener open = v -> startActivity(OrderDetailActivity.intent(requireContext(), order.id));
            row.body.setOnClickListener(open); row.primary.setOnClickListener(open); binding.list.addView(row.getRoot());
        }
        if (!loading && shown == 0) {
            binding.list.addView(Ui.message(requireContext(), getString(keyword.isEmpty()
                    ? R.string.orders_empty_real : R.string.orders_search_empty), () -> load(true)));
        }
        if (!loading && orders.size() < total) { binding.list.addView(Ui.message(requireContext(), getString(R.string.load_more), () -> load(false))); }
    }
    /** 只有已完成、已取消的订单可以删除，且只从本人的列表移除。 */
    private void confirmDelete(BorrowData order) {
        new MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.order_delete).setMessage(R.string.order_delete_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.orders_delete_short, (d, w) -> {
                    if (binding == null) { return; }
                    var call = ApiClient.authenticated(requireContext()).deleteBorrow(order.id); deleteCall = call;
                    call.enqueue(new ApiCallback<>(requireActivity(), value -> {
                        if (binding == null) { return; }
                        Toast.makeText(requireContext(), R.string.order_deleted, Toast.LENGTH_SHORT).show(); load(true);
                    }, message -> { if (binding != null) { Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show(); } }, () -> { }));
                }).show();
    }
    /**
     * 订单行上的聊天入口：已有会话直接进入；借用者还没有会话时用 POST /conversations 创建。
     * 物主不能对自己的物品创建会话，未建立时隐藏按钮。
     */
    private void bindChat(View button, BorrowData order, BorrowData.Person peer) {
        String peerName = peer == null ? null : peer.nickname;
        long itemId = order.item == null ? 0 : order.item.id;
        String itemTitle = order.item == null ? null : order.item.title;
        String cover = order.item == null ? null : order.item.coverUrl;
        if (order.conversationId != null) {
            button.setVisibility(View.VISIBLE);
            button.setOnClickListener(v -> startActivity(ChatActivity.intent(requireContext(),
                    order.conversationId, peerName, itemId, itemTitle, cover, order.id)
                    .putExtra(ChatActivity.EXTRA_PEER_AVATAR, peer == null ? null : peer.avatarUrl)
                        .putExtra(ChatActivity.EXTRA_PEER_ID, peer == null ? 0L : peer.id)));
            return;
        }
        if (ownerView || itemId <= 0) {
            button.setVisibility(View.GONE);
            return;
        }
        button.setVisibility(View.VISIBLE);
        button.setOnClickListener(v -> {
            button.setEnabled(false);
            var call = ApiClient.authenticated(requireContext()).openConversation(new ChatData.Open(itemId));
            chatCall = call;
            call.enqueue(new ApiCallback<>(requireActivity(), value -> {
                button.setEnabled(true);
                if (binding == null) { return; }
                startActivity(ChatActivity.intent(requireContext(), value.id,
                        value.peer == null ? peerName : value.peer.nickname,
                        itemId, itemTitle, cover, order.id)
                        .putExtra(ChatActivity.EXTRA_PEER_AVATAR, peer == null ? null : peer.avatarUrl)
                        .putExtra(ChatActivity.EXTRA_PEER_ID, peer == null ? 0L : peer.id));
            }, message -> {
                button.setEnabled(true);
                if (binding != null) { Toast.makeText(requireContext(), getString(R.string.chat_open_failed, message), Toast.LENGTH_LONG).show(); }
            }, () -> { }));
        });
    }
    @Override public void onResume() { super.onResume(); if (binding != null && !isHidden()) { load(true); } }
    @Override public void onHiddenChanged(boolean hidden) { super.onHiddenChanged(hidden); if (!hidden) { load(true); } }
    @Override public void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out); out.putBoolean("owner", ownerView); out.putString("keyword", keyword); if (filter != null) { out.putString("filter", filter.name()); }
    }
    @Override public void onDestroyView() {
        handler.removeCallbacks(search); if (deleteCall != null) { deleteCall.cancel(); }
        sequence++; if (active != null) { active.cancel(); } if (chatCall != null) { chatCall.cancel(); } binding = null; super.onDestroyView();
    }
}
