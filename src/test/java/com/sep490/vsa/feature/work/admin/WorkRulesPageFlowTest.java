package com.sep490.vsa.feature.work.admin;

import com.sep490.vsa.feature.work.WorkTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The page {@code /admin/work-rules} (contract §9), checked as PageAccessFlowTest checks every page: the Admin gets the
 * file, every other role is sent to its own home, a guest to sign in, and the old {@code .html} address answers 301.
 */
class WorkRulesPageFlowTest extends WorkTestSupport {

    @Test
    void theAdminGetsThePage() throws Exception {
        long admin = user("ADMIN", "ACTIVE");
        MockHttpServletResponse response = mvc.perform(get("/admin/work-rules").session(session(admin, "ADMIN")))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getForwardedUrl()).isEqualTo("/pages/admin/work-rules.html");
    }

    @Test
    void otherRolesGoToTheirOwnHome() throws Exception {
        String[][] roles = {{"USER", "/"}, {"MODERATOR", "/moderator"}, {"ACADEMIC_MANAGER", "/academic"}};
        for (String[] role : roles) {
            long id = user(role[0], "ACTIVE");
            MockHttpServletResponse response = mvc.perform(get("/admin/work-rules").session(session(id, role[0])))
                    .andReturn().getResponse();
            assertThat(response.getStatus()).as(role[0]).isBetween(300, 399);
            assertThat(response.getRedirectedUrl()).as(role[0]).endsWith(role[1]);
        }
        MockHttpServletResponse guest = mvc.perform(get("/admin/work-rules")).andReturn().getResponse();
        assertThat(guest.getStatus()).isBetween(300, 399);
        assertThat(guest.getRedirectedUrl()).contains("/login");
    }

    @Test
    void theOldAddressMovesToTheCleanOne() throws Exception {
        long admin = user("ADMIN", "ACTIVE");
        MockHttpServletResponse response = mvc.perform(get("/pages/admin/work-rules.html")
                .session(session(admin, "ADMIN"))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(301);
        assertThat(response.getHeader("Location")).endsWith("/admin/work-rules");
    }

    @Test
    void thePageAndItsScriptAreServed() throws Exception {
        long admin = user("ADMIN", "ACTIVE");
        MockHttpServletResponse script = mvc.perform(get("/assets/js/pages/adminWorkRules.js")
                .session(session(admin, "ADMIN"))).andReturn().getResponse();
        assertThat(script.getStatus()).isEqualTo(200);
        assertThat(script.getContentAsString()).contains("/api/admin/work").contains("rel=\"noopener noreferrer\"");
    }
}
