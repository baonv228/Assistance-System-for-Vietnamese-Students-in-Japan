package com.sep490.vsa.common.security;

import com.sep490.vsa.common.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Keeps a form from being saved under another account. All tabs of a browser share one session: a page opened by one
 * member would post as the member who signed in in another tab meanwhile. A page that must not (Write Post, "Đặt câu
 * hỏi" and their edits) sends the id of the account it was opened with in {@link #HEADER}; when another account is
 * signed in now, the request answers 409 and nothing is saved. Without the header (the mobile app, other pages) nothing
 * is checked. This only protects the member from a mistake: who the author is always comes from the session.
 */
@Component
public class PageAccountCheck implements HandlerInterceptor, WebMvcConfigurer {

    public static final String HEADER = "X-Page-Account";

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String openedBy = request.getHeader(HEADER);
        Authentication signedIn = SecurityContextHolder.getContext().getAuthentication();
        if (openedBy != null && signedIn != null && signedIn.getPrincipal() instanceof AppUserPrincipal me
                && !openedBy.strip().equals(String.valueOf(me.id()))) {
            throw ApiException.conflict("Chưa gửi: trình duyệt này vừa đăng nhập tài khoản “" + me.displayName()
                    + "” ở thẻ khác, còn trang này được mở bằng tài khoản khác. Nội dung vẫn còn trên trang. Hãy đăng nhập"
                    + " lại đúng tài khoản ở thẻ khác rồi gửi lại, hoặc sao chép nội dung và tải lại trang để đăng bằng"
                    + " tài khoản “" + me.displayName() + "”.");
        }
        return true;
    }
}
