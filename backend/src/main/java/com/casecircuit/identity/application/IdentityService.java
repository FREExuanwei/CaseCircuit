package com.casecircuit.identity.application;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.identity.persistence.UserMapper;
import com.casecircuit.identity.persistence.UserMapper.Account;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class IdentityService {
    public record User(UUID id, String email, String displayName, String status) {}
    public record Login(User user, SessionPrincipal principal) {}
    public record SessionView(User user, boolean platformAdmin) {}
    public record LockedAccounts(Account actor, Account target) {}

    private static final Logger LOG = LoggerFactory.getLogger(IdentityService.class);
    private static final Duration MAX_SESSION_AGE = Duration.ofHours(8);
    private final UserMapper users;
    private final Clock clock;
    private final AuthRateLimiter limiter;
    private final boolean registrationEnabled;
    private final Argon2PasswordEncoder encoder = new Argon2PasswordEncoder(16, 32, 1, 19_456, 2);
    private final String dummyHash = encoder.encode(UUID.randomUUID().toString());

    IdentityService(UserMapper users, Clock clock, AuthRateLimiter limiter,
            @Value("${casecircuit.registration-enabled:false}") boolean registrationEnabled) {
        this.users = users;
        this.clock = clock;
        this.limiter = limiter;
        this.registrationEnabled = registrationEnabled;
    }

    public boolean registrationEnabled() { return registrationEnabled; }

    @Transactional
    public User register(String rawEmail, String password, String displayName, String remoteAddress) {
        String email = Input.email(rawEmail);
        limiter.check("register", remoteAddress, email);
        if (!registrationEnabled) throw unavailable();
        try {
            return create(email, password, displayName, false);
        } catch (DuplicateKeyException ignored) {
            throw unavailable();
        }
    }

    @Transactional
    public void bootstrap(String rawEmail, String password, String displayName, boolean platformAdmin) {
        users.lockGovernance();
        String email = Input.email(rawEmail);
        if (users.credentials(email) != null) {
            throw new IllegalStateException("The bootstrap account already exists.");
        }
        create(email, password, displayName, platformAdmin);
        LOG.info("action=ACCOUNT_BOOTSTRAP outcome=SUCCESS");
    }

    private User create(String email, String password, String name, boolean admin) {
        validatePassword(password);
        String displayName = name.strip();
        if (displayName.isEmpty() || displayName.length() > 100) throw ApiFailure.invalid("Set a display name.");
        UUID id = UUID.randomUUID();
        users.insert(id, email, displayName, limiter.hash(() -> encoder.encode(password)), admin, Input.utcNow(clock));
        return new User(id, email, displayName, "ACTIVE");
    }

    public Login login(String rawEmail, String password, String remoteAddress) {
        String email = Input.email(rawEmail);
        limiter.check("login", remoteAddress, email);
        var credentials = users.credentials(email);
        var account = credentials == null ? null : users.account(credentials.id());
        boolean matched = validPasswordSize(password) && limiter.hash(() ->
                encoder.matches(password, credentials == null ? dummyHash : credentials.passwordHash()));
        // Re-read after hashing so a concurrent password change cannot associate an old credential with a new version.
        var current = credentials == null ? null : users.account(credentials.id());
        if (!matched || account == null || current == null || !current.status().equals("ACTIVE")
                || current.sessionVersion() != account.sessionVersion()
                || !credentials.passwordHash().equals(users.passwordHash(credentials.id()))) {
            LOG.info("action=LOGIN outcome=DENIED");
            throw invalidSession();
        }
        if (encoder.upgradeEncoding(credentials.passwordHash())) {
            String updatedHash = limiter.hash(() -> encoder.encode(password));
            users.upgradeHash(current.id(), current.sessionVersion(), credentials.passwordHash(), updatedHash, Input.utcNow(clock));
        }
        LOG.atInfo().addKeyValue("userId", current.id()).log("action=LOGIN outcome=SUCCESS");
        return new Login(toUser(current), new SessionPrincipal(current.id(), current.sessionVersion(), clock.instant()));
    }

    public SessionView session(SessionPrincipal principal) {
        var account = verify(users.account(principal.id()), principal);
        return new SessionView(toUser(account), account.platformAdmin());
    }

    public Account lock(SessionPrincipal principal) {
        return verify(users.lockAccount(principal.id()), principal);
    }

    public LockedAccounts lockPair(SessionPrincipal principal, UUID targetId) {
        if (principal.id().compareTo(targetId) <= 0) {
            return new LockedAccounts(lock(principal), users.lockAccount(targetId));
        }
        var target = users.lockAccount(targetId);
        return new LockedAccounts(lock(principal), target);
    }

    @Transactional
    public User updateProfile(SessionPrincipal principal, String displayName) {
        var account = lock(principal);
        users.updateProfile(account.id(), displayName.strip(), Input.utcNow(clock));
        return toUser(users.account(account.id()));
    }

    @Transactional
    public void changePassword(SessionPrincipal principal, String currentPassword, String newPassword) {
        validatePassword(newPassword);
        var account = lock(principal);
        limiter.check("change-password", account.id().toString(), account.email());
        String hash = users.passwordHash(account.id());
        if (!validPasswordSize(currentPassword) || !limiter.hash(() -> encoder.matches(currentPassword, hash))) {
            throw ApiFailure.invalid("The current password is incorrect.");
        }
        if (currentPassword.equals(newPassword)) throw ApiFailure.invalid("Choose a different password.");
        users.updatePassword(account.id(), limiter.hash(() -> encoder.encode(newPassword)), Input.utcNow(clock));
        LOG.atInfo().addKeyValue("userId", account.id()).log("action=PASSWORD_CHANGED outcome=SUCCESS");
    }

    public List<User> list(String status, UUID after, int size) {
        return users.list(status, after, size).stream().map(IdentityService::toUser).toList();
    }

    public void lockGovernance() { users.lockGovernance(); }
    public int countActiveAdmins() { return users.countActiveAdmins(); }

    public User setStatus(UUID id, String status) {
        users.updateStatus(id, status, Input.utcNow(clock));
        return toUser(users.account(id));
    }

    private Account verify(Account account, SessionPrincipal principal) {
        if (account == null || !account.status().equals("ACTIVE") || account.sessionVersion() != principal.sessionVersion()
                || !clock.instant().isBefore(principal.issuedAt().plus(MAX_SESSION_AGE))) {
            throw invalidSession();
        }
        return account;
    }

    private static User toUser(Account account) {
        return new User(account.id(), account.email(), account.displayName(), account.status());
    }

    private static boolean validPasswordSize(String password) {
        int length = password.codePointCount(0, password.length());
        return length >= 12 && length <= 128 && StandardCharsets.UTF_8.newEncoder().canEncode(password)
                && password.getBytes(StandardCharsets.UTF_8).length <= 512;
    }

    private static void validatePassword(String password) {
        if (!validPasswordSize(password)) throw ApiFailure.invalid("Use 12 to 128 Unicode characters.");
    }

    private static ApiFailure unavailable() {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "REGISTRATION_UNAVAILABLE", "Registration is unavailable.");
    }

    private static BadCredentialsException invalidSession() {
        return new BadCredentialsException("Authentication is required.");
    }
}
