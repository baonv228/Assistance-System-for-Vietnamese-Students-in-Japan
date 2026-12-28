package com.sep490.vsa.feature.moderation.hold;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.feature.moderation.ContentFilter;
import com.sep490.vsa.feature.moderation.ContentFilter.Finding;
import com.sep490.vsa.feature.moderation.ContentFilter.Level;
import com.sep490.vsa.feature.moderation.ContentFilter.Why;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.mock.mockito.SpyBean;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * The filter finds only the words of the test ({@link #word} is suspicious), whatever the real list holds: these tests
 * are about what happens to content once a word is found, not about finding words ({@link HeldRealWordsFlowTest}).
 */
abstract class HeldMarkerSupport extends HoldTestSupport {

    @SpyBean
    ContentFilter filter;

    private final Map<String, Finding> words = new ConcurrentHashMap<>();
    /** On the list with level REVIEW. */
    String word;

    @BeforeEach
    void theFilterKnowsOneSuspiciousWord() {
        doAnswer(call -> find(call.getArguments())).when(filter).inspect(any(String[].class));
        doAnswer(call -> {
            Optional<Finding> found = find(call.getArguments());
            if (found.isPresent() && found.get().level() == Level.BLOCK) {
                throw ApiException.badRequest("Chưa đăng được: nội dung chứa từ khóa không được phép “"
                        + found.get().keyword() + "”. Hãy sửa rồi gửi lại.");
            }
            return found;
        }).when(filter).screen(any(String[].class));
        word = addWord(Level.REVIEW);
    }

    @AfterEach
    void forgetTheWords() {
        words.keySet().forEach(this::removeWord);
    }

    String addWord(Level level) {
        String letters = UUID.randomUUID().toString().replaceAll("[^a-f]", "") + "xyz";
        String keyword = "ngờ" + letters;
        long id = insert("INSERT INTO banned_keywords (keyword, level) VALUES (?, ?)", keyword, level.name());
        words.put(keyword, new Finding(level, id, keyword, Why.WORD));
        filter.keywordsChanged();
        return keyword;
    }

    void removeWord(String keyword) {
        words.remove(keyword);
        jdbc.update("DELETE FROM banned_keywords WHERE keyword = ?", keyword);
        filter.keywordsChanged();
    }

    void changeLevel(String keyword, Level level) {
        words.computeIfPresent(keyword, (k, f) -> new Finding(level, f.keywordId(), k, f.why()));
        jdbc.update("UPDATE banned_keywords SET level = ? WHERE keyword = ?", level.name(), keyword);
        filter.keywordsChanged();
    }

    private Optional<Finding> find(Object[] texts) {
        for (Level level : new Level[]{Level.BLOCK, Level.REVIEW}) {
            Optional<Finding> found = Arrays.stream(texts).filter(Objects::nonNull).map(Object::toString)
                    .flatMap(text -> words.values().stream().filter(f -> f.level() == level && text.contains(f.keyword())))
                    .findFirst();
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }
}
