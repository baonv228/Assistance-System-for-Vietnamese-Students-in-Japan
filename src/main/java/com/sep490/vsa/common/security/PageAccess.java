package com.sep490.vsa.common.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.Arrays;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Which role opens which screen (user decision 27/11/2026: every role keeps to its own screens).
 * <ul>
 *   <li>{@link #SHARED}: everyone, signed in or not: sign-in, sign-up, password pages, terms, data deletion, static
 *       files and {@code /media} (checked per file by MediaAccess).</li>
 *   <li>{@link #ADMIN}, {@link #MODERATOR}, {@link #ACADEMIC}: that role only, each with its own "Tài khoản".</li>
 *   <li>{@link #MEMBER_ONLY}: Members (role USER) only: Tôi, Đã lưu, Dành cho bạn, Thông báo, Tin nhắn, Xin tag and
 *       the write/edit forms. A guest signs in first and comes back ({@code ?next=}).</li>
 *   <li>Every other page (Trang chủ, Bản đồ, Blog, Hỏi-Đáp, Sự kiện, Cẩm nang, Nhật ngữ, Tìm kiếm, hồ sơ công khai…):
 *       guests and Members ({@link #GUEST_OR_MEMBER}).</li>
 * </ul>
 * A signed-in account sent away from a page lands on its own home page ({@code Role.homePath()}). Each list holds the
 * clean address and the file it forwards to (see CleanUrls), because the forward is checked again.
 */
public final class PageAccess {

    /** MSG18, the answer of an API a role may not call (same text as the services). */
    public static final String NO_PERMISSION = "Bạn không có quyền thực hiện thao tác này.";

    private static final Set<String> STAFF_AUTHORITIES =
            Set.of("ROLE_ADMIN", "ROLE_MODERATOR", "ROLE_ACADEMIC_MANAGER");

    static final RequestMatcher SHARED = any(
            "/login", "/register", "/complete-signup", "/forgot-password", "/reset-password", "/terms",
            "/data-deletion", "/emergency",
            "/pages/login.html", "/pages/register.html", "/pages/complete-signup.html",
            "/pages/forgot-password.html", "/pages/reset-password.html", "/pages/terms.html",
            "/pages/data-deletion.html", "/pages/emergency.html",
            "/assets/**", "/components/**", "/media/**", "/favicon.ico", "/apple-touch-icon.png",
            "/manifest.webmanifest", "/sw.js", "/emergency-sw.js", "/error", "/oauth2/**", "/login/oauth2/**");

    static final RequestMatcher ADMIN = any("/admin", "/admin/**", "/pages/admin/**");
    static final RequestMatcher MODERATOR = any("/moderator", "/moderator/**", "/pages/moderator/**");
    static final RequestMatcher ACADEMIC = any("/academic", "/academic/**", "/pages/academic/**");

    static final RequestMatcher MEMBER_ONLY = any(
            "/profile", "/saved", "/for-you", "/notifications", "/messages", "/messages/**", "/tag-request",
            "/blog/new", "/blog/*/edit", "/qa/ask", "/qa/*/edit", "/events/*/review", "/assistant", "/work",
            "/pages/profile.html", "/pages/saved.html", "/pages/for-you.html", "/pages/notifications.html",
            "/pages/messages.html", "/pages/tag-request.html", "/pages/blog-write.html", "/pages/qa-ask.html",
            "/pages/event-review.html", "/pages/assistant.html", "/pages/work.html");

    /**
     * APIs of Member features under /api/me (Home feed, "Dành cho bạn", Đã lưu, points, interests, guides,
     * quests, tags, chat; area and stage). The services refuse staff too; this answers before them, with MSG18.
     * /api/me/coins is gone with the xu (block K2): 404 like any unknown path, for every signed-in role.
     * Sign-in data, password, notifications, the live stream and "Xóa tài khoản" stay open to every signed-in role.
     */
    static final RequestMatcher MEMBER_API = new OrRequestMatcher(
            any("/api/me/home", "/api/me/for-you", "/api/me/saved", "/api/me/points", "/api/me/interests",
                    "/api/me/feed-preferences", "/api/me/guides/**", "/api/me/quests/**",
                    "/api/me/tag-requests/**", "/api/me/chats/**", "/api/me/assistant/**", "/api/me/work/**"),
            new AntPathRequestMatcher("/api/me/profile", HttpMethod.PUT.name()));

    private PageAccess() {
    }

    /** Guests and Members: a staff account (Admin, Moderator, Biên tập viên) is refused and sent to its own pages. */
    static final AuthorizationManager<RequestAuthorizationContext> GUEST_OR_MEMBER =
            (Supplier<Authentication> authentication, RequestAuthorizationContext context) ->
                    new AuthorizationDecision(!isStaff(authentication.get()));

    static boolean isStaff(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(STAFF_AUTHORITIES::contains);
    }

    private static RequestMatcher any(String... patterns) {
        return new OrRequestMatcher(Arrays.stream(patterns)
                .map(pattern -> (RequestMatcher) new AntPathRequestMatcher(pattern)).toList());
    }
}
