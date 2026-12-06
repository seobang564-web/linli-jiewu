package com.linlijiewu.app.ui.chat;

import android.app.Activity;
import com.linlijiewu.app.data.remote.ApiCallback;
import com.linlijiewu.app.data.remote.ApiClient;
import com.linlijiewu.app.data.remote.ApiResponse;
import com.linlijiewu.app.data.remote.ChatData;
import retrofit2.Call;

/**
 * 消息 Tab 的未读汇总：服务端会话列表只给单条会话的 unread，没有总数接口，
 * 因此按 50 条一页累加。会话数通常很少，最多翻 {@link #MAX_PAGES} 页即可覆盖，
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
        if (active != null) {
            active.cancel();
            active = null;
        }
    }

    /** 重新统计。会先取消上一次统计，保证只有最新一轮结果会写角标。 */
    public void refresh(Activity activity, Listener listener) {
        cancel();
        load(activity, 1, sequence, 0, listener);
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
