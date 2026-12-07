package com.sep490.vsa.feature.quest;

import com.sep490.vsa.feature.quest.QuestDeck.Entry;
import com.sep490.vsa.feature.quest.QuestDeck.Mark;
import com.sep490.vsa.feature.quest.QuestDeck.Selection;
import com.sep490.vsa.feature.quest.QuestInterests.Interest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The choice of a day's entries (QUEST_DAILY_DECK.md section 3) on a library given by hand: the 3 phrases to listen to
 * first (interests' PHRASE, then their VOCAB, then the rest of the library), then the deck of 10 without them
 * (interests' "Chưa thuộc", new, "Đã thuộc", then the rest), the interests taking turns, small libraries, the seed.
 */
class QuestDeckUnitTest {

    private static final QuestGroup SHOP = new QuestGroup("topic", "shop");
    private static final QuestGroup BANK = new QuestGroup("category", "bank");
    private static final QuestGroup TRAIN = new QuestGroup("topic", "train");
    private static final QuestGroup OTHER = new QuestGroup("category", "other");
    private static final Interest MUA_SAM = new Interest("Mua sắm", 6, true, List.of(SHOP));
    private static final Interest NGAN_HANG = new Interest("Ngân hàng và tiền", 4, false, List.of(BANK));
    private static final long SEED = QuestGenerator.seed(7, LocalDate.of(2026, 12, 1));

    /** Builds entries with ids from 1 up, so a test can name what it expects. */
    private static final class Library {
        private final List<Entry> entries = new ArrayList<>();

        Set<Long> add(int count, boolean phrase, Mark mark, QuestGroup... groups) {
            Set<Long> ids = new HashSet<>();
            for (int i = 0; i < count; i++) {
                long id = entries.size() + 1;
                entries.add(new Entry(id, phrase, Set.of(groups), mark));
                ids.add(id);
            }
            return ids;
        }
    }

    @Test
    void phrasesToListenToComeFromTheInterestsSentencesNotLearnedFirst() {
        Library lib = new Library();
        Set<Long> learnedSentences = lib.add(5, true, Mark.LEARNED, SHOP);
        Set<Long> words = lib.add(5, false, Mark.NEW, SHOP);
        Set<Long> sentences = lib.add(3, true, Mark.LEARNING, SHOP);
        Set<Long> elsewhere = lib.add(20, true, Mark.NEW, OTHER);

        Selection s = QuestDeck.choose(lib.entries, List.of(MUA_SAM), 3, 10, SEED);

        assertThat(s.listen().ids()).containsExactlyInAnyOrderElementsOf(sentences);
        assertThat(s.listen().interests()).containsExactly("Mua sắm");
        // Next in line: the sentences already learnt, still before any word or the rest of the library
        Selection two = QuestDeck.choose(lib.entries, List.of(MUA_SAM), 5, 0, SEED);
        assertThat(two.listen().ids()).containsAll(sentences).hasSize(5);
        assertThat(learnedSentences).containsAll(two.listen().ids().stream().filter(id -> !sentences.contains(id))
                .toList());
        assertThat(words).doesNotContainAnyElementsOf(two.listen().ids());
        assertThat(elsewhere).doesNotContainAnyElementsOf(two.listen().ids());
    }

    @Test
    void wordsOfTheInterestsComeBeforeSentencesOfTheRestOfTheLibrary() {
        Library lib = new Library();
        Set<Long> learnedWord = lib.add(1, false, Mark.LEARNED, SHOP);
        Set<Long> word = lib.add(1, false, Mark.NEW, SHOP);
        Set<Long> sentence = lib.add(1, true, Mark.LEARNED, SHOP);
        Set<Long> elsewhere = lib.add(5, true, Mark.NEW, OTHER);

        Selection s = QuestDeck.choose(lib.entries, List.of(MUA_SAM), 3, 0, SEED);

        assertThat(s.listen().ids()).containsExactly(sentence.iterator().next(), word.iterator().next(),
                learnedWord.iterator().next());
        assertThat(elsewhere).doesNotContainAnyElementsOf(s.listen().ids());
    }

    @Test
    void theRestOfTheLibraryGivesSentencesBeforeWordsAndWhatIsNotLearnedFirst() {
        Library lib = new Library();
        Set<Long> learnedSentence = lib.add(1, true, Mark.LEARNED, OTHER);
        Set<Long> word = lib.add(2, false, Mark.NEW, OTHER);
        Set<Long> sentence = lib.add(1, true, Mark.NEW, OTHER);

        Selection s = QuestDeck.choose(lib.entries, List.of(), 3, 0, SEED);

        assertThat(s.listen().ids().subList(0, 2)).containsExactly(sentence.iterator().next(),
                learnedSentence.iterator().next());
        assertThat(word).contains(s.listen().ids().get(2));
        assertThat(s.listen().interests()).as("no interest: no reason").isEmpty();
    }

    @Test
    void theDeckTakesTheInterestsChuaThuocThenNewThenLearnedThenTheRest() {
        Library lib = new Library();
        Set<Long> phrases = lib.add(3, true, Mark.NEW, SHOP);          // listened to
        Set<Long> learned = lib.add(4, false, Mark.LEARNED, SHOP);
        Set<Long> fresh = lib.add(3, false, Mark.NEW, SHOP);
        Set<Long> learning = lib.add(2, false, Mark.LEARNING, SHOP);
        Set<Long> restLearning = lib.add(3, false, Mark.LEARNING, OTHER);

        Selection s = QuestDeck.choose(lib.entries, List.of(MUA_SAM), 3, 10, SEED);

        assertThat(s.listen().ids()).containsExactlyInAnyOrderElementsOf(phrases);
        List<Long> deck = s.deck().ids();
        assertThat(deck).hasSize(10).doesNotContainAnyElementsOf(phrases);
        assertThat(deck.subList(0, 2)).containsExactlyInAnyOrderElementsOf(learning);
        assertThat(deck.subList(2, 5)).containsExactlyInAnyOrderElementsOf(fresh);
        assertThat(deck.subList(5, 9)).containsExactlyInAnyOrderElementsOf(learned);
        assertThat(restLearning).as("the interest's 9 other entries before the rest of the library, even its Chưa thuộc")
                .contains(deck.get(9));

        Library bigger = new Library();
        Set<Long> pool = bigger.add(6, false, Mark.NEW, SHOP);
        Set<Long> restLearned = bigger.add(5, false, Mark.LEARNED, OTHER);
        Set<Long> restFresh = bigger.add(2, false, Mark.NEW, OTHER);
        Set<Long> restLearn = bigger.add(2, false, Mark.LEARNING, OTHER);
        Selection t = QuestDeck.choose(bigger.entries, List.of(MUA_SAM), 3, 10, SEED);
        assertThat(t.listen().ids()).hasSize(3).isSubsetOf(pool);
        List<Long> deck2 = t.deck().ids();
        assertThat(deck2).hasSize(10);
        assertThat(deck2.subList(0, 3)).as("the pool's 3 left").isSubsetOf(pool);
        assertThat(deck2.subList(3, 5)).as("then the rest: Chưa thuộc").containsExactlyInAnyOrderElementsOf(restLearn);
        assertThat(deck2.subList(5, 7)).as("new").containsExactlyInAnyOrderElementsOf(restFresh);
        assertThat(deck2.subList(7, 10)).as("Đã thuộc").isSubsetOf(restLearned);
        assertThat(t.deck().interests()).containsExactly("Mua sắm");
    }

    @Test
    void theInterestsTakeTurnsSoEachShowsInTheDay() {
        Library lib = new Library();
        Set<Long> shop = lib.add(20, true, Mark.NEW, SHOP);
        Set<Long> bank = lib.add(20, true, Mark.NEW, BANK);
        Interest train = new Interest("Đi lại", 2, false, List.of(TRAIN));
        lib.add(20, true, Mark.NEW, TRAIN);

        Selection s = QuestDeck.choose(lib.entries, List.of(NGAN_HANG, MUA_SAM, train), 3, 10, SEED);

        List<Long> listen = s.listen().ids();
        assertThat(bank).contains(listen.get(0));
        assertThat(shop).contains(listen.get(1));
        assertThat(listen.get(2)).isNotIn(bank).isNotIn(shop);
        assertThat(s.listen().interests()).containsExactly("Ngân hàng và tiền", "Mua sắm", "Đi lại");
        List<Long> deck = s.deck().ids();
        for (int i = 0; i < deck.size(); i++) {
            Set<Long> expected = i % 3 == 0 ? bank : i % 3 == 1 ? shop : null;
            if (expected != null) {
                assertThat(expected).as("deck[%d]", i).contains(deck.get(i));
            } else {
                assertThat(deck.get(i)).as("deck[%d]", i).isNotIn(bank).isNotIn(shop);
            }
        }
        assertThat(s.deck().interests()).containsExactly("Ngân hàng và tiền", "Mua sắm", "Đi lại");
    }

    @Test
    void anInterestWithEveryGroupCountsAndOnlyThoseThatGaveAreNamed() {
        Library lib = new Library();
        Interest twoGroups = new Interest("Mua sắm", 6, true, List.of(SHOP, BANK));
        Set<Long> shop = lib.add(2, true, Mark.NEW, SHOP);
        Set<Long> bank = lib.add(2, true, Mark.NEW, BANK);
        Interest empty = new Interest("Đi lại", 2, false, List.of(TRAIN));
        lib.add(20, false, Mark.NEW, OTHER);

        Selection s = QuestDeck.choose(lib.entries, List.of(empty, twoGroups), 4, 4, SEED);

        Set<Long> all = new HashSet<>(shop);
        all.addAll(bank);
        assertThat(s.listen().ids()).as("every group of the interest, not only its first")
                .containsExactlyInAnyOrderElementsOf(all);
        assertThat(s.listen().interests()).as("Đi lại gave nothing").containsExactly("Mua sắm");
        assertThat(s.deck().interests()).as("the pool is used up by the phrases: the rest of the library").isEmpty();
        assertThat(s.deck().ids()).doesNotContainAnyElementsOf(all).hasSize(4);
    }

    @Test
    void aSmallInterestPoolIsFilledFromTheRestOfTheLibrary() {
        Library lib = new Library();
        Set<Long> pool = lib.add(4, true, Mark.NEW, SHOP);
        Set<Long> rest = lib.add(30, true, Mark.NEW, OTHER);

        Selection s = QuestDeck.choose(lib.entries, List.of(MUA_SAM), 3, 10, SEED);

        assertThat(s.listen().ids()).isSubsetOf(pool);
        assertThat(s.deck().ids()).hasSize(10);
        assertThat(s.deck().ids().get(0)).isIn(pool);
        assertThat(s.deck().ids().subList(1, 10)).isSubsetOf(rest);
        assertThat(s.deck().interests()).containsExactly("Mua sắm");
    }

    @Test
    void aTinyLibraryLowersTheTargetsAndSharesEntriesOnlyWhenItMust() {
        for (int size = 0; size <= 14; size++) {
            Library lib = new Library();
            lib.add(size, size % 2 == 0, Mark.NEW, OTHER);
            Selection s = QuestDeck.choose(lib.entries, List.of(), 3, 10, SEED);
            assertThat(s.listen().ids()).as("size %d", size).hasSize(Math.min(3, size)).doesNotHaveDuplicates();
            assertThat(s.deck().ids()).as("size %d", size).hasSize(Math.min(10, size)).doesNotHaveDuplicates();
            Set<Long> shared = s.deck().ids().stream().filter(s.listen().ids()::contains).collect(Collectors.toSet());
            assertThat(shared).as("size %d: entries in both", size)
                    .hasSize(Math.max(0, Math.min(3, size) + Math.min(10, size) - size));
        }
    }

    @Test
    void aQuestNotPartOfTheDayGetsNothingAndTheOtherKeepsEverything() {
        Library lib = new Library();
        Set<Long> all = lib.add(5, true, Mark.NEW, OTHER);
        Selection deckOnly = QuestDeck.choose(lib.entries, List.of(), 0, 10, SEED);
        assertThat(deckOnly.listen().ids()).isEmpty();
        assertThat(deckOnly.deck().ids()).containsExactlyInAnyOrderElementsOf(all);
        Selection listenOnly = QuestDeck.choose(lib.entries, List.of(), 3, 0, SEED);
        assertThat(listenOnly.deck().ids()).isEmpty();
        assertThat(listenOnly.listen().ids()).hasSize(3);
    }

    @Test
    void theSameSeedGivesTheSameChoiceAndOtherDaysOrMembersOthers() {
        Library lib = new Library();
        lib.add(30, true, Mark.NEW, SHOP);
        lib.add(30, false, Mark.LEARNING, BANK);
        lib.add(60, true, Mark.NEW, OTHER);
        List<Interest> interests = List.of(MUA_SAM, NGAN_HANG);
        Selection first = QuestDeck.choose(lib.entries, interests, 3, 10, SEED);
        List<Entry> reversed = new ArrayList<>(lib.entries);
        java.util.Collections.reverse(reversed);
        assertThat(QuestDeck.choose(reversed, interests, 3, 10, SEED)).as("whatever order the library is read in")
                .isEqualTo(first);
        Set<List<Long>> decks = new HashSet<>();
        Set<List<Long>> listens = new HashSet<>();
        for (int d = 0; d < 10; d++) {
            Selection s = QuestDeck.choose(lib.entries, interests, 3, 10,
                    QuestGenerator.seed(7, LocalDate.of(2026, 12, 1).plusDays(d)));
            decks.add(s.deck().ids());
            listens.add(s.listen().ids());
        }
        for (long user = 1; user <= 10; user++) {
            Selection s = QuestDeck.choose(lib.entries, interests, 3, 10,
                    QuestGenerator.seed(user, LocalDate.of(2026, 12, 1)));
            decks.add(s.deck().ids());
            listens.add(s.listen().ids());
        }
        assertThat(decks).as("20 (member, day) pairs").hasSizeGreaterThan(15);
        assertThat(listens).hasSizeGreaterThan(15);
    }
}
