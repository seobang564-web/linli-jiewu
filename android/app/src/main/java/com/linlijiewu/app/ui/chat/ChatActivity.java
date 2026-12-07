package com.linlijiewu.app.ui.chat;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.bumptech.glide.Glide;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.model.BorrowStatus;
import com.linlijiewu.app.data.model.ChatMessage;
import com.linlijiewu.app.data.model.ItemStatus;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.BorrowData;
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
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import retrofit2.Call;

/**
 * 聊天页：顶部钉住物品与订单状态，消息走 GET/POST /conversations/{id}/messages。
 * 新消息与订单状态优先由 WebSocket 推送；推送断开时每 5 秒用 afterId 补拉兜底，重连后补拉一次。
 * 顶部“查看更早的消息”用 beforeId 向上翻页；连续发送按输入顺序排队，失败可点击重试。
 */
public class ChatActivity extends AppCompatActivity {
    public static final String EXTRA_ORDER_STATUS = "order_status";
    public static final String EXTRA_ITEM_STATUS = "item_status";
    private static final String EXTRA_CONVERSATION = "conversation_id";
    private static final String EXTRA_ITEM = "item_id";
    private static final String EXTRA_ORDER = "order_id";
    private static final String EXTRA_PEER = "peer_name";
    private static final String EXTRA_TITLE = "item_title";
    private static final String EXTRA_COVER = "item_cover";
    private static final long POLL_INTERVAL_MS = 5000L;
    private static final int PAGE_SIZE = 30;

    private enum Link { CONNECTING, ONLINE, POLLING }

    private ActivityChatBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 本地先上屏的本方气泡（按 clientMsgId），服务端回执或补拉到同一条时只改状态不重复上屏。 */
    private final Map<String, View> ownRows = new HashMap<>();
    private final Map<String, TextView> ownStates = new HashMap<>();
    /** 已显示的服务端消息 id，推送、轮询和翻页之间去重。 */
    private final Set<Long> shown = new HashSet<>();
    /** 已确认不属于本会话的订单，避免每次推送都去查详情。 */
    private final Set<Long> unrelatedBorrows = new HashSet<>();
    private final ChatOutbox outbox = new ChatOutbox();
    private final Runnable poller = this::poll;

    private long conversationId;
    private long itemId;
    private long orderId;
    private String orderStatus;
    private String itemStatus;
    private long lastMessageId;
    private long oldestMessageId;
    private String peerName = "";
    private String itemTitle = "";
    private String itemCover;
    private String lastMessageAt;
    private String firstMessageAt;
    private boolean loading;
    private boolean loadingOlder;
    private boolean hasOlder;
    private boolean resumed;
    private Link link = Link.CONNECTING;
    private View emptyView;
    private TextView olderView;
    private View firstDivider;
    private ObjectAnimator breathing;
    private Call<?> historyCall, olderCall, pollCall, sendCall, openCall, borrowCall;
    private ChatPush push;

    /** 从订单等已知会话的入口进入。 */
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

