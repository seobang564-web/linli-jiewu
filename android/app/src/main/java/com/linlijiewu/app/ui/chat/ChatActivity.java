package com.linlijiewu.app.ui.chat;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.bumptech.glide.Glide;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.R;
import com.linlijiewu.app.data.local.ChatFileStore;
import com.linlijiewu.app.data.model.BorrowStatus;
import com.linlijiewu.app.data.model.ChatMessage;
import com.linlijiewu.app.data.model.ItemStatus;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.BorrowData;
import com.linlijiewu.app.data.remote.ChatData;
import com.linlijiewu.app.data.remote.FileUrls;
import com.linlijiewu.app.data.remote.ItemData;
import com.linlijiewu.app.databinding.ActivityChatBinding;
import com.linlijiewu.app.databinding.SheetChatAttachBinding;
import com.linlijiewu.app.ui.auth.AuthActivity;
import com.linlijiewu.app.ui.common.Avatars;
import com.linlijiewu.app.ui.common.ImageViewerActivity;
import com.linlijiewu.app.ui.common.Motion;
import com.linlijiewu.app.ui.common.Session;
import com.linlijiewu.app.ui.common.Ui;
import com.linlijiewu.app.ui.item.ItemDetailActivity;
import com.linlijiewu.app.ui.orders.OrderDetailActivity;
import com.linlijiewu.app.ui.publish.PickupActivity;
import com.linlijiewu.app.util.ImageCompressor;
import com.linlijiewu.app.util.MapNavigator;
import com.linlijiewu.app.util.TimeText;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import retrofit2.Call;

/**
 * 聊天页：顶部钉住物品与订单状态，消息走 GET/POST /conversations/{id}/messages。
 * 新消息与订单状态优先由 WebSocket 推送；推送断开时每 5 秒用 afterId 补拉兜底，重连后补拉一次。
 * 顶部“查看更早的消息”用 beforeId 向上翻页；连续发送按输入顺序排队，失败可点击重试。
 * 左下角加号：相册、拍摄（压缩后走 POST /images）、发送位置（选点页）、发送文件（POST /chat-files，≤10 MB）。
 */
public class ChatActivity extends AppCompatActivity {
    public static final String EXTRA_ORDER_STATUS = "order_status";
    public static final String EXTRA_ITEM_STATUS = "item_status";
    private static final String EXTRA_CONVERSATION = "conversation_id";
    private static final String EXTRA_ITEM = "item_id";
    private static final String EXTRA_ORDER = "order_id";
    private static final String EXTRA_PEER = "peer_name";
    public static final String EXTRA_PEER_AVATAR = "peer_avatar";
    /** 对方的用户 id，用来打开对方主页；入口不知道时为 0，等会话信息返回后补上。 */
    public static final String EXTRA_PEER_ID = "peer_id";
    private static final String EXTRA_TITLE = "item_title";
    private static final String EXTRA_COVER = "item_cover";
    private static final long POLL_INTERVAL_MS = 5000L;
    private static final int PAGE_SIZE = 30;

    private static final String STATE_CAMERA = "camera_uri";
    private static final String STATE_PENDING = "pending_drafts";

    private enum Link { CONNECTING, ONLINE, POLLING }

    /** 待发送的一条消息：文字、图片（本地 Uri）、文件（本地 Uri + 名称大小）或位置；上传成功后记下服务端编号。 */
    static final class ChatDraft {
        final String kind;
        final String text;
        final Uri uri;
        final String name;
        final long size;
        final String mime;
        final double lat;
        final double lng;
        String uploadedId;

        private ChatDraft(String kind, String text, Uri uri, String name, long size, String mime, double lat, double lng) {
            this.kind = kind;
            this.text = text;
            this.uri = uri;
            this.name = name;
            this.size = size;
            this.mime = mime;
            this.lat = lat;
            this.lng = lng;
        }

        static ChatDraft text(String text) {
            return new ChatDraft(ChatData.TEXT, text, null, null, -1, null, 0, 0);
        }

        static ChatDraft image(Uri uri) {
            return new ChatDraft(ChatData.IMAGE, null, uri, null, -1, "image/jpeg", 0, 0);
        }

        static ChatDraft file(Uri uri, ChatAttachments.FileInfo info) {
            return new ChatDraft(ChatData.FILE, null, uri, info.name, info.size, info.mime, 0, 0);
        }

