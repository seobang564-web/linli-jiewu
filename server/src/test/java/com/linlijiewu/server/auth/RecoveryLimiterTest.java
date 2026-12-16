package com.linlijiewu.server.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import com.linlijiewu.server.common.BusinessException;

class RecoveryLimiterTest {
    private static final long WINDOW = RecoveryLimiter.WINDOW_MINUTES * 60_000L;
    private long now = 1_000_000;
    private final RecoveryLimiter limiter = new RecoveryLimiter(() -> now);

    @Test void requestsAreLimitedPerIpAndRecoverAfterTheWindow() {
        for (int i = 0; i < RecoveryLimiter.MAX_REQUESTS; i++) { limiter.request("1.1.1.1"); }
        assertThatThrownBy(() -> limiter.request("1.1.1.1")).isInstanceOf(BusinessException.class);
        assertThatCode(() -> limiter.request("2.2.2.2")).doesNotThrowAnyException();
        now += WINDOW;
        assertThatCode(() -> limiter.request("1.1.1.1")).doesNotThrowAnyException();
    }

    @Test void failsLockOnlyTheSameIpAndAccount() {
        for (int left = RecoveryLimiter.MAX_FAILS - 1; left >= 0; left--) { assertThat(limiter.fail("1.1.1.1", 7)).isEqualTo(left); }
        assertThat(limiter.locked("1.1.1.1", 7)).isTrue();
        assertThat(limiter.locked("2.2.2.2", 7)).isFalse();
        assertThat(limiter.locked("1.1.1.1", 8)).isFalse();
        now += WINDOW;
        assertThat(limiter.locked("1.1.1.1", 7)).isFalse();
    }

    @Test void lockStartsWhenTheLastAttemptIsUsed() {
        limiter.fail("1.1.1.1", 7);
        now += WINDOW - 1;
        for (int i = 1; i < RecoveryLimiter.MAX_FAILS; i++) { limiter.fail("1.1.1.1", 7); }
        now += WINDOW - 1;
        assertThat(limiter.locked("1.1.1.1", 7)).isTrue();
        limiter.forget(7);
        assertThat(limiter.locked("1.1.1.1", 7)).isFalse();
    }
}
