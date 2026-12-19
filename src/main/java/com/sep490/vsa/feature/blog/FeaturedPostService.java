package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.blog.BlogFeedRepository.Candidate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * "Bài nổi bật", computed when read (no manual featuring, no stored snapshot): the best published posts (not
 * questions) since a moment, by likes + 2 × published comments of active accounts other than the author + the
 * author's rank bonus, each reaching featured_min_score, one post per author, at most featured_top_n. The Blog shows
 * the last 7 days (WEEK), else the last 30 (MONTH); the member Home shows the best one. A lock, an unlock, a deleted
 * account ({@link ActiveAuthors}), a new like or comment and an Admin setting show at the next read.
 * <p>
 * Plain reads: it joins the caller's (read-only) transaction; no lock, no write, no scheduled job.
 */
@Service
public class FeaturedPostService {

    public static final String WEEK = "WEEK";
    public static final String MONTH = "MONTH";
    public static final int WEEK_DAYS = 7;
    public static final int MONTH_DAYS = 30;
    public static final int DEFAULT_TOP_N = 3;
    /** featured_top_n is kept within 1–3 (AdminConfigService range; the Blog's side card has room for 3). */
    public static final int MAX_TOP_N = 3;
    public static final int DEFAULT_MIN_SCORE = 10;

    private final BlogFeedRepository repository;
    private final SystemSettings settings;

    public FeaturedPostService(BlogFeedRepository repository, SystemSettings settings) {
        this.repository = repository;
        this.settings = settings;
    }

    /** featured_top_n (default 3), kept within 1 to {@link #MAX_TOP_N}. */
    public int topN() {
        return Math.max(1, Math.min(MAX_TOP_N, settings.getInt(SystemSettings.FEATURED_TOP_N, DEFAULT_TOP_N)));
    }

    /** featured_min_score (default 10), never below 0. */
    public int minScore() {
        return Math.max(0, settings.getInt(SystemSettings.FEATURED_MIN_SCORE, DEFAULT_MIN_SCORE));
    }

    /**
     * The featured posts published since {@code since}, best first: one post per author, at most featured_top_n, each
     * reaching featured_min_score (both read now); empty when none reaches the minimum.
     */
    public List<Candidate> featured(Instant since) {
        int minScore = minScore();
        return top(repository.featuredCandidates(since, minScore), topN(), minScore);
    }

    /**
     * The best post published since {@code since}, computed now with the same score and minimum as {@link #featured}
     * (the member Home shows it); empty when no post reaches the minimum.
     */
    public Optional<Candidate> best(Instant since) {
        return repository.featuredCandidates(since, minScore()).stream().findFirst();
    }

    /** Candidates come sorted by score; keep the best post of each author until there are {@code topN}. */
    static List<Candidate> top(List<Candidate> sorted, int topN, int minScore) {
        Set<Long> authors = new HashSet<>();
        List<Candidate> top = new ArrayList<>();
        for (Candidate c : sorted) {
            if (c.score() >= minScore && authors.add(c.authorId())) {
                top.add(c);
                if (top.size() == topN) {
                    break;
                }
            }
        }
        return top;
    }
}
