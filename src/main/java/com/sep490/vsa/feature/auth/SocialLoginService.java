package com.sep490.vsa.feature.auth;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.feature.legal.LegalService;
import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.user.User;
import com.sep490.vsa.feature.user.UserRepository;
import com.sep490.vsa.feature.user.UserStatus;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import static com.sep490.vsa.feature.auth.AuthRules.normalizeEmail;

@Service
public class SocialLoginService {

    private final UserRepository users;
    private final LegalService legalService;
    private final ContentFilter filter;
    private final Clock clock;

    public SocialLoginService(UserRepository users, LegalService legalService, ContentFilter filter, Clock clock) {
        this.users = users;
        this.legalService = legalService;
        this.filter = filter;
        this.clock = clock;
    }

    /**
     * Finds the account for a Google/Facebook profile: first by the linked provider id (users.google_id /
     * facebook_id), then by email (an existing email account gets the provider linked). Empty means a new person who
     * must finish sign-up. Only an ACTIVE account is signed in: for a locked or deleted one nothing is written (no login
     * time, no new link) and the caller refuses it. An account holds one Google and one Facebook account: when it is
     * already linked to another one of that provider, it keeps that link and is signed in by its email all the same
     * (block K3: the first link is kept).
     */
    @Transactional
    public Optional<User> findOrLink(PendingSocialSignup profile) {
        Instant now = clock.instant();
        Optional<User> linked = users.findByProvider(profile.provider(), profile.providerUserId());
        if (linked.isPresent()) {
            if (linked.get().getStatus() == UserStatus.ACTIVE) {
                linked.get().recordSuccessfulLogin(now);
            }
            return linked;
        }
        Optional<User> byEmail = users.findByEmailIgnoreCase(profile.email());
        byEmail.filter(user -> user.getStatus() == UserStatus.ACTIVE).ifPresent(user -> {
            // @DynamicUpdate: the flush writes only the link (when it changed) and the login columns
            user.linkProvider(profile.provider(), profile.providerUserId());
            user.recordSuccessfulLogin(now);
        });
        return byEmail;
    }

    /**
     * Creates the account of a first-time Google/Facebook user; the display name may not hold a banned keyword. Two
     * requests for the same email at once (two tabs): the second meets the first account at the email's unique key and
     * answers 409 instead of 500; so does a Google/Facebook id another account took meanwhile (uq_users_google /
     * uq_users_facebook), since the link is written with the new row.
     */
    @Transactional
    public User completeSignup(PendingSocialSignup profile, String displayName) {
        filter.checkDisplayName(displayName);
        Instant now = clock.instant();
        String email = normalizeEmail(profile.email());
        if (users.existsByEmailIgnoreCase(email)) {
            throw ApiException.conflict("Email này đã có tài khoản. Hãy đăng nhập lại.");
        }
        User user = User.register(email, displayName.trim(), null, profile.avatarUrl(), now);
        user.linkProvider(profile.provider(), profile.providerUserId());
        try {
            user = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("Email này đã được đăng ký. Hãy đăng nhập.");
        }
        legalService.recordSignUpConsents(user);
        user.recordSuccessfulLogin(now);
        return user;
    }
}
