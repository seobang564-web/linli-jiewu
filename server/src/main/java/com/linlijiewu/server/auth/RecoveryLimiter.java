package com.linlijiewu.server.auth;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import com.linlijiewu.server.common.BusinessException;

/**
 * 找回接口按来源 IP 限流。答错次数按“IP + 账号”计，别人在其他网络乱答不会直接锁住本人；
 * 账号另有一个更高的总上限，由 AuthService 写库，防止换 IP 猜答案。
 * 单机部署，计数放内存，重启清零。账号用 id 而不是用户名：MySQL 中用户名不分大小写，换写法会绕过计数。
 */
@Component
public class RecoveryLimiter {
    static final int MAX_REQUESTS = 30;
    static final int MAX_FAILS = 5;
    static final int WINDOW_MINUTES = 15;
    private static final long WINDOW_MS = WINDOW_MINUTES * 60_000L;
    private static final int PURGE_SIZE = 10_000;

    private record Source(String ip, long userId) { }
    private static final class Window { int count; long endsAt; }

    private final Map<String, Window> requests = new HashMap<>();
    private final Map<Source, Window> fails = new HashMap<>();
    private final LongSupplier clock;

    @Autowired
    public RecoveryLimiter() { this(System::currentTimeMillis); }
    RecoveryLimiter(LongSupplier clock) { this.clock = clock; }

    /** 查询密保问题和重置密码共用一个额度。 */
    public synchronized void request(String ip) {
        if (hit(requests, ip).count > MAX_REQUESTS) {
            throw new BusinessException(429, 42901, "操作过于频繁，请 " + WINDOW_MINUTES + " 分钟后再试");
        }
    }

    public synchronized boolean locked(String ip, long userId) {
        Window window = fails.get(new Source(ip, userId));
        return window != null && window.endsAt > clock.getAsLong() && window.count >= MAX_FAILS;
    }

    /** 记一次答错，返回剩余次数；用完时从现在起重新计 15 分钟。 */
    public synchronized int fail(String ip, long userId) {
        Window window = hit(fails, new Source(ip, userId));
        if (window.count >= MAX_FAILS) { window.endsAt = clock.getAsLong() + WINDOW_MS; }
        return Math.max(0, MAX_FAILS - window.count);
    }

    public synchronized void forget(long userId) { fails.keySet().removeIf(source -> source.userId == userId); }

    private <K> Window hit(Map<K, Window> windows, K key) {
        long now = clock.getAsLong();
        if (windows.size() >= PURGE_SIZE) { windows.values().removeIf(window -> window.endsAt <= now); }
        Window window = windows.computeIfAbsent(key, ignored -> new Window());
        if (window.endsAt <= now) { window.count = 0; window.endsAt = now + WINDOW_MS; }
        window.count++;
        return window;
    }
}
