package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.settings.SystemSettings;
import com.sep490.vsa.feature.blog.BlogFeedRepository.Candidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * "Bài nổi bật" computed when read ({@link FeaturedPostService}), without a database: the repository and the Admin
 * settings are mocks. The ranking SQL itself is covered by FeaturedPostsFlowTest; here: what is asked of the
 * repository (the moment and the minimum read now), one post per author, at most featured_top_n, the settings kept in
 * range, and that nothing but {@code featuredCandidates} is called (no snapshot, no write).
 */
@DisplayName("FeaturedPostService – \"Bài nổi bật\" tính khi đọc")
class FeaturedPostServiceTest {

    private static final Instant SINCE = Instant.parse("2026-12-10T03:00:00Z");

    private BlogFeedRepository repository;
    private SystemSettings settings;
    private FeaturedPostService service;

    @BeforeEach
    void setUp() {
        repository = mock(BlogFeedRepository.class);
        settings = mock(SystemSettings.class);
        service = new FeaturedPostService(repository, settings);
        settings(3, 10);
    }

    @Test
    @DisplayName("featured(since) hỏi kho đúng mốc thời gian và điểm tối thiểu đọc lúc gọi")
    void featuredPassesTheMomentAndTheMinimumReadNow() {
        when(repository.featuredCandidates(SINCE, 10)).thenReturn(List.of(new Candidate(1L, 100L, 30)));

        assertThat(service.featured(SINCE)).extracting(Candidate::blogId).containsExactly(1L);

        settings(3, 15);
        when(repository.featuredCandidates(SINCE, 15)).thenReturn(List.of());
        assertThat(service.featured(SINCE)).isEmpty();

        verify(repository).featuredCandidates(SINCE, 10);
        verify(repository).featuredCandidates(SINCE, 15);
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("Mỗi tác giả một bài, nhiều nhất featured_top_n bài, theo thứ tự điểm")
    void onePostPerAuthorAndAtMostTopN() {
        when(repository.featuredCandidates(SINCE, 10)).thenReturn(List.of(
                new Candidate(1L, 100L, 40),
                new Candidate(2L, 100L, 35),            // the same author again: left out
                new Candidate(3L, 200L, 30),
                new Candidate(4L, 300L, 20),
                new Candidate(5L, 400L, 15)));          // a fourth author: past featured_top_n

        assertThat(service.featured(SINCE)).extracting(Candidate::blogId).containsExactly(1L, 3L, 4L);

        settings(1, 10);
        assertThat(service.featured(SINCE)).extracting(Candidate::blogId).containsExactly(1L);
    }

    @Test
    @DisplayName("Bài dưới điểm tối thiểu không được chọn (kể cả khi kho trả về)")
    void aCandidateBelowTheMinimumIsLeftOut() {
        when(repository.featuredCandidates(SINCE, 10)).thenReturn(List.of(
                new Candidate(1L, 100L, 12),
                new Candidate(2L, 200L, 9)));

        assertThat(service.featured(SINCE)).extracting(Candidate::blogId).containsExactly(1L);
    }

    @Test
    @DisplayName("featured_top_n giữ trong 1–3, featured_min_score không dưới 0")
    void theSettingsAreKeptInRange() {
        settings(0, 10);
        assertThat(service.topN()).isEqualTo(1);
        settings(5, 10);
        assertThat(service.topN()).isEqualTo(FeaturedPostService.MAX_TOP_N).isEqualTo(3);
        settings(2, -4);
        assertThat(service.topN()).isEqualTo(2);
        assertThat(service.minScore()).isZero();

        when(repository.featuredCandidates(SINCE, 0)).thenReturn(List.of(
                new Candidate(1L, 100L, 0), new Candidate(2L, 200L, 0), new Candidate(3L, 300L, 0)));
        assertThat(service.featured(SINCE)).extracting(Candidate::blogId).containsExactly(1L, 2L);
        verify(repository).featuredCandidates(SINCE, 0);
    }

    @Test
    @DisplayName("best(since) = ứng viên đầu tiên; rỗng khi không có bài đạt điểm")
    void bestIsTheFirstCandidate() {
        Instant monthAgo = SINCE.minus(Duration.ofDays(23));
        when(repository.featuredCandidates(monthAgo, 10)).thenReturn(List.of(
                new Candidate(7L, 100L, 50), new Candidate(8L, 200L, 40)));

        assertThat(service.best(monthAgo)).map(Candidate::blogId).contains(7L);
        assertThat(service.best(SINCE)).isEmpty();               // the mock answers an empty list

        verify(repository).featuredCandidates(monthAgo, 10);
        verify(repository).featuredCandidates(SINCE, 10);
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("Chỉ đọc: không gọi gì ngoài featuredCandidates")
    void onlyReadsTheCandidates() {
        service.featured(SINCE);
        service.featured(SINCE.minus(Duration.ofDays(23)));
        service.best(SINCE);

        verify(repository, org.mockito.Mockito.times(2)).featuredCandidates(SINCE, 10);
        verify(repository).featuredCandidates(SINCE.minus(Duration.ofDays(23)), 10);
        verifyNoMoreInteractions(repository);
    }

    private void settings(int topN, int minScore) {
        when(settings.getInt(SystemSettings.FEATURED_TOP_N, FeaturedPostService.DEFAULT_TOP_N)).thenReturn(topN);
        when(settings.getInt(SystemSettings.FEATURED_MIN_SCORE, FeaturedPostService.DEFAULT_MIN_SCORE))
                .thenReturn(minScore);
    }
}
