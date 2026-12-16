package com.linlijiewu.app.ui.chat;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import com.bumptech.glide.Glide;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.model.BorrowStatus;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.ChatData;
import com.linlijiewu.app.data.remote.FileUrls;
import com.linlijiewu.app.databinding.FragmentMessagesBinding;
import com.linlijiewu.app.databinding.ItemConversationBinding;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.common.Avatars;
import com.linlijiewu.app.ui.common.Motion;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.main.HomeActivity;
import com.linlijiewu.app.util.TimeText;
import java.util.ArrayList;
import java.util.List;
import retrofit2.Call;

/** 消息列表（GET /conversations）：每个会话以“物品 + 对方”区分，头像右下叠物品缩略图。 */
public class MessagesFragment extends Fragment {
    private static final int PAGE_SIZE = 20;
    private static final int[] AVATAR_COLORS = {R.color.olive, R.color.coral, R.color.amber, R.color.olive_deep};

    private FragmentMessagesBinding binding;
    private final List<ChatData.Conversation> conversations = new ArrayList<>();
    private Call<?> active;
    private int sequence;
    private int page;
    private long total;
    private boolean loading;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle state) {
        binding = FragmentMessagesBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        Ui.padTop(binding.content);
        binding.notice.setOnClickListener(v -> startActivity(HomeActivity.intent(requireContext(), HomeActivity.TAB_ORDERS)));
        load(true);
    }

    private void load(boolean reset) {
        if (binding == null) {
            return;
        }
        if (!reset && loading) {
            return;
        }
        if (!Session.isLoggedIn(requireContext())) {
            conversations.clear();
            binding.list.removeAllViews();
            binding.list.addView(Ui.message(requireContext(), getString(R.string.messages_login),
                    () -> startActivity(new Intent(requireContext(), AuthActivity.class).putExtra("relogin", true))));
            return;
        }
        if (active != null) {
            active.cancel();
        }
        int query = reset ? ++sequence : sequence;
        if (reset) {
            conversations.clear();
            page = 0;
            total = 0;
        }
        loading = true;
        render();
        var call = ApiClient.authenticated(requireContext()).conversations(page + 1, PAGE_SIZE);
        active = call;
        call.enqueue(new ApiCallback<>(requireActivity(), data -> {
            if (binding == null || query != sequence) {
                return;
            }
            loading = false;
            page = data.page;
            total = data.total;
            if (data.list != null) {
                conversations.addAll(data.list);
            }
            render();
        }, message -> {
            if (binding == null || query != sequence) {
                return;
            }
            loading = false;
            render();
            binding.list.addView(Ui.message(requireContext(), getString(R.string.messages_retry, message), () -> load(true)));
        }, () -> { }));
    }

    private void render() {
        binding.list.removeAllViews();
        if (loading) {
            binding.list.addView(Ui.message(requireContext(), getString(R.string.messages_loading), null));
            return;
        }
        if (conversations.isEmpty()) {
            binding.list.addView(Ui.message(requireContext(), getString(R.string.messages_empty_real), () -> load(true)));
            return;
        }
        LayoutInflater inflater = getLayoutInflater();
        for (int i = 0; i < conversations.size(); i++) {
            ChatData.Conversation conversation = conversations.get(i);
            ItemConversationBinding row = ItemConversationBinding.inflate(inflater, binding.list, false);
            String peerName = conversation.peer == null || conversation.peer.nickname == null
                    ? getString(R.string.chat_peer_default) : conversation.peer.nickname;
            String itemTitle = conversation.item == null || conversation.item.title == null
                    ? "" : conversation.item.title;
            long peerId = conversation.peer == null ? 0 : conversation.peer.id;
            row.avatar.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(
                    requireContext(), AVATAR_COLORS[(int) Math.abs(peerId % AVATAR_COLORS.length)])));
            Avatars.bind(row.avatar, peerName, conversation.peer == null ? null : conversation.peer.avatarUrl);
            row.itemThumb.setForeground(ContextCompat.getDrawable(requireContext(), R.drawable.bg_thumb_ring));
            if (conversation.item == null || conversation.item.coverUrl == null || conversation.item.coverUrl.isEmpty()) {
                row.itemThumb.setImageResource(Ui.category("OTHER").illustration);
            } else {
                Glide.with(this).load(FileUrls.resolve(BuildConfig.SERVER_BASE_URL, conversation.item.coverUrl))
                        .placeholder(Ui.category("OTHER").illustration).error(Ui.category("OTHER").illustration)
                        .into(row.itemThumb);
            }
            row.name.setText(peerName);
            row.itemTag.setText(tag(conversation, itemTitle));
            row.time.setText(TimeText.list(requireContext(), conversation.lastMessageAt));
            row.last.setText(conversation.lastMessage == null || conversation.lastMessage.isEmpty()
                    ? getString(R.string.messages_last_empty) : conversation.lastMessage);
            row.unread.setText(conversation.unread > 99 ? "99+" : String.valueOf(conversation.unread));
            row.unread.setVisibility(conversation.unread > 0 ? View.VISIBLE : View.GONE);
            if (i > 0) {
                View divider = new View(requireContext());
                divider.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.line));
                ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                lp.setMarginStart(Ui.dp(requireContext(), 16));
                lp.setMarginEnd(Ui.dp(requireContext(), 16));
                binding.list.addView(divider, lp);
            }
            row.getRoot().setOnClickListener(v -> {
                row.unread.setVisibility(View.GONE);
                startActivity(ChatActivity.open(requireContext(), conversation, peerName));
            });
            binding.list.addView(row.getRoot());
        }
        if (conversations.size() < total) {
            binding.list.addView(Ui.message(requireContext(), getString(R.string.load_more), () -> load(false)));
        }
    }

    /** 物品标题后附进行中订单的状态（如“双人帐篷 · 待交接”），已结束或无订单只显示标题。 */
    private String tag(ChatData.Conversation conversation, String itemTitle) {
        if (conversation.latestBorrow == null || conversation.latestBorrow.status == null) {
            return itemTitle;
        }
        try {
            BorrowStatus status = BorrowStatus.valueOf(conversation.latestBorrow.status);
            return status.isActive() ? getString(R.string.messages_order_tag, itemTitle, getString(status.label)) : itemTitle;
        } catch (IllegalArgumentException exception) {
            return itemTitle;
        }
    }

    /** 首页收到推送（新消息或订单变化）时调用：列表可见才刷新，隐藏时等切回 Tab 再拉。 */
    public void refreshFromPush() {
        if (binding != null && !isHidden() && isResumed()) {
            load(true);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding != null) {
            load(true);
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden && binding != null) {
            load(true);
            if (requireActivity() instanceof HomeActivity) {
                ((HomeActivity) requireActivity()).refreshUnreadBadge();
            }
            Motion.stagger(binding.content, 40);
        }
    }

    @Override
    public void onDestroyView() {
        sequence++;
        if (active != null) {
            active.cancel();
        }
        binding = null;
        super.onDestroyView();
    }
}
