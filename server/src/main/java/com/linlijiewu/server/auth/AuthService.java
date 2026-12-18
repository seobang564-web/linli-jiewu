package com.linlijiewu.server.auth;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.linlijiewu.server.common.BusinessException;
import com.linlijiewu.server.image.ImageService;

@Service
public class AuthService {
    /** 单个账号 15 分钟内的答错总上限，不分来源；单个 IP 的上限更低，见 RecoveryLimiter。 */
    private static final int MAX_ACCOUNT_FAILS = 15;
    private final UserMapper users;
    private final JwtService jwt;
    private final ImageService images;
    private final RecoveryLimiter limiter;
    private final ApplicationEventPublisher events;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private final String dummyHash = passwords.encode("unmatchable-placeholder-password");

    public AuthService(UserMapper users, JwtService jwt, ImageService images, RecoveryLimiter limiter,
                       ApplicationEventPublisher events) {
        this.users = users; this.jwt = jwt; this.images = images; this.limiter = limiter; this.events = events;
    }

    @Transactional
    public AuthModels.Token register(AuthModels.Register request) {
        checkPasswordBytes(request.password());
        UserRow user = new UserRow();
        user.username = request.username();
        user.passwordHash = passwords.encode(request.password());
        user.nickname = request.nickname().trim();
        if (user.nickname.isEmpty()) { throw BusinessException.badRequest("昵称不能为空"); }
        user.contact = trimContact(request.contact());
        boolean hasQuestion = !blank(request.securityQuestion());
        if (hasQuestion != !blank(request.securityAnswer())) { throw BusinessException.badRequest("密保问题和答案需要同时填写"); }
        if (hasQuestion) {
            user.securityQuestion = request.securityQuestion().strip();
            user.securityAnswerHash = passwords.encode(answer(request.securityAnswer()));
        }
        try { users.insert(user); }
        catch (DuplicateKeyException exception) {
            throw new BusinessException(409, 40902, "用户名已存在");
        }
        return token(user);
    }

    public AuthModels.Token login(AuthModels.Login request) {
        UserRow user = users.findByUsername(request.username());
        boolean match = request.password().getBytes(StandardCharsets.UTF_8).length <= 72
                && passwords.matches(request.password(), user == null ? dummyHash : user.passwordHash);
        if (user == null || !match) { throw new BusinessException(401, 40101, "用户名或密码不正确"); }
        return token(user);
    }

    public AuthModels.Me me(long id) {
        UserRow user = users.findById(id);
        if (user == null) { throw BusinessException.unauthorized(); }
        return new AuthModels.Me(user.id, user.username, user.nickname, user.contact, user.avatarUrl, user.bio,
                user.securityQuestion);
    }

    public AuthModels.PublicProfile profile(long id) {
        UserRow user = users.findById(id);
        if (user == null) { throw BusinessException.notFound(); }
        return new AuthModels.PublicProfile(user.id, user.nickname, user.avatarUrl, user.bio,
                user.createdAt.atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime());
    }

    @Transactional
    public AuthModels.Me update(long id, AuthModels.Profile request) {
        UserRow user = users.findById(id);
        if (user == null) { throw BusinessException.unauthorized(); }
        user.nickname = request.nickname().trim();
        if (user.nickname.isEmpty()) { throw BusinessException.badRequest("昵称不能为空"); }
        user.contact = trimContact(request.contact());
        if (request.bio() != null) { user.bio = request.bio().strip(); }
        if (request.avatarImageId() != null) {
            user.avatarUrl = request.avatarImageId().isEmpty() ? null : images.resolveOwned(request.avatarImageId(), id);
        }
        users.update(user);
        return me(id);
    }

    /** 设置或更换密保要再验证一次当前密码，防止拿到已登录手机的人借此接管账号。 */
    @Transactional
    public AuthModels.Me updateSecurity(long id, AuthModels.Security request) {
        checkPasswordBytes(request.password());
        UserRow user = users.findById(id);
        if (user == null) { throw BusinessException.unauthorized(); }
        // 不用 401：客户端收到 401 会清除登录态
        if (!passwords.matches(request.password(), user.passwordHash)) { throw BusinessException.badRequest("当前密码不正确"); }
        users.updateSecurity(id, request.question().strip(), passwords.encode(answer(request.answer())));
        limiter.forget(id);
        return me(id);
    }

    public AuthModels.RecoveryQuestion recoveryQuestion(String username, String ip) {
        limiter.request(ip);
        UserRow user = users.findByUsername(username);
        if (user == null || user.securityQuestion == null) { throw notRecoverable(); }
        return new AuthModels.RecoveryQuestion(user.username, user.securityQuestion);
    }

    /**
     * 密保答对后重置密码并直接登录，其他设备上的旧登录随即失效。账号行锁下核对并累计答错次数，并发猜答案也绕不过上限；
     * 抛出业务异常时不回滚，否则失败次数会一起被撤销。
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public AuthModels.Token resetPassword(AuthModels.RecoveryReset request, String ip) {
        limiter.request(ip);
        checkPasswordBytes(request.newPassword());
        String answer = answer(request.answer());
        UserRow user = users.lockByUsername(request.username());
        if (user == null || user.securityAnswerHash == null) { throw notRecoverable(); }
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withNano(0);
        boolean counting = user.recoveryWindowUntil != null && user.recoveryWindowUntil.isAfter(now);
        int fails = counting ? user.recoveryFails : 0;
        if (fails >= MAX_ACCOUNT_FAILS || limiter.locked(ip, user.id)) { throw recoveryLocked(); }
        if (!passwords.matches(answer, user.securityAnswerHash)) {
            fails++;
            boolean full = fails >= MAX_ACCOUNT_FAILS;
            users.recoveryFailed(user.id, fails, counting && !full ? user.recoveryWindowUntil
                    : now.plusMinutes(RecoveryLimiter.WINDOW_MINUTES));
            int left = Math.min(limiter.fail(ip, user.id), MAX_ACCOUNT_FAILS - fails);
            if (left <= 0) { throw recoveryLocked(); }
            throw BusinessException.badRequest("密保答案不正确，还可尝试 " + left + " 次");
        }
        users.resetPassword(user.id, passwords.encode(request.newPassword()));
        user.tokenVersion++;
        limiter.forget(user.id);
        events.publishEvent(new SessionsRevoked(user.id));
        return token(user);
    }

    private static BusinessException notRecoverable() {
        return new BusinessException(404, 40401, "无法找回：用户名不存在，或该账号没有设置密保问题");
    }

    private static BusinessException recoveryLocked() {
        return new BusinessException(429, 42901, "答错次数过多，请 " + RecoveryLimiter.WINDOW_MINUTES + " 分钟后再试");
    }

    private static void checkPasswordBytes(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw BusinessException.badRequest("密码 UTF-8 长度不能超过 72 字节");
        }
    }

    /** 答案忽略首尾空格、中间多余空格和英文大小写，避免因输入习惯不同答错。 */
    private static String answer(String raw) {
        String value = raw.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        if (value.isEmpty()) { throw BusinessException.badRequest("密保答案不能为空"); }
        if (value.getBytes(StandardCharsets.UTF_8).length > 72) { throw BusinessException.badRequest("密保答案过长"); }
        return value;
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private String trimContact(String contact) { return contact == null ? null : contact.trim(); }
    private AuthModels.Token token(UserRow user) {
        return new AuthModels.Token(jwt.issue(user.id, user.tokenVersion), jwt.expiresIn(),
                new AuthModels.PublicUser(user.id, user.username, user.nickname));
    }
}