    /** 从会话列表进入：带上物品状态与最近订单，顶部无需再请求即可显示。 */
    public static Intent open(Context context, ChatData.Conversation conversation, String peerName) {
        ChatData.ItemRef item = conversation.item;
        ChatData.BorrowRef borrow = conversation.latestBorrow;
        return intent(context, conversation.id, peerName, item == null ? 0 : item.id,
                item == null ? "" : item.title, item == null ? null : item.coverUrl, borrow == null ? 0 : borrow.id)
                .putExtra(EXTRA_ORDER_STATUS, borrow == null ? null : borrow.status)
                .putExtra(EXTRA_ITEM_STATUS, item == null ? null : item.status);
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
        orderStatus = intent.getStringExtra(EXTRA_ORDER_STATUS);
        itemStatus = intent.getStringExtra(EXTRA_ITEM_STATUS);
        peerName = intent.getStringExtra(EXTRA_PEER) == null ? "" : intent.getStringExtra(EXTRA_PEER);
        itemTitle = intent.getStringExtra(EXTRA_TITLE) == null ? "" : intent.getStringExtra(EXTRA_TITLE);
        itemCover = intent.getStringExtra(EXTRA_COVER);

        binding.itemThumb.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        binding.itemCard.setOnClickListener(v -> openOrder());
        binding.menu.setOnClickListener(v -> showMenu());
        binding.more.setOnClickListener(v -> showQuickPhrases());
        binding.send.setOnClickListener(v -> send());
        binding.input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send();
                return true;
            }
            return false;
        });
        setLink(ChatPush.available(this) ? Link.CONNECTING : Link.POLLING);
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
        if (orderId > 0) {
            BorrowStatus status = borrowStatus(orderStatus);
            binding.itemMeta.setText(status == null ? getString(R.string.chat_item_order, orderId)
                    : getString(R.string.chat_meta_order, orderId, getString(status.label)));
            binding.viewTarget.setText(R.string.chat_view_order);
        } else {
            ItemStatus status = itemStatus(itemStatus);
            binding.itemMeta.setText(status == null || status == ItemStatus.AVAILABLE
                    ? getString(R.string.chat_item_hint)
                    : getString(R.string.chat_meta_item_status, getString(status.label)));
            binding.viewTarget.setText(R.string.chat_view_item);
        }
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
            startPush();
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
            itemStatus = value.item.status == null ? itemStatus : value.item.status;
        }
        if (value.latestBorrow != null && value.latestBorrow.id >= orderId) {
            orderId = value.latestBorrow.id;
            orderStatus = value.latestBorrow.status;
        }
        renderHeader();
    }

    private void loadHistory() {
        if (conversationId <= 0) {
            return;
        }
        if (olderCall != null) {
            olderCall.cancel();
        }
        loading = true;
        loadingOlder = false;
        hasOlder = false;
        binding.messages.removeAllViews();
        olderView = null;
        firstDivider = null;
        emptyView = Ui.message(this, getString(R.string.chat_loading), null);
        binding.messages.addView(emptyView);
        lastMessageId = 0;
        oldestMessageId = 0;
        lastMessageAt = null;
        firstMessageAt = null;
        shown.clear();
        ownRows.clear();
        ownStates.clear();
        outbox.clear();
        var history = ApiClient.authenticated(this).messages(conversationId, null, null, PAGE_SIZE);
        historyCall = history;
        history.enqueue(new ApiCallback<List<ChatData.Message>>(this, (List<ChatData.Message> list) -> {
            loading = false;
            clearMessages();
            if (list == null || list.isEmpty()) {
                showEmpty();
            } else {
                hasOlder = list.size() >= PAGE_SIZE;
                if (hasOlder) {
                    renderOlderRow();
                }
                for (ChatData.Message message : list) {
                    append(message);
                }
            }
            scrollToEnd();
            markRead();
            poll();
        }, message -> {
            loading = false;
            clearMessages();
            emptyView = Ui.message(this, getString(R.string.chat_load_failed, message), this::loadHistory);
            binding.messages.addView(emptyView);
        }, () -> { }));
    }

    /** 顶部翻页入口：有更早消息时可点，翻到头后显示“没有更早的消息了”。 */
    private void renderOlderRow() {
        if (olderView == null) {
            olderView = Ui.message(this, "", null);
            olderView.setGravity(Gravity.CENTER);
            olderView.setTextSize(12);
            binding.messages.addView(olderView, 0);
        }
        olderView.setText(loadingOlder ? R.string.chat_loading_older
                : hasOlder ? R.string.chat_load_older : R.string.chat_no_older);
        olderView.setOnClickListener(hasOlder && !loadingOlder ? v -> loadOlder() : null);
        olderView.setClickable(hasOlder && !loadingOlder);
    }

    /** 用 beforeId 取更早一页，插到顶部并保持当前可视位置不跳动。 */
    private void loadOlder() {
        if (loadingOlder || !hasOlder || oldestMessageId <= 0) {
            return;
        }
        loadingOlder = true;
        renderOlderRow();
        var older = ApiClient.authenticated(this).messages(conversationId, oldestMessageId, null, PAGE_SIZE);
        olderCall = older;
        older.enqueue(new ApiCallback<List<ChatData.Message>>(this, (List<ChatData.Message> list) -> {
            loadingOlder = false;
            prepend(list == null ? java.util.Collections.emptyList() : list);
        }, message -> {
            loadingOlder = false;
            renderOlderRow();
            olderView.setText(getString(R.string.chat_load_older_failed, message));
        }, () -> { }));
    }

    private void prepend(List<ChatData.Message> list) {
        int oldHeight = binding.messages.getHeight();
        int oldScroll = binding.scroll.getScrollY();
        int index = olderView == null ? 0 : binding.messages.indexOfChild(olderView) + 1;
        String previousFirstAt = firstMessageAt;
        View previousFirstDivider = firstDivider;
        String last = null;
        View newFirstDivider = null;
        ChatData.Message newFirst = null;
        long me = Session.userId(this);
        for (ChatData.Message message : list) {
            if (message == null || message.id <= 0 || !shown.add(message.id)) {
                continue;
            }
            if (message.createdAt != null && TimeText.needsDivider(last, message.createdAt)) {
                View divider = timeView(TimeText.divider(this, message.createdAt));
                binding.messages.addView(divider, index++);
                if (newFirst == null) {
                    newFirstDivider = divider;
                }
            }
            binding.messages.addView(bubbleRow(ChatMessage.of(message, me)), index++);
            if (newFirst == null) {
                newFirst = message;
            }
            if (message.createdAt != null) {
                last = message.createdAt;
            }
        }
        if (newFirst != null) {
            oldestMessageId = newFirst.id;
            firstMessageAt = newFirst.createdAt;
            firstDivider = newFirstDivider;
            if (previousFirstDivider != null && last != null && previousFirstAt != null
                    && !TimeText.needsDivider(last, previousFirstAt)) {
                binding.messages.removeView(previousFirstDivider);
            }
        }
        hasOlder = list.size() >= PAGE_SIZE;
        renderOlderRow();
        binding.messages.post(() -> binding.scroll.scrollTo(0,
                oldScroll + Math.max(0, binding.messages.getHeight() - oldHeight)));
    }

    /** 补拉：只取 id 大于 lastMessageId 的新消息。推送断开时由定时器驱动，重连/回到前台时补一次。 */
    private void poll() {
        if (!resumed || conversationId <= 0 || loading) {
            return;
        }
        handler.removeCallbacks(poller);
        if (pollCall != null) {
            pollCall.cancel();
        }
        var poll = ApiClient.authenticated(this).messages(conversationId, null, lastMessageId, 100);
        pollCall = poll;
        poll.enqueue(new ApiCallback<List<ChatData.Message>>(this, (List<ChatData.Message> list) -> {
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
        }, message -> { /* 轮询失败不打扰用户，下一轮继续 */ }, this::schedule));
    }

    /** 只在推送不可用时轮询；推送在线时由 WebSocket 实时送达。 */
    private void schedule() {
        handler.removeCallbacks(poller);
        if (resumed && link != Link.ONLINE) {
            handler.postDelayed(poller, POLL_INTERVAL_MS);
        }
    }

    /** 追加一条服务端消息；本方消息按 clientMsgId 与本地气泡对齐，避免重复上屏。 */
    private boolean append(ChatData.Message message) {
        if (message == null || message.id <= 0) {
            return false;
        }
        if (message.clientMsgId != null && ownRows.containsKey(message.clientMsgId)) {
            outbox.sent(message.clientMsgId);
            setState(message.clientMsgId, ChatMessage.State.SENT);
            shown.add(message.id);
            lastMessageId = Math.max(lastMessageId, message.id);
            return false;
        }
        if (!shown.add(message.id)) {
            lastMessageId = Math.max(lastMessageId, message.id);
            return false;
        }
        removeEmpty();
        boolean first = oldestMessageId == 0;
        if (message.createdAt != null && TimeText.needsDivider(lastMessageAt, message.createdAt)) {
            View divider = timeView(TimeText.divider(this, message.createdAt));
            binding.messages.addView(divider);
            if (first) {
                firstDivider = divider;
            }
        }
        binding.messages.addView(bubbleRow(ChatMessage.of(message, Session.userId(this))));
        if (first) {
            oldestMessageId = message.id;
            firstMessageAt = message.createdAt;
        }
        if (message.createdAt != null) {
            lastMessageAt = message.createdAt;
        }
        lastMessageId = Math.max(lastMessageId, message.id);
        return true;
    }

    private void send() {
        String text = binding.input.getText().toString().trim();
        if (text.isEmpty() || conversationId <= 0 || loading) {
            return;
        }
        String clientMsgId = UUID.randomUUID().toString().toLowerCase(Locale.ROOT);
        Motion.bounce(binding.send);
        binding.input.setText("");
        removeEmpty();
        String now = nowIso();
        if (TimeText.needsDivider(lastMessageAt, now)) {
            binding.messages.addView(timeView(TimeText.divider(this, now)));
        }
        lastMessageAt = now;
        binding.messages.addView(bubbleRow(ChatMessage.pending(text, clientMsgId)));
        scrollToEnd();
        if (outbox.add(clientMsgId, text)) {
            pump();
        }
    }

    /** 逐条发送队列里的消息，一条结束（成功或失败）后再发下一条。 */
    private void pump() {
        String clientMsgId = outbox.next();
        if (clientMsgId == null) {
            return;
        }
        String text = outbox.text(clientMsgId);
        setState(clientMsgId, ChatMessage.State.SENDING);
        var send = ApiClient.authenticated(this).sendMessage(conversationId, new ChatData.Send(text, clientMsgId));
        sendCall = send;
        send.enqueue(new ApiCallback<ChatData.Message>(this, (ChatData.Message message) -> {
            outbox.sent(clientMsgId);
            setState(clientMsgId, ChatMessage.State.SENT);
            if (message != null && message.id > 0) {
                shown.add(message.id);
                if (message.createdAt != null) {
                    lastMessageAt = message.createdAt;
                }
            }
            pump();
        }, error -> {
            outbox.failed(clientMsgId);
            setState(clientMsgId, ChatMessage.State.FAILED);
            Toast.makeText(this, getString(R.string.chat_send_failed, error), Toast.LENGTH_LONG).show();
            pump();
        }, () -> { }));
    }

    private void retry(String clientMsgId) {
        if (!outbox.isPending(clientMsgId)) {
            return;
        }
        boolean start = outbox.retry(clientMsgId);
        setState(clientMsgId, ChatMessage.State.SENDING);
        if (start) {
            pump();
        }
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
        if (conversationId <= 0) {
            return;
        }
        var read = ApiClient.authenticated(this).readConversation(conversationId);
        read.enqueue(new ApiCallback<>(this, value -> { }, message -> { }, () -> { }));
    }

    /**
     * 订单推送只带 borrowId 与状态，且会推送本人所有订单；查一次详情确认属于本会话后，
     * 更新顶部订单状态并插入一条系统提示。
     */
    private void onBorrowUpdated(ChatData.BorrowUpdate update) {
        if (update == null || update.borrowId <= 0 || update.borrowId < orderId
                || unrelatedBorrows.contains(update.borrowId)) {
            return;
        }
        var detail = ApiClient.authenticated(this).borrow(update.borrowId);
        borrowCall = detail;
        detail.enqueue(new ApiCallback<BorrowData>(this, (BorrowData value) -> {
            if (value.conversationId == null || value.conversationId != conversationId) {
                unrelatedBorrows.add(value.id);
                return;
            }
            boolean changed = value.id != orderId || orderStatus == null || !orderStatus.equals(value.status);
            orderId = value.id;
            orderStatus = value.status;
            if (value.item != null && value.item.status != null) {
                itemStatus = value.item.status;
            }
            renderHeader();
            if (changed) {
                addEvent(value.id, value.status);
            }
        }, message -> { /* 下次推送或重进页面时再同步 */ }, () -> { }));
    }

    private void addEvent(long borrowId, String status) {
        BorrowStatus parsed = borrowStatus(status);
        if (parsed == null) {
            return;
        }
        removeEmpty();
        TextView text = new TextView(this, null, 0, R.style.T_Sub);
        text.setText(getString(R.string.chat_borrow_event, borrowId, getString(parsed.label)));
        text.setTextSize(12);
        text.setGravity(Gravity.CENTER);
        text.setBackgroundResource(R.drawable.bg_chip);
        text.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        text.setOnClickListener(v -> startActivity(OrderDetailActivity.intent(this, borrowId)));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        row.addView(text);
        binding.messages.addView(row);
        scrollToEnd();
    }

    private void showMenu() {
        PopupMenu menu = new PopupMenu(this, binding.menu);
        if (itemId > 0) {
            menu.getMenu().add(0, 1, 0, R.string.chat_menu_item);
        }
        if (orderId > 0) {
            menu.getMenu().add(0, 2, 1, R.string.chat_menu_order);
        }
        menu.getMenu().add(0, 3, 2, R.string.chat_menu_refresh);
        menu.setOnMenuItemClickListener(entry -> {
            if (entry.getItemId() == 1) {
                startActivity(ItemDetailActivity.intent(this, itemId));
            } else if (entry.getItemId() == 2) {
                startActivity(OrderDetailActivity.intent(this, orderId));
            } else if (emptyView != null && !loading) {
                loadHistory();
            } else {
                poll();
            }
            return true;
        });
        menu.show();
    }

    /** 快捷短语只填入输入框，由用户确认后再发送。 */
    private void showQuickPhrases() {
        int[] phrases = {R.string.chat_quick_1, R.string.chat_quick_2, R.string.chat_quick_3,
                R.string.chat_quick_4, R.string.chat_quick_5};
        PopupMenu menu = new PopupMenu(this, binding.more);
        for (int i = 0; i < phrases.length; i++) {
            menu.getMenu().add(0, i, i, phrases[i]);
        }
        menu.setOnMenuItemClickListener(entry -> {
            String phrase = getString(phrases[entry.getItemId()]);
            binding.input.setText(phrase);
            binding.input.setSelection(phrase.length());
            binding.input.requestFocus();
            return true;
        });
        menu.show();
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
        if (message.id == 0 && message.clientMsgId != null) {
            ownRows.put(message.clientMsgId, row);
            if (status != null) {
                ownStates.put(message.clientMsgId, status);
            }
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
        avatar.setText(Initials.of(peerName));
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

    private void removeEmpty() {
        if (emptyView != null) {
            binding.messages.removeView(emptyView);
            emptyView = null;
        }
    }

    private void clearMessages() {
        binding.messages.removeAllViews();
        emptyView = null;
        olderView = null;
        firstDivider = null;
    }

    private void scrollToEnd() {
        binding.scroll.post(() -> binding.scroll.smoothScrollTo(0, binding.messages.getHeight()));
    }

    /** 顶部连接状态：在线绿点呼吸；连接中/轮询兜底为灰点。 */
    private void setLink(Link value) {
        link = value;
        binding.onlineText.setText(value == Link.ONLINE ? R.string.chat_online
                : value == Link.CONNECTING ? R.string.chat_connecting : R.string.chat_offline_polling);
        binding.onlineDot.setBackgroundResource(value == Link.ONLINE ? R.drawable.bg_dot_online : R.drawable.bg_dot_gray);
        if (breathing != null) {
            breathing.cancel();
            breathing = null;
        }
        binding.onlineDot.setAlpha(1f);
        if (value == Link.ONLINE && Motion.enabled(this)) {
            breathing = ObjectAnimator.ofFloat(binding.onlineDot, View.ALPHA, 1f, 0.35f);
            breathing.setDuration(900);
            breathing.setRepeatMode(ValueAnimator.REVERSE);
            breathing.setRepeatCount(ValueAnimator.INFINITE);
            breathing.start();
        }
    }

    private void startPush() {
        if (!resumed || conversationId <= 0 || push != null) {
            return;
        }
        if (!ChatPush.available(this)) {
            setLink(Link.POLLING);
            return;
        }
        setLink(Link.CONNECTING);
        push = new ChatPush(this, conversationId, new ChatPush.Listener() {
            @Override public void onMessage(ChatData.Message message) {
                if (loading) {
                    return;
                }
                if (append(message)) {
                    scrollToEnd();
                    markRead();
                }
            }

            @Override public void onBorrowUpdated(ChatData.BorrowUpdate update) {
                ChatActivity.this.onBorrowUpdated(update);
            }

            @Override public void onConnected(String reason) {
                setLink(Link.ONLINE);
                handler.removeCallbacks(poller);
                poll();
            }

            @Override public void onDisconnected() {
                if (link != Link.POLLING) {
                    setLink(Link.POLLING);
                    schedule();
                }
            }
        });
        push.start();
    }

    /** 与服务端消息时间同格式（+08:00），用于本地气泡的时间分隔判断。 */
    private static String nowIso() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return format.format(new Date());
    }

    private static BorrowStatus borrowStatus(String value) {
        if (value == null) {
            return null;
        }
        try {
            return BorrowStatus.valueOf(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static ItemStatus itemStatus(String value) {
        if (value == null) {
            return null;
        }
        try {
            return ItemStatus.valueOf(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        startPush();
        if (push == null) {
            poll();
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
        if (breathing != null) {
            breathing.cancel();
        }
        for (Call<?> call : new Call<?>[]{historyCall, olderCall, pollCall, sendCall, openCall, borrowCall}) {
            if (call != null) {
                call.cancel();
            }
        }
        super.onDestroy();
    }
}
