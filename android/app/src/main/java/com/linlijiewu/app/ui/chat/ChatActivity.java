package com.linlijiewu.app.ui.chat;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.bumptech.glide.Glide;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.model.ChatMessage;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.ChatData;
import com.linlijiewu.app.data.remote.FileUrls;
import com.linlijiewu.app.databinding.ActivityChatBinding;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.common.Motion;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.item.ItemDetailActivity;
import com.linlijiewu.app.ui.orders.OrderDetailActivity;
import com.linlijiewu.app.util.TimeText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import retrofit2.Call;

/**
 * 聊天页：顶部钉住物品与订单入口，消息走 GET/POST /conversations/{id}/messages。
 * 新消息优先由 WebSocket 推送；推送不可用时每 5 秒用 afterId 补拉兜底，进入页面即清零未读。
 */
public class ChatActivity extends AppCompatActivity {
    private static final String EXTRA_CONVERSATION = "conversation_id";
    private static final String EXTRA_ITEM = "item_id";
    private static final String EXTRA_ORDER = "order_id";
    private static final String EXTRA_PEER = "peer_name";
    private static final String EXTRA_TITLE = "item_title";
    private static final String EXTRA_COVER = "item_cover";
    private static final long POLL_INTERVAL_MS = 5000L;

    private ActivityChatBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, View> ownRows = new HashMap<>();
    private final Map<String, TextView> ownStates = new HashMap<>();
    private final Map<String, String> pendingText = new HashMap<>();
    private final Runnable poller = this::poll;

    private long conversationId;
    private long itemId;
    private long orderId;
    private long lastMessageId;
    private String peerName = "";
    private String itemTitle = "";
    private String itemCover;
    private String lastMessageAt;
    private boolean loading;
    private boolean sending;
    private boolean resumed;
    private View emptyView;
    private Call<?> historyCall, pollCall, sendCall, openCall;
    private ChatPush push;

    /** 从会话列表进入：会话、对方与物品信息都已知。 */
    public static Intent intent(Context context, long conversationId, String peerName,
            long itemId, String itemTitle, String itemCover, long orderId) {
        return new Intent(context, ChatActivity.class)
                .putExtra(EXTRA_CONVERSATION, conversationId)
                .putExtra(EXTRA_PEER, peerName)
                .putExtra(EXTRA_ITEM, itemId)
                .putExtra(EXTRA_TITLE, itemTitle)
                .putExtra(EXTRA_COVER, itemCover)
                .putExtra(EXTRA_ORDER, orderId);
    }

    /** 从物品详情/订单进入：会话可能还不存在，先 POST /conversations 获取或创建。 */
    public static Intent forItem(Context context, long itemId) {
        return new Intent(context, ChatActivity.class).putExtra(EXTRA_ITEM, itemId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!Session.isLoggedIn(this)) {
            startActivity(new Intent(this, AuthActivity.class).putExtra("relogin", true));
            Toast.makeText(this, R.string.auth_login_needed, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        binding = ActivityChatBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        Ui.padTop(binding.header);
        Ui.padBottom(binding.inputBar);
        Ui.back(this, binding.back);

        Intent intent = getIntent();
        conversationId = intent.getLongExtra(EXTRA_CONVERSATION, 0);
        itemId = intent.getLongExtra(EXTRA_ITEM, 0);
        orderId = intent.getLongExtra(EXTRA_ORDER, 0);
        peerName = intent.getStringExtra(EXTRA_PEER) == null ? "" : intent.getStringExtra(EXTRA_PEER);
        itemTitle = intent.getStringExtra(EXTRA_TITLE) == null ? "" : intent.getStringExtra(EXTRA_TITLE);
        itemCover = intent.getStringExtra(EXTRA_COVER);

        binding.itemThumb.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        binding.itemCard.setOnClickListener(v -> openOrder());
        binding.more.setOnClickListener(v -> Ui.comingSoon(this));
        binding.send.setOnClickListener(v -> send(null));
        binding.input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send(null);
                return true;
            }
            return false;
        });
        breathe(binding.onlineDot);
        renderHeader();