        static ChatDraft location(double lat, double lng, String label) {
            return new ChatDraft(ChatData.LOCATION, label, null, null, -1, null, lat, lng);
        }

        boolean needsUpload() {
            return (ChatData.IMAGE.equals(kind) || ChatData.FILE.equals(kind)) && uploadedId == null;
        }

        ChatData.Send body(String clientMsgId) {
            switch (kind) {
                case ChatData.IMAGE: return ChatData.Send.image(uploadedId, clientMsgId);
                case ChatData.FILE: return ChatData.Send.file(uploadedId, clientMsgId);
                case ChatData.LOCATION: return ChatData.Send.location(lat, lng, text, clientMsgId);
                default: return new ChatData.Send(text, clientMsgId);
            }
        }
    }

    /** 随页面状态保存的一条未送达消息：发送失败的保持失败态等待重试，发送中的重建后继续发送。 */
    private static final class PendingDraft {
        final String clientMsgId;
        final ChatDraft draft;
        final boolean failed;

        PendingDraft(String clientMsgId, ChatDraft draft, boolean failed) {
            this.clientMsgId = clientMsgId;
            this.draft = draft;
            this.failed = failed;
        }
    }

    private ActivityChatBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 本地先上屏的本方气泡（按 clientMsgId），服务端回执或补拉到同一条时只改状态不重复上屏。 */
    private final Map<String, View> ownRows = new HashMap<>();
    /** 刚滚到底部后的一小段时间内，图片晚到撑高列表也继续贴底（uptime 毫秒）。 */
    private long stickToEndUntil;
    private final Map<String, TextView> ownStates = new HashMap<>();
    /** 已显示的服务端消息 id，推送、轮询和翻页之间去重。 */
    private final Set<Long> shown = new HashSet<>();
    /** 已确认不属于本会话的订单，避免每次推送都去查详情。 */
    private final Set<Long> unrelatedBorrows = new HashSet<>();
    private final ChatOutbox<ChatDraft> outbox = new ChatOutbox<>();
    /** 发送失败、等待用户点击重试的本地消息编号。 */
    private final Set<String> failedDrafts = new HashSet<>();
    /** 历史加载期间已从服务端看到的 clientMsgId，恢复草稿时跳过已在服务端的消息，避免重复气泡。 */
    private final Set<String> serverClientIds = new HashSet<>();
    /** 旋转/重建时随 Bundle 恢复、等待历史加载完成后重新上屏的未送达消息。 */
    private final List<PendingDraft> restoredDrafts = new ArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** 打开文件前检查是否还在，与图片压缩分开，避免排队等待。 */
    private final ExecutorService fileChecks = Executors.newSingleThreadExecutor();
    private final Set<String> downloading = new HashSet<>();
    private ChatFileStore chatFiles;
    private Uri cameraUri;
    private Call<?> uploadCall;

