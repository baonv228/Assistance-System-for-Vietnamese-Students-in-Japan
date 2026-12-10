package com.sep490.vsa.feature.assistant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Every day at 03:55 Japan time: conversations with Trợ lý Senpai not updated for {@code assistant_keep_days} days are
 * deleted (their messages go by cascade), and daily counters older than 60 days.
 */
@Component
public class AssistantCleanup {

    private static final Logger log = LoggerFactory.getLogger(AssistantCleanup.class);
    static final int BATCH = 500;
    static final int USAGE_KEEP_DAYS = 60;

    private final AssistantRepository repository;
    private final AssistantService service;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AssistantCleanup(AssistantRepository repository, AssistantService service,
                            PlatformTransactionManager transactionManager, Clock clock) {
        this.repository = repository;
        this.service = service;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    @Scheduled(cron = "0 55 3 * * *", zone = "Asia/Tokyo")
    public void purge() {
        Result result = run();
        log.info("Trợ lý Senpai clean-up: {} conversations and {} daily counters deleted", result.conversations(),
                result.usageRows());
    }

    record Result(int conversations, int usageRows) {
    }

    /**
     * Short transactions of {@value #BATCH} conversations each. A question stored at the same moment locks its
     * conversation row first and moves {@code updated_at}, so the delete either waits and then leaves it, or deletes it
     * first and the question gets "Không tìm thấy cuộc trò chuyện." with its count given back.
     */
    Result run() {
        Instant now = clock.instant();
        Instant before = now.minus(Duration.ofDays(service.keepDays()));
        int conversations = 0;
        while (true) {
            Integer deleted = tx.execute(status -> repository.deleteConversationsBefore(before, BATCH));
            int count = deleted == null ? 0 : deleted;
            conversations += count;
            if (count < BATCH) {
                break;
            }
        }
        LocalDate oldest = LocalDate.ofInstant(now, AssistantService.JAPAN).minusDays(USAGE_KEEP_DAYS);
        Integer usage = tx.execute(status -> repository.deleteUsageBefore(oldest));
        return new Result(conversations, usage == null ? 0 : usage);
    }
}
