package com.sep490.vsa.feature.legal;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.feature.user.User;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Service
public class LegalService {

    /** Documents every new user must accept at sign-up. */
    private static final List<String> REQUIRED = List.of(LegalDocument.TOS, LegalDocument.PRIVACY, LegalDocument.COMMUNITY);
    /** One item of users.consents, as its CHECK (ck_users_consents, V37) requires: {documentId, acceptedAt}. */
    private static final String CONSENT_ITEM = "JSON_OBJECT('documentId', ?, 'acceptedAt', ?)";

    private final LegalDocumentRepository documents;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public LegalService(LegalDocumentRepository documents, JdbcTemplate jdbc, Clock clock) {
        this.documents = documents;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public LegalDocument current(String docType) {
        return documents.findFirstByDocTypeAndEffectiveAtLessThanEqualOrderByEffectiveAtDesc(docType, clock.instant())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy văn bản " + docType));
    }

    /**
     * Stores the user's acceptance of the current version of each required document: appended to users.consents, a
     * JSON list of {documentId, acceptedAt} (UTC, whole seconds, "2026-12-17T08:00:00Z"), written once at sign-up and
     * never queried item by item (block K3: it was a table of its own). The caller has flushed the new users row;
     * consents is not mapped in {@link User}, so no later flush of the entity overwrites it.
     */
    @Transactional
    public void recordSignUpConsents(User user) {
        String acceptedAt = DateTimeFormatter.ISO_INSTANT.format(clock.instant().truncatedTo(ChronoUnit.SECONDS));
        List<Object> args = new ArrayList<>();
        for (String type : REQUIRED) {
            args.add(current(type).getId());
            args.add(acceptedAt);
        }
        args.add(user.getId());
        jdbc.update("""
                UPDATE users SET consents = JSON_MERGE_PRESERVE(COALESCE(consents, JSON_ARRAY()), JSON_ARRAY(%s))
                WHERE id = ?""".formatted(String.join(", ", Collections.nCopies(REQUIRED.size(), CONSENT_ITEM))),
                args.toArray());
    }
}
