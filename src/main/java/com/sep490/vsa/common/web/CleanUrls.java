package com.sep490.vsa.common.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Page addresses without ".html": the browser shows /blog/12 or /qa/ask while the server forwards to the static
 * file in /pages/. Old links (/pages/qa-ask.html, /pages/blog-detail.html?id=12, …) answer 301 to the clean address,
 * so bookmarks and shared links keep working. Links in the pages must use the clean addresses.
 */
public final class CleanUrls {

    /** Clean address → static file. Detail pages take the id from the path (/blog/{id}, /qa/{id}). */
    static final Map<String, String> PAGES = new LinkedHashMap<>();

    static {
        PAGES.put("/login", "/pages/login.html");
        PAGES.put("/register", "/pages/register.html");
        PAGES.put("/complete-signup", "/pages/complete-signup.html");
        PAGES.put("/terms", "/pages/terms.html");
        PAGES.put("/data-deletion", "/pages/data-deletion.html");
        PAGES.put("/profile", "/pages/profile.html");
        PAGES.put("/saved", "/pages/saved.html");
        PAGES.put("/notifications", "/pages/notifications.html");
        PAGES.put("/reviews", "/pages/reviews.html");
        PAGES.put("/for-you", "/pages/for-you.html");
        PAGES.put("/search", "/pages/search.html");
        PAGES.put("/messages", "/pages/messages.html");
        PAGES.put("/map", "/pages/map.html");
        PAGES.put("/phrases", "/pages/phrases.html");
        PAGES.put("/coming-soon", "/pages/coming-soon.html");
        PAGES.put("/moderator/faqs", "/pages/moderator/faqs.html");
        PAGES.put("/moderator/faq-suggestions", "/pages/moderator/faqs.html");
        PAGES.put("/guides", "/pages/guides.html");
        PAGES.put("/scholarships", "/pages/scholarships.html");
        PAGES.put("/blog", "/pages/blog.html");
        PAGES.put("/blog/new", "/pages/blog-write.html");
        PAGES.put("/qa", "/pages/qa.html");
        PAGES.put("/qa/ask", "/pages/qa-ask.html");
        PAGES.put("/moderator/guides", "/pages/moderator/guides.html");
        PAGES.put("/forgot-password", "/pages/forgot-password.html");
        PAGES.put("/reset-password", "/pages/reset-password.html");
        PAGES.put("/events", "/pages/events.html");
        PAGES.put("/assistant", "/pages/assistant.html");
        PAGES.put("/work", "/pages/work.html");
        PAGES.put("/emergency", "/pages/emergency.html");
        PAGES.put("/moderator/knowledge", "/pages/moderator/knowledge.html");
        PAGES.put("/admin/emergency", "/pages/admin/emergency.html");
        PAGES.put("/admin/work-rules", "/pages/admin/work-rules.html");

        PAGES.put("/moderator", "/pages/moderator/index.html");
        PAGES.put("/moderator/events", "/pages/moderator/events.html");
        PAGES.put("/moderator/pins", "/pages/moderator/pins.html");
        PAGES.put("/moderator/closed", "/pages/moderator/closed.html");
        PAGES.put("/moderator/places", "/pages/moderator/places.html");
        PAGES.put("/moderator/merge", "/pages/moderator/merge.html");
        PAGES.put("/moderator/tags", "/pages/moderator/tags.html");
        PAGES.put("/moderator/reports", "/pages/moderator/reports.html");
        PAGES.put("/moderator/held", "/pages/moderator/held.html");
        PAGES.put("/moderator/topics", "/pages/moderator/topics.html");
        PAGES.put("/moderator/account", "/pages/moderator/account.html");
        PAGES.put("/tag-request", "/pages/tag-request.html");
        PAGES.put("/academic", "/pages/academic/index.html");
        PAGES.put("/academic/phrases", "/pages/academic/phrases.html");
        PAGES.put("/academic/topics", "/pages/academic/topics.html");
        PAGES.put("/academic/phrase-reports", "/pages/academic/phrase-reports.html");
        PAGES.put("/academic/account", "/pages/academic/account.html");
        PAGES.put("/admin", "/pages/admin/index.html");
        PAGES.put("/admin/users", "/pages/admin/users.html");
        PAGES.put("/admin/system-config", "/pages/admin/system-config.html");
        PAGES.put("/admin/activity-log", "/pages/admin/activity-log.html");
        PAGES.put("/admin/account", "/pages/admin/account.html");
    }

    private static final Map<String, String> DETAIL_PAGES = Map.of(
            "/guides", "/pages/guides.html",
            "/blog", "/pages/blog-detail.html",
            "/qa", "/pages/qa-detail.html",
            "/events", "/pages/event-detail.html",
            "/users", "/pages/user-profile.html",
            "/admin/users", "/pages/admin/user-detail.html");

    /** "Tin nhắn" with one conversation open (/messages/{id}): the same page as /messages. */
    static final String MESSAGES_PAGE = "/pages/messages.html";

    /** Edit forms (/blog/{id}/edit, /qa/{id}/edit) reuse the write pages; the script reads the id from the path. */
    private static final Map<String, String> EDIT_PAGES = Map.of(
            "/blog", "/pages/blog-write.html",
            "/qa", "/pages/qa-ask.html");

