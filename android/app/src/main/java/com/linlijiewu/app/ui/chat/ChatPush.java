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
 * 聊天推送通道：WebSocket 只用于接收服务端推送，发送消息一律走 REST。
 * 断线按 1、2、4…最长 30 秒退避重连，重连成功后回调一次，让页面用 afterId 补拉断线期间的消息；
 * 推送不可用时页面仍有 5 秒轮询兜底。
 */
final class ChatPush {
    interface Listener {
        /** 收到属于当前会话的新消息。 */
        void onMessage(ChatData.Message message);

        /** 连接（或重连）成功，调用方应补拉一次消息。 */
        void onConnected(String reason);
    }

    private static final long HEARTBEAT_MS = 30_000L;
    private static final long MAX_BACKOFF_MS = 30_000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Gson gson = new Gson();
    private final Listener listener;
    private final String url;
    private final long conversationId;
    private final OkHttpClient client;
    private WebSocket socket;
    private boolean stopped;
    private long backoff = 1000L;

    ChatPush(Context context, long conversationId, Listener listener) {
        this.conversationId = conversationId;
        this.listener = listener;
        this.url = endpoint(context);
        this.client = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .build();
    }

    /** 服务器是否具备推送条件：未登录或服务地址异常时直接放弃，不影响轮询。 */
    static boolean available(Context context) {
        return endpoint(context) != null;
    }

    void start() {
        if (url == null || socket != null) {
            return;
        }
        stopped = false;
        connect();
        main.postDelayed(heartbeat, HEARTBEAT_MS);
    }

    void stop() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
        if (socket != null) {
            socket.close(1000, "page closed");
            socket = null;
        }
    }

    private void connect() {
        if (stopped || url == null) {
            return;
        }
        socket = client.newWebSocket(new Request.Builder().url(url).build(), new WebSocketListener() {
            @Override public void onOpen(WebSocket webSocket, Response response) {
                backoff = 1000L;
                main.post(() -> listener.onConnected("open"));
            }

            @Override public void onMessage(WebSocket webSocket, String text) {
                ChatData.Message message = parse(text);
                if (message == null || message.conversationId != conversationId) {
                    return;
                }
                main.post(() -> listener.onMessage(message));
            }

            @Override public void onFailure(WebSocket webSocket, Throwable error, Response response) {
                socket = null;
                reconnect();
            }

            @Override public void onClosed(WebSocket webSocket, int code, String reason) {
                socket = null;
                reconnect();
            }
        });
    }

    private void reconnect() {
        if (stopped) {
            return;
        }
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

    /** 推送帧：{"type":"MESSAGE","data":{消息对象}}；其它类型（如 BORROW_UPDATED）忽略，由订单页自行刷新。 */
    private ChatData.Message parse(String text) {
        try {
            JsonObject frame = gson.fromJson(text, JsonObject.class);
            if (frame == null || !frame.has("type") || !"MESSAGE".equals(frame.get("type").getAsString())
                    || !frame.has("data") || !frame.get("data").isJsonObject()) {
                return null;
            }
            return gson.fromJson(frame.get("data"), ChatData.Message.class);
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
