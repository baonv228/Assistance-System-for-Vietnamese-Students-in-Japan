package com.sep490.vsa.feature.quest;

import com.sep490.vsa.feature.quest.QuestInterests.Interest;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The entries of a new day's two quests (QUEST_DAILY_DECK.md section 3, user decision 30/11/2026): the 3 phrases of
 * LISTEN_PHRASES ("Nghe 3 câu tiếng Nhật") and the 10 cards of FLASH_REVIEW ("Ôn 10 thẻ ghi nhớ"), both chosen from
 * what the Member is interested in ({@link QuestInterests}: the entries of every "Luyện tập" group of an interest), so
 * the day is about the Member's own topics instead of any card of the library. Chosen once, when the day is made, and
 * kept in the rows' {@code params.phraseIds}; the day never changes afterwards.
 * <ul>
 *   <li>The phrases to listen to first: of the interests' entries, kind PHRASE not "Đã thuộc", then PHRASE "Đã thuộc",
 *       then VOCAB (not "Đã thuộc" first); then the rest of the library in the same order. A sentence is what is worth
 *       listening to, so a word only comes when the interests hold no sentence.</li>
 *   <li>Then the deck, never one of those phrases: of the interests' entries "Chưa thuộc", then without an answer, then
 *       "Đã thuộc"; then the rest of the library in the same order; only a library too small for both quests gives the
 *       deck the phrases to listen to as well. Practising what the Member keeps getting wrong comes first.</li>
 *   <li>Within each step the entries are shuffled by a {@link Random} seeded with (Member, day)
 *       ({@link QuestGenerator#seed}) mixed with a constant of its own for each quest, so a day made again (e.g. the
 *       test-only API clearing it) gives the same entries; the interests take turns in the day's order, one entry each,
 *       so every interest shows in the day and not only the first.</li>
 *   <li>A quest holds as many entries as were found, at most its target: an empty library gives none.</li>
 * </ul>
 */
@Component
class QuestDeck {

    /** Mixed into the day's seed for the phrases to listen to and for the deck: two draws that do not move in step. */
    private static final long LISTEN_SALT = 0x3C6EF372FE94F82BL;
    private static final long DECK_SALT = 0x632BE59BD9B4E019L;

    /** The Member's flash card answer of an entry: "Chưa thuộc", none yet ("Chưa luyện"), or "Đã thuộc". */
    enum Mark {
        LEARNING, NEW, LEARNED
    }

    /**
     * One entry of the library (not deleted): {@code phrase} true for a Mẫu câu (kind PHRASE), false for a Từ vựng; the
     * "Luyện tập" groups it belongs to (its place category and its learning topics); the Member's mark.
     */
    record Entry(long id, boolean phrase, Set<QuestGroup> groups, Mark mark) {
    }

    /**
     * The entries chosen for one quest, in the order chosen (kept as {@code params.phraseIds} and shown in that order),
     * and the names of the interests that gave at least one of them, in the day's order (its reason).
     */
    record Chosen(List<Long> ids, List<String> interests) {

        static final Chosen NONE = new Chosen(List.of(), List.of());
    }

    /** What a day's quests hold: the phrases of LISTEN_PHRASES and the cards of FLASH_REVIEW. */
    record Selection(Chosen listen, Chosen deck) {
    }

    private final QuestRepository repository;

    QuestDeck(QuestRepository repository) {
        this.repository = repository;
    }

    /**
     * The day's entries for the Member: {@code interests} in the order the day follows them (empty = as for a Member
     * without interests: the whole library); a target of 0 = that quest is not part of the day.
     */
    Selection choose(long userId, LocalDate day, List<Interest> interests, int listenTarget, int deckTarget) {
        if (listenTarget <= 0 && deckTarget <= 0) {
            return new Selection(Chosen.NONE, Chosen.NONE);
        }
        return choose(repository.libraryEntries(userId), interests, listenTarget, deckTarget,
                QuestGenerator.seed(userId, day));
    }

    /** {@link #choose(long, LocalDate, List, int, int)} on a library already read; the same seed, the same choice. */
    static Selection choose(Collection<Entry> library, List<Interest> interests, int listenTarget, int deckTarget,
                            long seed) {
        List<Entry> entries = new ArrayList<>(library);
        entries.sort(Comparator.comparingLong(Entry::id));             // a fixed order before every shuffle
        List<Interest> turns = interests == null ? List.of() : interests;

        Picker listen = new Picker(listenTarget, turns, new Random(seed ^ LISTEN_SALT));
        Predicate<Entry> learned = e -> e.mark() == Mark.LEARNED;
        listen.fromInterests(entries, e -> e.phrase() && !learned.test(e));
        listen.fromInterests(entries, e -> e.phrase() && learned.test(e));
        listen.fromInterests(entries, e -> !e.phrase() && !learned.test(e));
        listen.fromInterests(entries, e -> !e.phrase() && learned.test(e));
        listen.fromLibrary(entries, e -> e.phrase() && !learned.test(e));
        listen.fromLibrary(entries, e -> e.phrase() && learned.test(e));
        listen.fromLibrary(entries, e -> !e.phrase() && !learned.test(e));
        listen.fromLibrary(entries, e -> !e.phrase() && learned.test(e));

        Set<Long> toListen = new HashSet<>(listen.ids);
        Picker deck = new Picker(deckTarget, turns, new Random(seed ^ DECK_SALT));
        for (Mark mark : Mark.values()) {
            deck.fromInterests(entries, e -> e.mark() == mark && !toListen.contains(e.id()));
        }
        for (Mark mark : Mark.values()) {
            deck.fromLibrary(entries, e -> e.mark() == mark && !toListen.contains(e.id()));
        }
        for (Mark mark : Mark.values()) {                              // a library too small for both quests
            deck.fromLibrary(entries, e -> e.mark() == mark);
        }
        return new Selection(listen.chosen(), deck.chosen());
    }

    /** Takes entries for one quest, step by step, until its target is reached. */
    private static final class Picker {

        private final int target;
        private final List<Interest> interests;
        private final Random random;
        private final List<Long> ids = new ArrayList<>();
        private final Set<Long> taken = new HashSet<>();
        /** Positions in {@link #interests} of those that gave an entry. */
        private final Set<Integer> gave = new TreeSet<>();

        Picker(int target, List<Interest> interests, Random random) {
            this.target = Math.max(0, target);
            this.interests = interests;
            this.random = random;
        }

        boolean full() {
            return ids.size() >= target;
        }

        /**
         * One step from the interests' entries: each interest's entries of this step shuffled, then the interests take
         * turns in the day's order, one entry each (an entry two interests share goes to the first that takes it).
         */
        void fromInterests(List<Entry> library, Predicate<Entry> step) {
            if (full() || interests.isEmpty()) {
                return;
            }
            List<Deque<Entry>> queues = new ArrayList<>(interests.size());
            for (Interest interest : interests) {
                Set<QuestGroup> groups = new HashSet<>(interest.groups());
                List<Entry> own = library.stream()
                        .filter(e -> !taken.contains(e.id()) && step.test(e))
                        .filter(e -> e.groups().stream().anyMatch(groups::contains))
                        .toList();
                List<Entry> shuffled = new ArrayList<>(own);
                Collections.shuffle(shuffled, random);
                queues.add(new ArrayDeque<>(shuffled));
            }
            boolean any = true;
            while (!full() && any) {
                any = false;
                for (int i = 0; i < queues.size() && !full(); i++) {
                    Deque<Entry> queue = queues.get(i);
                    while (!queue.isEmpty() && taken.contains(queue.peekFirst().id())) {
                        queue.pollFirst();
                    }
                    if (!queue.isEmpty()) {
                        take(queue.pollFirst());
                        gave.add(i);
                        any = true;
                    }
                }
            }
        }

        /** One step from the whole library (what the interests did not give): the entries of this step shuffled. */
        void fromLibrary(List<Entry> library, Predicate<Entry> step) {
            if (full()) {
                return;
            }
            List<Entry> rest = new ArrayList<>(library.stream()
                    .filter(e -> !taken.contains(e.id()) && step.test(e)).toList());
            Collections.shuffle(rest, random);
            for (Entry entry : rest) {
                if (full()) {
                    return;
                }
                take(entry);
            }
        }

        private void take(Entry entry) {
            ids.add(entry.id());
            taken.add(entry.id());
        }

        Chosen chosen() {
            return new Chosen(List.copyOf(ids), gave.stream().map(i -> interests.get(i).name()).toList());
        }
    }
}
