package com.linlijiewu.app.ui.chat;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.linlijiewu.app.BuildConfig;
import com.linlijiewu.app.data.remote.ChatData;
import com.linlijiewu.app.ui.common.Session;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * 服务端推送通道：WebSocket 只用于接收推送，发送消息一律走 REST。
 * 断线按 1、2、4…最长 30 秒退避重连，连接/断开都会回调，让页面在断线期间改用轮询、重连后用 afterId 补拉。
 * conversationId 为 0 时接收本人全部会话的消息（首页角标、会话列表用），为负数时不接收消息、只要订单推送（订单详情页用），
 * 否则只回调该会话的消息。订单推送 BORROW_UPDATED 总是回调。
 * 所有回调和连接状态都只在主线程读写。
 */
public final class ChatPush {
    public interface Listener {
        /** 收到（当前会话或全部会话的）新消息。 */
        default void onMessage(ChatData.Message message) { }

        /** 订单状态变化：新申请、七种操作与系统超时取消都会推送给订单双方。 */
        default void onBorrowUpdated(ChatData.BorrowUpdate update) { }

        /** 连接（或重连）成功，调用方应补拉一次消息。 */
        default void onConnected(String reason) { }

        /** 连接断开或本次连接失败，正在退避重连；调用方应启用轮询兜底（可能重复回调）。 */
        default void onDisconnected() { }
    }

    /** 解析后的一帧推送；只有 MESSAGE 与 BORROW_UPDATED 两种，其余为 null。 */
    static final class Frame {
        final ChatData.Message message;
        final ChatData.BorrowUpdate borrow;

        private Frame(ChatData.Message message, ChatData.BorrowUpdate borrow) {
            this.message = message;
            this.borrow = borrow;
        }
    }

    private static final long HEARTBEAT_MS = 30_000L;
    private static final long MAX_BACKOFF_MS = 30_000L;
    private static final Gson GSON = new Gson();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final String url;
    private final long conversationId;
    private final OkHttpClient client;
    private WebSocket socket;
    private boolean stopped = true;
    private boolean connected;
    private long backoff = 1000L;

    public ChatPush(Context context, long conversationId, Listener listener) {
        this.conversationId = conversationId;
        this.listener = listener;
        this.url = endpoint(context);
        this.client = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .build();
    }

    /** 服务器是否具备推送条件：未登录或服务地址异常时直接放弃，不影响轮询。 */
    public static boolean available(Context context) {
        return endpoint(context) != null;
    }

    public boolean isConnected() {
        return connected;
    }

    public void start() {
        if (url == null || !stopped) {
            return;
        }
        stopped = false;
        backoff = 1000L;
        connect();
        main.postDelayed(heartbeat, HEARTBEAT_MS);
    }

    public void stop() {
        stopped = true;
        connected = false;
        main.removeCallbacksAndMessages(null);
        if (socket != null) {
            WebSocket closing = socket;
            socket = null;
            closing.close(1000, "page closed");
        }
    }

    private void connect() {
        if (stopped || url == null) {
            return;
        }
        socket = client.newWebSocket(new Request.Builder().url(url).build(), new WebSocketListener() {
            @Override public void onOpen(WebSocket webSocket, Response response) {
                main.post(() -> {
                    if (webSocket != socket || stopped) {
                        return;
                    }
                    backoff = 1000L;
                    connected = true;
                    listener.onConnected("open");
                });
            }

            @Override public void onMessage(WebSocket webSocket, String text) {
                Frame frame = parse(text);
                if (frame == null) {
                    return;
                }
                main.post(() -> {
                    if (webSocket != socket || stopped) {
                        return;
                    }
                    if (frame.message != null && accepts(conversationId, frame.message)) {
                        listener.onMessage(frame.message);
                    } else if (frame.borrow != null) {
                        listener.onBorrowUpdated(frame.borrow);
                    }
                });
            }

            @Override public void onFailure(WebSocket webSocket, Throwable error, Response response) {
                main.post(() -> lost(webSocket));
            }

            @Override public void onClosed(WebSocket webSocket, int code, String reason) {
                main.post(() -> lost(webSocket));
            }
        });
    }

    /** 只处理当前这条连接的断开；stop() 主动关闭或已被新连接替换的旧连接直接忽略。 */
    private void lost(WebSocket webSocket) {
        if (webSocket != socket || stopped) {
            return;
        }
        socket = null;
        connected = false;
        listener.onDisconnected();
        long delay = backoff;
        backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
        main.postDelayed(this::connect, delay);
    }

    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (stopped) {
                return;
            }
            if (socket != null) {
                socket.send("ping");
            }
            main.postDelayed(this, HEARTBEAT_MS);
        }
    };

    /** 0 表示接收全部会话；否则只接收指定会话的消息。 */
    static boolean accepts(long conversationId, ChatData.Message message) {
        return message != null && message.id > 0
                && (conversationId == 0 || message.conversationId == conversationId);
    }

    /** 推送帧：{"type":"MESSAGE","data":{消息对象}} 或 {"type":"BORROW_UPDATED","data":{"borrowId":5,"status":"ACCEPTED"}}。 */
    static Frame parse(String text) {
        try {
            JsonObject frame = GSON.fromJson(text, JsonObject.class);
            if (frame == null || !frame.has("type") || !frame.has("data") || !frame.get("data").isJsonObject()) {
                return null;
            }
            String type = frame.get("type").getAsString();
            if ("MESSAGE".equals(type)) {
                ChatData.Message message = GSON.fromJson(frame.get("data"), ChatData.Message.class);
                return message == null ? null : new Frame(message, null);
            }
            if ("BORROW_UPDATED".equals(type)) {
                ChatData.BorrowUpdate update = GSON.fromJson(frame.get("data"), ChatData.BorrowUpdate.class);
                return update == null || update.borrowId <= 0 ? null : new Frame(null, update);
            }
            return null;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    /**
     * ws://host:8080/ws?token=…；地址取自 server.baseUrl（去掉 /api/ 前缀），未登录返回 null。
     */
    private static String endpoint(Context context) {
        String token = Session.token(context);
        return token == null ? null : webSocketUrl(BuildConfig.SERVER_BASE_URL, token);
    }

    /**
     * OkHttp 的 HttpUrl 只接受 http/https，直接设 ws/wss 会抛 IllegalArgumentException，
     * 因此先用 http 拼好查询串再把 scheme 换掉。地址非法或缺少 token 时返回 null，页面走轮询兜底。
     */
    static String webSocketUrl(String baseUrl, String token) {
        if (baseUrl == null || token == null) {
            return null;
        }
        HttpUrl base = HttpUrl.parse(baseUrl);
        if (base == null) {
            return null;
        }
        String httpUrl = base.newBuilder()
                .encodedPath("/ws")
                .query(null)
                .addQueryParameter("token", token)
                .build()
                .toString();
        return (base.isHttps() ? "wss" : "ws") + httpUrl.substring(httpUrl.indexOf("://"));
    }
}
