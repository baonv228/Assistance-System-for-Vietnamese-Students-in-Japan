package com.sep490.vsa.feature.assistant.eval;

import com.sep490.vsa.feature.assistant.knowledge.LiveKbSnapshot;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The evaluation dataset ({@code src/test/resources/assistant/eval/questions.json}) against the snapshot of the live
 * knowledge base: every expected source exists and every {@code mustInclude} fact stands in one of them, so the dataset
 * cannot drift from the snapshot unnoticed. Also checks the validator itself on broken items.
 */
class EvalDatasetTest {

    static final String QUESTIONS = "/assistant/eval/questions.json";

    static EvalDataset dataset() {
        try (InputStream in = EvalDatasetTest.class.getResourceAsStream(QUESTIONS)) {
            assertThat(in).as(QUESTIONS).isNotNull();
            return EvalDataset.read(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static EvalSnapshot snapshot() {
        try (InputStream in = EvalDatasetTest.class.getResourceAsStream(LiveKbSnapshot.RESOURCE)) {
            assertThat(in).as(LiveKbSnapshot.RESOURCE).isNotNull();
            return EvalSnapshot.read(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void datasetMatchesTheSnapshot() {
        assertThat(DatasetValidator.problems(dataset(), snapshot())).isEmpty();
    }

    @Test
    void datasetCoversEveryCategory() {
        EvalDataset dataset = dataset();
        assertThat(dataset.questions()).hasSizeBetween(DatasetValidator.MIN_QUESTIONS, DatasetValidator.MAX_QUESTIONS);
        Map<EvalDataset.Category, Integer> counts = new EnumMap<>(EvalDataset.Category.class);
        dataset.questions().forEach(q -> counts.merge(q.category(), 1, Integer::sum));
        assertThat(counts.keySet()).containsExactlyInAnyOrder(EvalDataset.Category.values());
        assertThat(counts.values()).allMatch(n -> n >= DatasetValidator.MIN_PER_CATEGORY);
        long unaccented = dataset.questions().stream()
                .filter(q -> q.category() == EvalDataset.Category.NO_ACCENT)
                .filter(q -> q.question().chars().allMatch(c -> c < 128)).count();
        assertThat(unaccented).as("NO_ACCENT questions typed without accents").isGreaterThanOrEqualTo(5);
        long japanese = dataset.questions().stream()
                .filter(q -> q.category() == EvalDataset.Category.JAPANESE_TERMS)
                .filter(q -> q.question().codePoints().anyMatch(c -> Character.UnicodeScript.of(c)
                        == Character.UnicodeScript.HAN || Character.UnicodeScript.of(c)
                        == Character.UnicodeScript.KATAKANA || Character.UnicodeScript.of(c)
                        == Character.UnicodeScript.HIRAGANA)).count();
        assertThat(japanese).as("JAPANESE_TERMS questions with Japanese script").isGreaterThanOrEqualTo(5);
        assertThat(dataset.questions().stream().filter(q -> q.category() == EvalDataset.Category.MULTI_SOURCE))
                .allMatch(q -> q.expectedSources().size() >= 2);
    }

    /** The test's own reading of the snapshot and the runner's give the very same documents. */
    @Test
    void snapshotReadsAsTheTestsReadIt() {
        assertThat(snapshot().documents()).isEqualTo(LiveKbSnapshot.load().documents());
    }

    @Test
    void validatorCatchesBrokenItems() {
        EvalSnapshot snapshot = snapshot();
        List<EvalDataset.Question> questions = new ArrayList<>(dataset().questions());
        EvalDataset.Question first = questions.get(0);
        questions.set(0, new EvalDataset.Question(first.id(), first.category(), first.question(), null,
                List.of("GUIDE:999999"), List.of("không có trong tài liệu nào"), List.of(), "ANSWERED", false));
        questions.add(new EvalDataset.Question(first.id(), EvalDataset.Category.OUT_OF_SCOPE, "Nấu phở thế nào?",
                null, List.of("FAQ:1"), List.of(), List.of(), "NOT_FOUND", false));
        questions.add(new EvalDataset.Question("X1", EvalDataset.Category.FOLLOW_UP, "Còn ở Osaka?", null,
                List.of("FAQ:1"), List.of("x"), List.of(), "ANSWERED", false));
        questions.add(new EvalDataset.Question("X2", EvalDataset.Category.EMERGENCY, "Cháy nhà!", null, List.of(),
                List.of(), List.of(), "NOT_FOUND", false));
        questions.add(new EvalDataset.Question("X3", null, "?", "trước", List.of(), List.of(), List.of(" "),
                "MAYBE", false));
        List<String> problems = DatasetValidator.problems(new EvalDataset(1, "", questions), snapshot);
        assertThat(problems).anyMatch(p -> p.contains("GUIDE:999999 is not in the snapshot"))
                .anyMatch(p -> p.contains("không có trong tài liệu nào") && p.contains("stands in none"))
                .anyMatch(p -> p.contains("the id is used twice"))
                .anyMatch(p -> p.contains("a NOT_FOUND question has no expectedSources"))
                .anyMatch(p -> p.startsWith("X1") && p.contains("needs 'previous'"))
                .anyMatch(p -> p.startsWith("X2") && p.contains("expects expectedEmergency true"))
                .anyMatch(p -> p.startsWith("X3") && p.contains("unknown category"))
                .anyMatch(p -> p.startsWith("X3") && p.contains("2–500 characters"))
                .anyMatch(p -> p.startsWith("X3") && p.contains("ANSWERED or NOT_FOUND"))
                .anyMatch(p -> p.startsWith("X3") && p.contains("only FOLLOW_UP questions have 'previous'"))
                .anyMatch(p -> p.startsWith("X3") && p.contains("empty mustNotInclude"));
    }

    @Test
    void validatorWantsEnoughQuestions() {
        List<EvalDataset.Question> few = dataset().questions().subList(0, 10);
        assertThat(DatasetValidator.problems(new EvalDataset(1, "", few), snapshot()))
                .anyMatch(p -> p.contains("holds 10 questions"))
                .anyMatch(p -> p.startsWith("Category ") && p.contains("fewer than"));
    }
}
