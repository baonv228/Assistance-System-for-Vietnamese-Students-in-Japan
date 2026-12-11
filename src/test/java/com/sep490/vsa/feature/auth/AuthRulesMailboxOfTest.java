package com.sep490.vsa.feature.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AuthRules#mailboxOf}: the mailbox an address delivers to, used by the star ratings to treat accounts of one
 * mailbox as one person (RT-02). A "+tag", letter case and spaces around never matter; dots matter only outside Gmail.
 */
class AuthRulesMailboxOfTest {

    @Test
    void noAddressHasNoMailbox() {
        assertThat(AuthRules.mailboxOf(null)).isNull();
        assertThat(AuthRules.mailboxOf("")).isNull();
        assertThat(AuthRules.mailboxOf("   ")).isNull();
        assertThat(AuthRules.mailboxOf("\t\n")).isNull();
    }

    @Test
    void gmailIgnoresDotsTagsCaseAndTheGooglemailDomain() {
        assertThat(AuthRules.mailboxOf("An.Nguyen+x@GoogleMail.com"))
                .isEqualTo("annguyen@gmail.com")
                .isEqualTo(AuthRules.mailboxOf("annguyen@gmail.com"))
                .isEqualTo(AuthRules.mailboxOf(" a.n.n.g.u.y.e.n+abc@GMAIL.COM "));
    }

    @Test
    void otherDomainsIgnoreTagsCaseAndSpacesAround() {
        assertThat(AuthRules.mailboxOf("abc+1@example.com"))
                .isEqualTo("abc@example.com")
                .isEqualTo(AuthRules.mailboxOf("abc+2@example.com"))
                .isEqualTo(AuthRules.mailboxOf(" ABC@Example.com "));
    }

    @Test
    void dotsCountOutsideGmail() {
        assertThat(AuthRules.mailboxOf("a.b@example.com")).isNotEqualTo(AuthRules.mailboxOf("ab@example.com"));
        assertThat(AuthRules.mailboxOf("a.b@example.com")).isEqualTo("a.b@example.com");
    }
}