        if (conversationId > 0) {
            loadHistory();
        } else if (itemId > 0) {
            openConversation();
        } else {
            Toast.makeText(this, R.string.chat_open_failed_empty, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void renderHeader() {
        binding.peerName.setText(peerName.isEmpty() ? getString(R.string.chat_peer_default) : peerName);
        binding.itemTitle.setText(itemTitle.isEmpty() ? getString(R.string.chat_item_hint) : itemTitle);
        binding.itemMeta.setText(orderId > 0
                ? getString(R.string.chat_item_order, orderId)
                : getString(R.string.chat_item_hint));
        if (itemCover == null || itemCover.isEmpty()) {
            binding.itemThumb.setImageResource(Ui.category("OTHER").illustration);
        } else {
            Glide.with(this).load(FileUrls.resolve(BuildConfig.SERVER_BASE_URL, itemCover))
                    .placeholder(R.drawable.bg_thumb_ring).error(Ui.category("OTHER").illustration)
                    .into(binding.itemThumb);
        }
    }

    private void openConversation() {
        var open = ApiClient.authenticated(this).openConversation(new ChatData.Open(itemId));
        openCall = open;
        open.enqueue(new ApiCallback<ChatData.Conversation>(this, (ChatData.Conversation value) -> {
            apply(value);
            loadHistory();
        }, message -> {
            Toast.makeText(this, getString(R.string.chat_open_failed, message), Toast.LENGTH_LONG).show();
            finish();
        }, () -> { }));
    }

    private void apply(ChatData.Conversation value) {
        conversationId = value.id;
        if (value.peer != null && value.peer.nickname != null) {
            peerName = value.peer.nickname;
        }
        if (value.item != null) {
            itemId = value.item.id;
            itemTitle = value.item.title == null ? itemTitle : value.item.title;
            itemCover = value.item.coverUrl;
        }
        renderHeader();
    }

    private void loadHistory() {
        if (conversationId <= 0) {
            return;
        }
        loading = true;
        binding.messages.removeAllViews();
        emptyView = Ui.message(this, getString(R.string.chat_loading), null);
        binding.messages.addView(emptyView);
        lastMessageId = 0;
        lastMessageAt = null;
        ownRows.clear();
        ownStates.clear();
        pendingText.clear();
        var history = ApiClient.authenticated(this).messages(conversationId, null, null, 30);
        historyCall = history;
        history.enqueue(new ApiCallback<java.util.List<ChatData.Message>>(this, (java.util.List<ChatData.Message> list) -> {
            loading = false;
            clearMessages();
            if (list == null || list.isEmpty()) {
                showEmpty();
            } else {
                for (ChatData.Message message : list) {
                    append(message);
                }
            }
            scrollToEnd();
            markRead();
        }, message -> {
            loading = false;
            clearMessages();
            emptyView = Ui.message(this, getString(R.string.chat_load_failed, message), this::loadHistory);
            binding.messages.addView(emptyView);
        }, () -> { }));
    }

    /** 断线重连或定时轮询：只取 id 大于 lastMessageId 的新消息。 */
    private void poll() {
        if (!resumed || conversationId <= 0 || loading) {
            return;
        }
        var poll = ApiClient.authenticated(this).messages(conversationId,
                null, lastMessageId == 0 ? null : lastMessageId, 100);
        pollCall = poll;
        poll.enqueue(new ApiCallback<java.util.List<ChatData.Message>>(this, (java.util.List<ChatData.Message> list) -> {
            if (list == null || list.isEmpty()) {
                return;
            }
            boolean added = false;
            for (ChatData.Message message : list) {
                added |= append(message);
            }
            if (added) {
                scrollToEnd();
                markRead();
            }
        }, message -> { /* 轮询失败不打扰用户，下一轮继续 */ }, () -> schedule()));
    }

    private void schedule() {
        handler.removeCallbacks(poller);
        if (resumed) {
            handler.postDelayed(poller, POLL_INTERVAL_MS);
        }
    }

    /** 追加一条消息；本方消息按 clientMsgId 与服务端回执对齐，避免重复上屏。 */
    private boolean append(ChatData.Message message) {
        if (message == null || message.id <= 0) {
            return false;
        }
        if (message.clientMsgId != null && ownRows.containsKey(message.clientMsgId)) {
            setState(message.clientMsgId, ChatMessage.State.SENT);
            lastMessageId = Math.max(lastMessageId, message.id);
            lastMessageAt = message.createdAt;
            return false;
        }
        if (message.id <= lastMessageId) {
            return false;
        }
        if (emptyView != null) {
            binding.messages.removeView(emptyView);
            emptyView = null;
        }
        if (message.createdAt != null && TimeText.needsDivider(lastMessageAt, message.createdAt)) {
            binding.messages.addView(timeView(TimeText.divider(this, message.createdAt)));
        }
        ChatMessage model = ChatMessage.of(message, Session.userId(this));
        binding.messages.addView(bubbleRow(model));
        lastMessageAt = message.createdAt;
        lastMessageId = message.id;
        return true;
    }

    private void send(String retryClientMsgId) {
        String text = retryClientMsgId == null
                ? binding.input.getText().toString().trim()
                : pendingText.get(retryClientMsgId);
        if (text == null || text.isEmpty() || sending || conversationId <= 0) {
            return;
        }
        final String clientMsgId = retryClientMsgId == null
                ? UUID.randomUUID().toString().toLowerCase(Locale.ROOT)
                : retryClientMsgId;
        pendingText.put(clientMsgId, text);
        sending = true;
        Motion.bounce(binding.send);
        if (retryClientMsgId == null) {
            binding.input.setText("");
            if (emptyView != null) {
                binding.messages.removeView(emptyView);
                emptyView = null;
            }
            binding.messages.addView(bubbleRow(ChatMessage.pending(text, clientMsgId)));
            scrollToEnd();
        } else {
            setState(clientMsgId, ChatMessage.State.SENDING);
        }
        var send = ApiClient.authenticated(this).sendMessage(conversationId, new ChatData.Send(text, clientMsgId));
        sendCall = send;
        send.enqueue(new ApiCallback<ChatData.Message>(this, (ChatData.Message message) -> {
            sending = false;
            setState(clientMsgId, ChatMessage.State.SENT);
            if (message != null && message.id > 0) {
                lastMessageId = Math.max(lastMessageId, message.id);
                lastMessageAt = message.createdAt;
            }
        }, error -> {
            sending = false;
            setState(clientMsgId, ChatMessage.State.FAILED);
            Toast.makeText(this, getString(R.string.chat_send_failed, error), Toast.LENGTH_LONG).show();
        }, () -> { }));
    }

    private void retry(String clientMsgId) {
        if (sending) {
            return;
        }
        send(clientMsgId);
    }

    private void setState(String clientMsgId, ChatMessage.State state) {
        if (clientMsgId == null) {
            return;
        }
        TextView status = ownStates.get(clientMsgId);
        View row = ownRows.get(clientMsgId);
        if (status == null || row == null) {
            return;
        }
        status.setText(state == ChatMessage.State.SENDING ? getString(R.string.chat_sending)
                : state == ChatMessage.State.FAILED ? getString(R.string.chat_failed) : "");
        status.setVisibility(state == ChatMessage.State.SENT ? View.GONE : View.VISIBLE);
        status.setTextColor(ContextCompat.getColor(this, state == ChatMessage.State.FAILED
                ? R.color.coral : R.color.sub));
        row.setAlpha(state == ChatMessage.State.SENDING ? 0.6f : 1f);
        row.setOnClickListener(state == ChatMessage.State.FAILED ? v -> retry(clientMsgId) : null);
        row.setClickable(state == ChatMessage.State.FAILED);
    }

    private void markRead() {
        var read = ApiClient.authenticated(this).readConversation(conversationId);
        read.enqueue(new ApiCallback<>(this, value -> { }, message -> { }, () -> { }));
    }

    private void openOrder() {
        if (orderId > 0) {
            startActivity(OrderDetailActivity.intent(this, orderId));
        } else if (itemId > 0) {
            startActivity(ItemDetailActivity.intent(this, itemId));
        }
    }

    private View bubbleRow(ChatMessage message) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        TextView status = null;
        if (message.type == ChatMessage.Type.MINE) {
            row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            status = new TextView(this, null, 0, R.style.T_Sub);
            status.setTextSize(11);
            status.setPadding(0, 0, Ui.dp(this, 8), 0);
            status.setVisibility(View.GONE);
            row.addView(status);
        } else {
            row.setGravity(Gravity.START | Gravity.BOTTOM);
            row.addView(avatarView());
        }
        row.addView(bubble(message));
        if (message.clientMsgId != null) {
            ownRows.put(message.clientMsgId, row);
            if (status != null) {
                ownStates.put(message.clientMsgId, status);
            }
        }
        if (message.state != ChatMessage.State.SENT) {
            setState(message.clientMsgId, message.state);
        }
        return row;
    }

    private TextView bubble(ChatMessage message) {
        boolean mine = message.type == ChatMessage.Type.MINE;
        TextView text = new TextView(this, null, 0, R.style.T);
        text.setText(message.text);
        text.setTextSize(14.5f);
        text.setLineSpacing(0, 1.3f);
        text.setTextIsSelectable(true);
        text.setMaxWidth(Math.round(getResources().getDisplayMetrics().widthPixels * 0.68f));
        text.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        text.setBackgroundResource(mine ? R.drawable.bg_bubble_me : R.drawable.bg_bubble_you);
        text.setTextColor(ContextCompat.getColor(this, mine ? R.color.surface : R.color.ink));
        return text;
    }

    private TextView avatarView() {
        TextView avatar = new TextView(this, null, 0, R.style.Avatar);
        avatar.setText(peerName.isEmpty() ? "" : peerName.substring(0, 1));
        avatar.setTextSize(13);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
        params.setMarginEnd(Ui.dp(this, 8));
        avatar.setLayoutParams(params);
        return avatar;
    }

    private View timeView(String text) {
        TextView view = new TextView(this, null, 0, R.style.T_Sub);
        view.setText(text);
        view.setTextSize(11.5f);
        view.setGravity(Gravity.CENTER);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        row.addView(view);
        return row;
    }

    private void showEmpty() {
        emptyView = Ui.message(this, getString(R.string.chat_empty), null);
        binding.messages.addView(emptyView);
    }

    private void clearMessages() {
        binding.messages.removeAllViews();
        emptyView = null;
    }

    private void scrollToEnd() {
        binding.scroll.post(() -> binding.scroll.smoothScrollTo(0, binding.messages.getHeight()));
    }

    private void breathe(View dot) {
        if (!Motion.enabled(this)) {
            return;
        }
        android.animation.ObjectAnimator animator = android.animation.ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.35f);
        animator.setDuration(900);
        animator.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        animator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        animator.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (conversationId > 0 && push == null && ChatPush.available(this)) {
            push = new ChatPush(this, conversationId, new ChatPush.Listener() {
                @Override public void onMessage(ChatData.Message message) {
                    if (append(message)) {
                        scrollToEnd();
                        markRead();
                    }
                }

                @Override public void onConnected(String reason) {
                    poll();
                }
            });
            push.start();
        }
        schedule();
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(poller);
        if (push != null) {
            push.stop();
            push = null;
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (historyCall != null) { historyCall.cancel(); }
        if (pollCall != null) { pollCall.cancel(); }
        if (sendCall != null) { sendCall.cancel(); }
        if (openCall != null) { openCall.cancel(); }
        super.onDestroy();
    }
}
