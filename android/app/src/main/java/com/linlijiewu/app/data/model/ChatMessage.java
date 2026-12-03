package com.linlijiewu.app.data.model;

import com.linlijiewu.app.data.remote.ChatData;

/** 聊天页的一条消息：本方/对方气泡、时间分隔与系统事件共用同一模型。 */
public final class ChatMessage {
    public enum Type { MINE, PEER, TIME, EVENT }

    /** 仅本方消息有发送状态：发送中、已确认、失败可重试。 */
    public enum State { SENT, SENDING, FAILED }

    public final long id;
    public final Type type;
    public final State state;
    public final String text;
    public final String clientMsgId;
    public final String createdAt;

    private ChatMessage(long id, Type type, State state, String text, String clientMsgId, String createdAt) {
        this.id = id;
        this.type = type;
        this.state = state;
        this.text = text;
        this.clientMsgId = clientMsgId;
        this.createdAt = createdAt;
    }

    /** 服务端返回的消息按发送者判断气泡方向。 */
    public static ChatMessage of(ChatData.Message message, long me) {
        return new ChatMessage(message.id, message.senderId == me ? Type.MINE : Type.PEER, State.SENT,
                message.content == null ? "" : message.content, message.clientMsgId, message.createdAt);
    }

    /** 本地先上屏的气泡，服务端确认后由同 clientMsgId 的消息替换。 */
    public static ChatMessage pending(String text, String clientMsgId) {
        return new ChatMessage(0, Type.MINE, State.SENDING, text, clientMsgId, null);
    }

    public static ChatMessage failed(String text, String clientMsgId) {
        return new ChatMessage(0, Type.MINE, State.FAILED, text, clientMsgId, null);
    }

    public static ChatMessage time(String text) {
        return new ChatMessage(0, Type.TIME, State.SENT, text, null, null);
    }

    public static ChatMessage event(String text) {
        return new ChatMessage(0, Type.EVENT, State.SENT, text, null, null);
    }

    public ChatMessage withState(State value) {
        return new ChatMessage(id, type, value, text, clientMsgId, createdAt);
    }
}
