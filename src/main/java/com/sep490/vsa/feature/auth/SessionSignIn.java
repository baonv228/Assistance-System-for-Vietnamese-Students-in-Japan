package com.sep490.vsa.feature.auth;

import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.common.security.UserSessions;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.user.Role;
import com.sep490.vsa.feature.user.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Puts a user into the HTTP session after a password or social login. A staff account (Admin, Moderator, Academic
 * Manager) also leaves a SIGN_IN row in the Admin's activity log (SRS GBR-12); a member's sign-in does not, so they never
 * bury the staff's work.
 */
@Component
public class SessionSignIn {

    static final String PASSWORD = "PASSWORD";
    private static final Map<String, String> METHOD_NAMES =
            Map.of(PASSWORD, "mật khẩu", "GOOGLE", "Google", "FACEBOOK", "Facebook");

    private final SecurityContextRepository contextRepository;
    private final CsrfTokenRepository csrfTokenRepository;
    private final UserSessions userSessions;
    private final ActivityLogService activityLog;

    public SessionSignIn(SecurityContextRepository contextRepository, CsrfTokenRepository csrfTokenRepository,
                         UserSessions userSessions, ActivityLogService activityLog) {
        this.activityLog = activityLog;
        this.contextRepository = contextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
        this.userSessions = userSessions;
    }

    /** @param method how the person proved who they are: {@link #PASSWORD}, or the provider (GOOGLE, FACEBOOK) */
    public void signIn(User user, String method, HttpServletRequest request, HttpServletResponse response) {
        AppUserPrincipal principal = new AppUserPrincipal(
                user.getId(), user.getEmail(), user.getDisplayName(), user.getRole().name(), user.getRole().homePath());
        var authentication = new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));

        // New session id after login to prevent session fixation
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        // before the session is kept: a staff sign-in that cannot be recorded does not happen
        if (user.getRole() != Role.USER) {
            activityLog.recordLog(user.getId(), ActivityLogService.SIGN_IN, "USER", user.getId(), null,
                    Map.of("method", method), "Đăng nhập bằng " + METHOD_NAMES.getOrDefault(method, method));
        }
        contextRepository.saveContext(context, request, response);
        // A new CSRF token too, as Spring's own login does: one planted before the sign-in is no use afterwards. The
        // page fetches the new one (client.js asks again after Spring's 403)
        csrfTokenRepository.saveToken(null, request, response);
        // Known by user, so a password change or reset can sign the other devices out (UserSessions)
        userSessions.add(user.getId(), request.getSession());
    }
}
