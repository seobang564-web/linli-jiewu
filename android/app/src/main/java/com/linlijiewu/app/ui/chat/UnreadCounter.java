package com.linlijiewu.app.ui.chat;

import android.app.Activity;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.ApiResponse;
import com.linlijiewu.app.data.remote.ChatData;
import retrofit2.Call;

/**
 * 消息 Tab 的未读汇总：优先调用 v0.5 的 GET /conversations/unread 一次取总数；
 * 服务端未升级（404）或请求失败时，退回按会话列表 50 条一页累加，最多翻 {@link #MAX_PAGES} 页，
 * 翻不够时按已取到的数字显示，不为了一个角标把首页拖慢。
 */
public final class UnreadCounter {
    private static final int PAGE_SIZE = 50;
    private static final int MAX_PAGES = 4;

    /** 取到结果（含失败兜底）后回传；0 表示没有未读。 */
    public interface Listener {
        void onUnread(int total);
    }

    private Call<ApiResponse<ChatData.Page>> active;
    private Call<ApiResponse<ChatData.Unread>> summary;
    private int sequence;

    /** 角标文案：0 不显示，超过 99 收敛为 99+。 */
    public static String text(int unread) {
        if (unread <= 0) {
            return "";
        }
        return unread > 99 ? "99+" : Integer.toString(unread);
    }

    /** 取消进行中的请求；离开页面时调用，避免回调打到已销毁的 Activity。 */
    public void cancel() {
        sequence++;
        if (summary != null) {
            summary.cancel();
            summary = null;
        }
        if (active != null) {
            active.cancel();
            active = null;
        }
    }

    /** 重新统计。会先取消上一次统计，保证只有最新一轮结果会写角标。 */
    public void refresh(Activity activity, Listener listener) {
        cancel();
        int query = sequence;
        var call = ApiClient.authenticated(activity).unreadTotal();
        summary = call;
        call.enqueue(new ApiCallback<ChatData.Unread>(activity, data -> {
            if (query == sequence) {
                listener.onUnread(Math.max(0, data.unread));
            }
        }, message -> {
            if (query == sequence) {
                load(activity, 1, query, 0, listener);
            }
        }, () -> { }));
    }

    private void load(Activity activity, int page, int query, int sum, Listener listener) {
        var call = ApiClient.authenticated(activity).conversations(page, PAGE_SIZE);
        active = call;
        call.enqueue(new ApiCallback<ChatData.Page>(activity, data -> {
            if (query != sequence) {
                return;
            }
            int total = sum;
            if (data.list != null) {
                for (ChatData.Conversation conversation : data.list) {
                    total += Math.max(0, conversation.unread);
                }
            }
            long pages = (data.total + PAGE_SIZE - 1) / PAGE_SIZE;
            if (page < Math.min(pages, MAX_PAGES)) {
                load(activity, page + 1, query, total, listener);
            } else {
                listener.onUnread(total);
            }
        }, message -> {
            if (query == sequence) {
                listener.onUnread(sum);
            }
        }, () -> { }));
    }
}
