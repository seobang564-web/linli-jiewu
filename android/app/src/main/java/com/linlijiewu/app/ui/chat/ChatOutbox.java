package com.linlijiewu.app.ui.chat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * 聊天页的发送队列：连续发送的消息（文字、图片、文件、位置）按输入顺序逐条上传并 POST，同一时刻只有一条在途，
 * 保证服务端 id 顺序与屏幕顺序一致；失败的消息保留草稿与 clientMsgId，重试时重新排队（服务端按 clientMsgId 幂等）。
 * 纯 Java，不依赖 Android，便于单元测试。
 */
final class ChatOutbox<T> {
    private final Map<String, T> items = new LinkedHashMap<>();
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private String inFlight;

    /** 新消息入队，返回是否需要立即调用 {@link #next()} 发送。 */
    boolean add(String clientMsgId, T item) {
        items.put(clientMsgId, item);
        queue.addLast(clientMsgId);
        return inFlight == null;
    }

    /** 失败消息重新排队；已在队列或在途中的忽略。 */
    boolean retry(String clientMsgId) {
        if (!items.containsKey(clientMsgId) || clientMsgId.equals(inFlight) || queue.contains(clientMsgId)) {
            return false;
        }
        queue.addLast(clientMsgId);
        return inFlight == null;
    }

    /** 取下一条待发送的 clientMsgId；已有在途或队列为空时返回 null。 */
    String next() {
        if (inFlight != null || queue.isEmpty()) {
            return null;
        }
        inFlight = queue.pollFirst();
        return inFlight;
    }

    T item(String clientMsgId) {
        return items.get(clientMsgId);
    }

    /** 服务端确认：不再需要保留草稿。 */
    void sent(String clientMsgId) {
        items.remove(clientMsgId);
        if (clientMsgId.equals(inFlight)) {
            inFlight = null;
        }
    }

    /** 发送失败：保留草稿等待用户点击重试。 */
    void failed(String clientMsgId) {
        if (clientMsgId.equals(inFlight)) {
            inFlight = null;
        }
    }

    boolean isPending(String clientMsgId) {
        return items.containsKey(clientMsgId);
    }

    /** 当前未送达（含在途与失败）消息的编号，按首次入队顺序，用于页面重建时保存草稿。 */
    List<String> ids() {
        return new ArrayList<>(items.keySet());
    }

    /**
     * 保存页面状态时要带上的全部未送达消息。重新加载历史时队列已清空、消息暂存在 waiting 里，只看队列会漏掉；
     * 两处都有的以队列中的最新状态为准，顺序为先暂存、后队列。
     */
    <P> List<P> unsent(Map<String, P> waiting, BiFunction<String, T, P> convert) {
        Map<String, P> all = new LinkedHashMap<>(waiting);
        items.forEach((id, item) -> all.put(id, convert.apply(id, item)));
        return new ArrayList<>(all.values());
    }

    /**
     * 恢复一条此前失败的消息：只保留草稿用于点击重试，不放入发送队列，避免页面重建后自动重复发送。
     * 已在队列或已确认的编号忽略，返回是否恢复。
     */
    boolean restoreFailed(String clientMsgId, T item) {
        if (items.containsKey(clientMsgId)) {
            return false;
        }
        items.put(clientMsgId, item);
        return true;
    }

    void clear() {
        items.clear();
        queue.clear();
        inFlight = null;
    }
}