    private final ActivityResultLauncher<PickVisualMediaRequest> albumLauncher = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) {
                    queueDraft(ChatDraft.image(uri));
                }
            });
    private final ActivityResultLauncher<Uri> cameraLauncher = registerForActivityResult(
            new ActivityResultContracts.TakePicture(), taken -> {
                if (Boolean.TRUE.equals(taken) && cameraUri != null) {
                    queueDraft(ChatDraft.image(cameraUri));
                }
                cameraUri = null;
            });
    private final ActivityResultLauncher<Intent> locationLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (result.getResultCode() == RESULT_OK && data != null && data.hasExtra(PickupActivity.EXTRA_LAT)) {
                    queueDraft(ChatDraft.location(data.getDoubleExtra(PickupActivity.EXTRA_LAT, 0),
                            data.getDoubleExtra(PickupActivity.EXTRA_LNG, 0),
                            data.getStringExtra(PickupActivity.EXTRA_LABEL)));
                }
            });
    private final ActivityResultLauncher<String[]> fileLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), this::onFilePicked);
    private final Runnable poller = this::poll;

    private long conversationId;
    private long itemId;
    private long orderId;
    private String orderStatus;
    private String itemStatus;
    private long lastMessageId;
    private long oldestMessageId;
    private String peerName = "";
    private String peerAvatar;
    private long peerId;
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
                .putExtra(EXTRA_PEER_AVATAR, conversation.peer == null ? null : conversation.peer.avatarUrl)
                .putExtra(EXTRA_PEER_ID, conversation.peer == null ? 0L : conversation.peer.id)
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
        chatFiles = new ChatFileStore(this);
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
        peerAvatar = intent.getStringExtra(EXTRA_PEER_AVATAR);
        peerId = intent.getLongExtra(EXTRA_PEER_ID, 0);
        binding.peerName.setOnClickListener(v -> openPeerProfile());
        itemTitle = intent.getStringExtra(EXTRA_TITLE) == null ? "" : intent.getStringExtra(EXTRA_TITLE);
        itemCover = intent.getStringExtra(EXTRA_COVER);

        binding.itemThumb.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        binding.itemCard.setOnClickListener(v -> openOrder());
        binding.menu.setOnClickListener(v -> showMenu());
        binding.more.setOnClickListener(v -> showAttachSheet());
        binding.messages.addOnLayoutChangeListener(this::keepAtEnd);
        if (savedInstanceState != null) {
            if (savedInstanceState.getString(STATE_CAMERA) != null) {
                cameraUri = Uri.parse(savedInstanceState.getString(STATE_CAMERA));
            }
            readPending(savedInstanceState);
        }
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
            peerAvatar = value.peer.avatarUrl;
            peerId = value.peer.id;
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

    /** 全部未送达消息：等待历史加载后重新上屏的，加上发送队列里的（历史加载期间也可能新发）。 */
    private List<PendingDraft> unsentDrafts() {
        Map<String, PendingDraft> waiting = new LinkedHashMap<>();
        for (PendingDraft item : restoredDrafts) {
            waiting.put(item.clientMsgId, item);
        }
        return outbox.unsent(waiting, (id, draft) -> new PendingDraft(id, draft, failedDrafts.contains(id)));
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
        // 刷新或页面重建前先记下未送达消息（发送中与失败），历史加载完成后重新上屏，避免草稿丢失
        List<PendingDraft> unsent = unsentDrafts();
        restoredDrafts.clear();
        restoredDrafts.addAll(unsent);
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
        failedDrafts.clear();
        serverClientIds.clear();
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
            restorePending(true);
            scrollToEnd();
            markRead();
            poll();
        }, message -> {
            loading = false;
            clearMessages();
            // 先恢复未送达草稿，再把加载失败提示放在底部，避免“重试”入口被 removeEmpty 一起清掉
            restorePending(false);
            emptyView = Ui.message(this, getString(R.string.chat_load_failed, message), this::loadHistory);
            binding.messages.addView(emptyView);
        }, () -> { }));
    }

    /** 历史加载完成后把未送达消息重新上屏：发送中且历史成功时继续自动发送，失败或离线时保留为可点击重试。 */
    private void restorePending(boolean autoSend) {
        if (restoredDrafts.isEmpty()) {
            return;
        }
        List<PendingDraft> pending = new ArrayList<>(restoredDrafts);
        restoredDrafts.clear();
        for (PendingDraft item : pending) {
            if (serverClientIds.contains(item.clientMsgId)) {
                continue; // 服务端已保存这条消息（同 clientMsgId），历史里已经显示
            }
            boolean failed = item.failed || !autoSend;
            showOwnBubble(item.clientMsgId, item.draft, failed ? ChatMessage.State.FAILED : ChatMessage.State.SENDING);
            if (failed) {
                outbox.restoreFailed(item.clientMsgId, item.draft);
                failedDrafts.add(item.clientMsgId);
            } else {
                outbox.add(item.clientMsgId, item.draft);
            }
        }
        if (autoSend) {
            pump();
        }
    }

    /** 直接添加一个本方气泡，不生成新的 clientMsgId、不写时间分隔（用于恢复未送达草稿）。 */
    private void showOwnBubble(String clientMsgId, ChatDraft draft, ChatMessage.State state) {
        removeEmpty();
        binding.messages.addView(bubbleRow(true, draftContent(clientMsgId, draft), clientMsgId, state));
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
        stickToEndUntil = 0;
        int oldHeight = binding.messages.getHeight();
        int oldScroll = binding.scroll.getScrollY();
        int index = olderView == null ? 0 : binding.messages.indexOfChild(olderView) + 1;
        String previousFirstAt = firstMessageAt;
        View previousFirstDivider = firstDivider;
        String last = null;
        View newFirstDivider = null;
        ChatData.Message newFirst = null;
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
            binding.messages.addView(serverRow(message), index++);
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
        if (message.clientMsgId != null) {
            serverClientIds.add(message.clientMsgId);
        }
        if (message.clientMsgId != null && ownRows.containsKey(message.clientMsgId)) {
            outbox.sent(message.clientMsgId);
            failedDrafts.remove(message.clientMsgId);
            setState(message.clientMsgId, ChatMessage.State.SENT);
            confirmContent(message.clientMsgId, message);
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
        binding.messages.addView(serverRow(message));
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
        Motion.bounce(binding.send);
        binding.input.setText("");
        queueDraft(ChatDraft.text(text));
    }

    /** 本地先上屏一个“发送中”的气泡，再排进发送队列。 */
    private void queueDraft(ChatDraft draft) {
        if (conversationId <= 0 || loading) {
            return;
        }
        String clientMsgId = UUID.randomUUID().toString().toLowerCase(Locale.ROOT);
        removeEmpty();
        String now = nowIso();
        if (TimeText.needsDivider(lastMessageAt, now)) {
            binding.messages.addView(timeView(TimeText.divider(this, now)));
        }
        lastMessageAt = now;
        binding.messages.addView(bubbleRow(true, draftContent(clientMsgId, draft), clientMsgId, ChatMessage.State.SENDING));
        scrollToEnd();
        if (outbox.add(clientMsgId, draft)) {
            pump();
        }
    }

    /** 逐条处理队列：需要附件的先上传，再 POST 消息；一条结束（成功或失败）后再处理下一条。 */
    private void pump() {
        String clientMsgId = outbox.next();
        if (clientMsgId == null) {
            return;
        }
        ChatDraft draft = outbox.item(clientMsgId);
        setState(clientMsgId, ChatMessage.State.SENDING);
        if (draft.needsUpload()) {
            upload(clientMsgId, draft);
        } else {
            deliver(clientMsgId, draft);
        }
    }

    private void upload(String clientMsgId, ChatDraft draft) {
        TextView status = ownStates.get(clientMsgId);
        if (status != null) {
            status.setText(R.string.chat_uploading);
        }
        if (ChatData.FILE.equals(draft.kind)) {
            RequestBody body = ChatAttachments.streaming(getContentResolver(), draft.uri, draft.mime, draft.size);
            var call = ApiClient.authenticated(this).uploadChatFile(
                    MultipartBody.Part.createFormData("file", draft.name, body));
            uploadCall = call;
            call.enqueue(new ApiCallback<ChatData.FileUploaded>(this, (ChatData.FileUploaded value) -> {
                draft.uploadedId = value.fileId;
                chatFiles.save(Session.userId(this), value.fileId, draft.uri);
                deliver(clientMsgId, draft);
            }, error -> fail(clientMsgId, error), () -> { }));
            return;
        }
        worker.execute(() -> {
            byte[] jpeg;
            try {
                jpeg = ImageCompressor.compress(getApplicationContext(), draft.uri).jpeg;
            } catch (Exception exception) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        fail(clientMsgId, getString(R.string.chat_image_failed));
                    }
                });
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                var call = ApiClient.authenticated(this).upload(MultipartBody.Part.createFormData("file", "chat.jpg",
                        RequestBody.create(jpeg, MediaType.parse("image/jpeg"))));
                uploadCall = call;
                call.enqueue(new ApiCallback<ItemData.Uploaded>(this, (ItemData.Uploaded value) -> {
                    draft.uploadedId = value.imageId;
                    deliver(clientMsgId, draft);
                }, error -> fail(clientMsgId, error), () -> { }));
            });
        });
    }

    private void fail(String clientMsgId, String error) {
        outbox.failed(clientMsgId);
        failedDrafts.add(clientMsgId);
        setState(clientMsgId, ChatMessage.State.FAILED);
        Toast.makeText(this, getString(R.string.chat_send_failed, error), Toast.LENGTH_LONG).show();
        pump();
    }

    private void deliver(String clientMsgId, ChatDraft draft) {
        TextView status = ownStates.get(clientMsgId);
        if (status != null) {
            status.setText(R.string.chat_sending);
        }
        var send = ApiClient.authenticated(this).sendMessage(conversationId, draft.body(clientMsgId));
        sendCall = send;
        send.enqueue(new ApiCallback<ChatData.Message>(this, (ChatData.Message message) -> {
            outbox.sent(clientMsgId);
            failedDrafts.remove(clientMsgId);
            setState(clientMsgId, ChatMessage.State.SENT);
            confirmContent(clientMsgId, message);
            if (message != null && message.id > 0) {
                shown.add(message.id);
                if (message.createdAt != null) {
                    lastMessageAt = message.createdAt;
                }
            }
            pump();
        }, error -> fail(clientMsgId, error), () -> { }));
    }

    private void retry(String clientMsgId) {
        if (!outbox.isPending(clientMsgId)) {
            return;
        }
        boolean start = outbox.retry(clientMsgId);
        failedDrafts.remove(clientMsgId);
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
        status.setOnClickListener(state == ChatMessage.State.FAILED ? v -> retry(clientMsgId) : null);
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
        menu.getMenu().add(0, 4, 3, R.string.chat_menu_quick);
        menu.setOnMenuItemClickListener(entry -> {
            if (entry.getItemId() == 1) {
                startActivity(ItemDetailActivity.intent(this, itemId));
            } else if (entry.getItemId() == 2) {
                startActivity(OrderDetailActivity.intent(this, orderId));
            } else if (entry.getItemId() == 4) {
                showQuickPhrases();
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
        PopupMenu menu = new PopupMenu(this, binding.menu);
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

    /** 加号面板：相册、拍摄、发送位置、发送文件。 */
    private void showAttachSheet() {
        if (conversationId <= 0 || loading) {
            return;
        }
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        SheetChatAttachBinding view = SheetChatAttachBinding.inflate(getLayoutInflater());
        view.attachAlbum.setOnClickListener(v -> {
            sheet.dismiss();
            albumLauncher.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
        });
        view.attachCamera.setOnClickListener(v -> {
            sheet.dismiss();
            takePhoto();
        });
        view.attachLocation.setOnClickListener(v -> {
            sheet.dismiss();
            locationLauncher.launch(PickupActivity.share(this));
        });
        view.attachFile.setOnClickListener(v -> {
            sheet.dismiss();
            fileLauncher.launch(new String[]{"*/*"});
        });
        sheet.setContentView(view.getRoot());
        sheet.show();
    }

    /** 拍照写到 cache/chat-camera，通过 FileProvider 交给相机应用；不需要相机权限。 */
    private void takePhoto() {
        File dir = new File(getCacheDir(), "chat-camera");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Toast.makeText(this, R.string.chat_camera_unavailable, Toast.LENGTH_LONG).show();
            return;
        }
        File photo = new File(dir, "IMG_" + System.currentTimeMillis() + ".jpg");
        cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".chatfiles", photo);
        try {
            cameraLauncher.launch(cameraUri);
        } catch (ActivityNotFoundException exception) {
            cameraUri = null;
            Toast.makeText(this, R.string.chat_camera_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private void onFilePicked(Uri uri) {
        if (uri == null) {
            return;
        }
        ChatAttachments.FileInfo info = ChatAttachments.query(getContentResolver(), uri);
        if (info.size > ChatAttachments.MAX_FILE_BYTES) {
            Toast.makeText(this, R.string.chat_file_too_large, Toast.LENGTH_LONG).show();
            return;
        }
        if (info.size == 0) {
            Toast.makeText(this, R.string.chat_file_unreadable, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            // 长期保留读取授权，重启应用后发送方仍能直接打开原文件
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // 个别文件提供方不支持长期授权，授权失效后再按未下载处理
        }
        queueDraft(ChatDraft.file(uri, info));
    }

    /** 服务端消息的整行：按发送者决定左右，按类型生成气泡。 */
    private View serverRow(ChatData.Message message) {
        boolean mine = message.senderId == Session.userId(this);
        return bubbleRow(mine, messageContent(message, mine), null, ChatMessage.State.SENT);
    }

    private View messageContent(ChatData.Message message, boolean mine) {
        ChatData.Attachment attachment = message.attachment;
        if (attachment != null) {
            switch (message.kind()) {
                case ChatData.IMAGE:
                    if (attachment.url != null) {
                        return imageBubble(FileUrls.resolve(BuildConfig.SERVER_BASE_URL, attachment.url));
                    }
                    break;
                case ChatData.FILE:
                    if (attachment.url != null) {
                        return remoteFileBubble(attachment, mine);
                    }
                    break;
                case ChatData.LOCATION:
                    if (attachment.lat != null && attachment.lng != null) {
                        return locationBubble(attachment.label, attachment.lat, attachment.lng, mine);
                    }
                    break;
                default:
                    break;
            }
        }
        return textBubble(message.content == null ? "" : message.content, mine);
    }

    private View draftContent(String clientMsgId, ChatDraft draft) {
        switch (draft.kind) {
            case ChatData.IMAGE: return imageBubble(draft.uri);
            case ChatData.FILE:
                View card = fileBubble(draft.name, ChatAttachments.sizeText(draft.size), true);
                card.setOnClickListener(v -> {
                    View row = ownRows.get(clientMsgId);
                    if (row != null && row.isClickable()) {
                        retry(clientMsgId);
                    } else {
                        ChatAttachments.open(this, draft.uri, draft.name, draft.mime);
                    }
                });
                return card;
            case ChatData.LOCATION: return locationBubble(draft.text, draft.lat, draft.lng, true);
            default: return textBubble(draft.text, true);
        }
    }

    /**
     * 本地先上屏的文件气泡打开的是本机原文件；服务端确认后换成带下载地址的气泡，原文件被删后仍能重新下载。
     * 图片、位置、文字的本地气泡与服务端一致，无需替换。
     */
    private void confirmContent(String clientMsgId, ChatData.Message message) {
        View row = ownRows.get(clientMsgId);
        if (!(row instanceof LinearLayout) || message == null || message.attachment == null
                || !ChatData.FILE.equals(message.kind()) || message.attachment.url == null) {
            return;
        }
        LinearLayout line = (LinearLayout) row;
        int index = line.getChildCount() - 1;
        if (index < 0 || Boolean.TRUE.equals(line.getChildAt(index).getTag(R.id.chat_file_confirmed))) {
            return;
        }
        line.removeViewAt(index);
        View content = messageContent(message, true);
        content.setTag(R.id.chat_file_confirmed, Boolean.TRUE);
        line.addView(content, index);
    }

    /** pendingId 非空表示本地先上屏的本方消息，记下来以便回执、补拉时只改状态。 */
    private View bubbleRow(boolean mine, View content, String pendingId, ChatMessage.State state) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        TextView status = null;
        if (mine) {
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
        row.addView(content);
        if (pendingId != null) {
            ownRows.put(pendingId, row);
            if (status != null) {
                ownStates.put(pendingId, status);
            }
            setState(pendingId, state);
        }
        return row;
    }

    private int bubbleMaxWidth() {
        return Math.round(getResources().getDisplayMetrics().widthPixels * 0.68f);
    }

    private TextView textBubble(String value, boolean mine) {
        TextView text = new TextView(this, null, 0, R.style.T);
        text.setText(value);
        text.setTextSize(14.5f);
        text.setLineSpacing(0, 1.3f);
        text.setTextIsSelectable(true);
        text.setMaxWidth(bubbleMaxWidth());
        text.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        text.setBackgroundResource(mine ? R.drawable.bg_bubble_me : R.drawable.bg_bubble_you);
        text.setTextColor(ContextCompat.getColor(this, mine ? R.color.surface : R.color.ink));
        return text;
    }

    /** 图片气泡：圆角、宽 180dp、高不超过 260dp 按比例缩放，点击全屏查看。model 为网络地址或本地 Uri。 */
    private View imageBubble(Object model) {
        ShapeableImageView image = new ShapeableImageView(this);
        image.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(Ui.dp(this, 14)).build());
        image.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 180), LinearLayout.LayoutParams.WRAP_CONTENT));
        image.setAdjustViewBounds(true);
        image.setMaxHeight(Ui.dp(this, 260));
        image.setMinimumHeight(Ui.dp(this, 90));
        // 不能用 CENTER_CROP：图片到达前视图按最小高度测量，Glide 会按那个比例裁掉大半张图
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundResource(R.drawable.bg_thumb_ring);
        image.setContentDescription(getString(R.string.chat_image_cd));
        Glide.with(this).load(model).fitCenter().error(Ui.category("OTHER").illustration).into(image);
        image.setOnClickListener(v -> ImageViewerActivity.open(this, model));
        return image;
    }

    /**
     * 已送达的文件：本机已有（自己发出的原文件，或下载过）就直接打开，否则点击下载，下完变成可打开。
     * 打开前先确认文件还在，被移动或删除时重新下载。
     */
    private View remoteFileBubble(ChatData.Attachment file, boolean mine) {
        String size = ChatAttachments.sizeText(file.size == null ? -1 : file.size);
        View card = fileBubble(file.name, "", mine);
        TextView meta = card.findViewById(R.id.chat_file_meta_view);
        Runnable refresh = () -> meta.setText(getString(downloading.contains(file.fileId) ? R.string.chat_file_meta_downloading
                : chatFiles.find(Session.userId(this), file.fileId) == null ? R.string.chat_file_meta
                : R.string.chat_file_meta_open, size));
        refresh.run();
        card.setOnClickListener(v -> {
            if (downloading.contains(file.fileId)) {
                return;
            }
            Uri local = chatFiles.find(Session.userId(this), file.fileId);
            if (local == null) {
                download(file, refresh);
                return;
            }
            fileChecks.execute(() -> {
                boolean readable = ChatAttachments.readable(getApplicationContext(), local);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (readable) {
                        ChatAttachments.open(this, local, file.name, file.mime);
                        return;
                    }
                    chatFiles.remove(Session.userId(this), file.fileId);
                    Toast.makeText(this, R.string.chat_file_local_missing, Toast.LENGTH_SHORT).show();
                    download(file, refresh);
                });
            });
        });
        return card;
    }

    private void download(ChatData.Attachment file, Runnable refresh) {
        if (!downloading.add(file.fileId)) {
            return;
        }
        refresh.run();
        ChatAttachments.download(this, file.fileId, FileUrls.resolve(BuildConfig.SERVER_BASE_URL, file.url),
                file.name, file.mime, () -> {
                    downloading.remove(file.fileId);
                    refresh.run();
                });
    }

    /** 文件气泡外观：图标 + 文件名 + 说明（大小与可执行的操作），点击行为由调用方设置。 */
    private View fileBubble(String name, String note, boolean mine) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        card.setBackgroundResource(mine ? R.drawable.bg_bubble_me : R.drawable.bg_bubble_you);
        card.setLayoutParams(new LinearLayout.LayoutParams(Math.min(bubbleMaxWidth(), Ui.dp(this, 240)),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_file);
        icon.setBackgroundResource(R.drawable.bg_circle_white);
        if (!mine) {
            // 对方的气泡是白底，图标圆底换成浅橄榄色才看得出来
            icon.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.olive_soft)));
        }
        icon.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(Ui.dp(this, 10));
        int color = ContextCompat.getColor(this, mine ? R.color.surface : R.color.ink);
        TextView title = new TextView(this, null, 0, R.style.T);
        title.setText(name == null ? "" : name);
        title.setTextSize(14);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        title.setTextColor(color);
        TextView meta = new TextView(this, null, 0, R.style.T_Sub);
        meta.setId(R.id.chat_file_meta_view);
        meta.setText(note);
        meta.setTextSize(11.5f);
        meta.setTextColor(color);
        meta.setAlpha(0.8f);
        texts.addView(title);
        texts.addView(meta);
        card.addView(texts, textParams);
        return card;
    }

    /** 位置气泡：图钉 + 名称 + 坐标，点击用高德步行导航（未装高德时打开网页版）。 */
    private View locationBubble(String label, double lat, double lng, boolean mine) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        card.setBackgroundResource(mine ? R.drawable.bg_bubble_me : R.drawable.bg_bubble_you);
        card.setLayoutParams(new LinearLayout.LayoutParams(Math.min(bubbleMaxWidth(), Ui.dp(this, 240)),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_pin);
        icon.setBackgroundResource(R.drawable.bg_circle_white);
        if (!mine) {
            // 对方的气泡是白底，图标圆底换成浅橄榄色才看得出来
            icon.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.olive_soft)));
        }
        icon.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(Ui.dp(this, 10));
        int color = ContextCompat.getColor(this, mine ? R.color.surface : R.color.ink);
        TextView title = new TextView(this, null, 0, R.style.T);
        title.setText(label == null || label.isEmpty() ? getString(R.string.pickup_share_default) : label);
        title.setTextSize(14);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTextColor(color);
        TextView meta = new TextView(this, null, 0, R.style.T_Sub);
        meta.setText(String.format(Locale.ROOT, "%.5f, %.5f · %s", lat, lng, getString(R.string.chat_location_hint)));
        meta.setTextSize(11.5f);
        meta.setTextColor(color);
        meta.setAlpha(0.8f);
        texts.addView(title);
        texts.addView(meta);
        card.addView(texts, textParams);
        card.setOnClickListener(v -> MapNavigator.walkTo(this, lat, lng, label));
        return card;
    }

    /** 点对方的名字或头像看对方主页。 */
    private void openPeerProfile() {
        com.linlijiewu.app.ui.profile.UserProfileActivity.open(this, peerId, peerName, peerAvatar);
    }

    private TextView avatarView() {
        TextView avatar = new TextView(this, null, 0, R.style.Avatar);
        avatar.setTextSize(13);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
        params.setMarginEnd(Ui.dp(this, 8));
        avatar.setLayoutParams(params);
        Avatars.bind(avatar, peerName, peerAvatar);
        avatar.setOnClickListener(v -> openPeerProfile());
        avatar.setContentDescription(getString(R.string.user_profile_open_cd, peerName));
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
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
        stickToEndUntil = SystemClock.uptimeMillis() + 2000;
        binding.scroll.post(() -> binding.scroll.smoothScrollTo(0, binding.messages.getHeight()));
    }

    /**
     * 图片气泡异步加载完成后会撑高列表：如果原本停在底部（或刚触发滚到底部、平滑滚动还没结束），
     * 就继续贴底，避免打开会话或收到图片后最新一条被挤到屏幕外；用户在看历史时不打扰。
     */
    private void keepAtEnd(View view, int left, int top, int right, int bottom,
                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
        int oldHeight = oldBottom - oldTop;
        int newHeight = bottom - top;
        if (oldHeight <= 0 || newHeight <= oldHeight) {
            return;
        }
        boolean wasAtEnd = binding.scroll.getScrollY() + binding.scroll.getHeight() >= oldHeight - Ui.dp(this, 48);
        if (wasAtEnd || SystemClock.uptimeMillis() < stickToEndUntil) {
            binding.scroll.post(() -> binding.scroll.scrollTo(0, newHeight));
        }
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
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (cameraUri != null) {
            outState.putString(STATE_CAMERA, cameraUri.toString());
        }
        writePending(outState);
    }

    /** 把当前未送达（发送中、失败待重试）的消息写入页面状态：旋转屏幕或进程被回收后重建时恢复。 */
    private void writePending(Bundle outState) {
        List<Parcelable> items = new ArrayList<>();
        for (PendingDraft pending : unsentDrafts()) {
            ChatDraft draft = pending.draft;
            Bundle item = new Bundle();
            item.putString("id", pending.clientMsgId);
            item.putString("kind", draft.kind);
            item.putString("text", draft.text);
            if (draft.uri != null) {
                item.putString("uri", draft.uri.toString());
            }
            item.putString("name", draft.name);
            item.putLong("size", draft.size);
            item.putString("mime", draft.mime);
            item.putDouble("lat", draft.lat);
            item.putDouble("lng", draft.lng);
            item.putString("uploaded", draft.uploadedId);
            item.putBoolean("failed", pending.failed);
            items.add(item);
        }
        if (!items.isEmpty()) {
            outState.putParcelableArray(STATE_PENDING, items.toArray(new Parcelable[0]));
        }
    }

    /** 读取页面状态里的未送达消息，等历史加载完成后再上屏，避免与历史里的同一条消息重复。 */
    private void readPending(Bundle state) {
        Parcelable[] items = state.getParcelableArray(STATE_PENDING);
        if (items == null) {
            return;
        }
        for (Parcelable parcel : items) {
            if (!(parcel instanceof Bundle)) {
                continue;
            }
            Bundle item = (Bundle) parcel;
            String id = item.getString("id");
            String kind = item.getString("kind");
            if (id == null || kind == null) {
                continue;
            }
            String text = item.getString("text");
            String uriText = item.getString("uri");
            Uri uri = uriText == null ? null : Uri.parse(uriText);
            ChatDraft draft;
            switch (kind) {
                case ChatData.IMAGE:
                    draft = ChatDraft.image(uri);
                    break;
                case ChatData.FILE:
                    draft = ChatDraft.file(uri, new ChatAttachments.FileInfo(
                            item.getString("name"), item.getLong("size", -1), item.getString("mime")));
                    break;
                case ChatData.LOCATION:
                    draft = ChatDraft.location(item.getDouble("lat"), item.getDouble("lng"), text);
                    break;
                default:
                    draft = ChatDraft.text(text == null ? "" : text);
                    break;
            }
            draft.uploadedId = item.getString("uploaded");
            restoredDrafts.add(new PendingDraft(id, draft, item.getBoolean("failed", false)));
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        fileChecks.shutdownNow();
        if (breathing != null) {
            breathing.cancel();
        }
        for (Call<?> call : new Call<?>[]{historyCall, olderCall, pollCall, sendCall, openCall, borrowCall, uploadCall}) {
            if (call != null) {
                call.cancel();
            }
        }
        super.onDestroy();
    }
}