    /** "Viết review" for an event (/events/{id}/review): writes the viewer's review of this year, or edits it. */
    static final String EVENT_REVIEW_PAGE = "/pages/event-review.html";

    private static final Pattern ID_PARAM = Pattern.compile("(?:^|&)id=(\\d+)(?:&|$)");

    /** The FAQ page became the tab "Câu hỏi thường gặp" of Hỏi-Đáp; its old addresses answer 301 there. */
    private static final Pattern OLD_FAQ_PAGE = Pattern.compile("/faq/?|/pages/faq\\.html");
    static final String FAQ_TAB = "/qa?tab=faq";
    /** The old FAQ page counted pages from 0 (?page=1 = second page); Hỏi-Đáp counts from 1. */
    private static final Pattern ZERO_BASED_PAGE = Pattern.compile("(^|&)page=(\\d{1,9})(?=&|$)");

    /**
     * "Nhiệm vụ hằng ngày" has no page on the web yet: the links "/quests" of "Lịch sử điểm" (quest lines) and the
     * streak notifications answer 301 to "Nhật ngữ", where the flash cards that make the quests are. The mobile app
     * opens its own quest screen for that address.
     */
    private static final Pattern QUESTS_PAGE = Pattern.compile("/quests/?");
    static final String QUESTS_TARGET = "/phrases";

    private CleanUrls() {
    }

    @Configuration
    static class Routes implements WebMvcConfigurer {
        @Override
        public void addViewControllers(ViewControllerRegistry registry) {
            PAGES.forEach((path, file) -> registry.addViewController(path).setViewName("forward:" + file));
            DETAIL_PAGES.forEach((path, file) ->
                    registry.addViewController(path + "/{id:\\d+}").setViewName("forward:" + file));
            EDIT_PAGES.forEach((path, file) ->
                    registry.addViewController(path + "/{id:\\d+}/edit").setViewName("forward:" + file));
            registry.addViewController("/events/{id:\\d+}/review").setViewName("forward:" + EVENT_REVIEW_PAGE);
            registry.addViewController("/messages/{id:\\d+}").setViewName("forward:" + MESSAGES_PAGE);
        }
    }

    /** 301 from an old .html address to its clean one. Only for requests from the browser, not our own forwards. */
    @Component
    static class LegacyRedirectFilter extends OncePerRequestFilter {

        private static final Map<String, String> BY_FILE = new LinkedHashMap<>();

        static {
            PAGES.forEach((path, file) -> BY_FILE.put(file, path));
            BY_FILE.put("/pages/moderator/", "/moderator");
            BY_FILE.put("/pages/academic/", "/academic");
            BY_FILE.put("/pages/admin/", "/admin");
            BY_FILE.put("/index.html", "/");
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return request.getDispatcherType() != DispatcherType.REQUEST
                    || !"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod());
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String target = cleanAddress(request.getRequestURI(), request.getQueryString());
            if (target == null) {
                chain.doFilter(request, response);
                return;
            }
            response.setStatus(HttpStatus.MOVED_PERMANENTLY.value());
            response.setHeader("Location", target);
        }
    }

    /** The clean address of an old .html link, with its query string, or null when the path is not an old page. */
    static String cleanAddress(String path, String query) {
        String q = query == null ? "" : query;
        if (OLD_FAQ_PAGE.matcher(path).matches()) {
            String rest = ZERO_BASED_PAGE.matcher(q)
                    .replaceAll(m -> m.group(1) + "page=" + (Long.parseLong(m.group(2)) + 1));
            return rest.isEmpty() ? FAQ_TAB : FAQ_TAB + "&" + rest;
        }
        if (QUESTS_PAGE.matcher(path).matches()) {
            return QUESTS_TARGET;
        }
        // Keep event links with a trailing slash on the canonical route, including the moderator desk.
        if (path.matches("/(?:events(?:/\\d+(?:/review)?)?|moderator/events)/")) {
            return withQuery(path.substring(0, path.length() - 1), q);
        }
        if (EVENT_REVIEW_PAGE.equals(path)) {
            Matcher id = ID_PARAM.matcher(q);
            if (!id.find()) {
                return withQuery("/events", q);
            }
            String rest = (q.substring(0, id.start()) + "&" + q.substring(id.end())).replaceAll("^&+|&+$", "")
                    .replaceAll("&{2,}", "&");
            return withQuery("/events/" + id.group(1) + "/review", rest);
        }
        for (Map.Entry<String, String> detail : DETAIL_PAGES.entrySet()) {
            if (detail.getValue().equals(path)) {
                Matcher id = ID_PARAM.matcher(q);
                if (!id.find()) {
                    return withQuery(detail.getKey(), q);
                }
                String rest = (q.substring(0, id.start()) + "&" + q.substring(id.end())).replaceAll("^&+|&+$", "")
                        .replaceAll("&{2,}", "&");
                return withQuery(detail.getKey() + "/" + id.group(1), rest);
            }
        }
        String clean = LegacyRedirectFilter.BY_FILE.get(path);
        return clean == null ? null : withQuery(clean, q);
    }

    private static String withQuery(String path, String query) {
        return query.isEmpty() ? path : path + "?" + query;
    }
}
