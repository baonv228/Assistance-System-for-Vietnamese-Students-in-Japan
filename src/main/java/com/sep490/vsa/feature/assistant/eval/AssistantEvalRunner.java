package com.sep490.vsa.feature.assistant.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.vsa.feature.assistant.AssistantDtos;
import com.sep490.vsa.feature.assistant.AssistantService;
import com.sep490.vsa.feature.assistant.ai.AssistantLlm;
import com.sep490.vsa.feature.assistant.ai.EmbeddingClient;
import com.sep490.vsa.feature.assistant.ai.LlmException;
import com.sep490.vsa.feature.assistant.knowledge.Chunker;
import com.sep490.vsa.feature.assistant.knowledge.HybridRetriever;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeIndex;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeIndexService;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeRepository;
import com.sep490.vsa.feature.assistant.knowledge.KnowledgeSearchEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The online evaluation of "Trợ lý Senpai" (profile {@code rag-eval} only; started with
 * {@code spring-boot:run -Dspring-boot.run.profiles=local,rag-eval}). Once the application is ready it
 * <ol>
 *   <li>checks the dataset against the snapshot and runs the offline evaluation (always in the report);</li>
 *   <li>refuses any database but a local {@code asvsj_eval…} one, then replaces its guides and FAQ with the snapshot's
 *       and synchronises the knowledge base (Gemini embeddings when the key is set);</li>
 *   <li>asks every question: the retrieval measures through {@code HybridRetriever.search}, the answer through
 *       {@code AssistantService.preview}, the deterministic checks and, when the model is on, the judge;</li>
 *   <li>writes {@code target/assistant/eval-results.json} and the generated part of
 *       {@code docs/assistant/evaluation.md}, then ends the application.</li>
 * </ol>
 * Gemini requests are paced below the configured rates ({@link EvalClients}); the run stops cleanly (partial report)
 * after {@code max-busy} BUSY answers in a row or before it would pass {@code max-requests}.
 */
@Component
@Profile("rag-eval")
public class AssistantEvalRunner {

    private static final Logger log = LoggerFactory.getLogger(AssistantEvalRunner.class);
    /**
     * Model requests one question needs before the judge: the answer. The question's embedding (two for a follow-up)
     * is added when embeddings use Gemini; the judge is skipped, not the question, when the cap is near.
     */
    static final int ANSWER_REQUESTS = 1;
    private static final Pattern JDBC_HOST = Pattern.compile("^jdbc:mysql://([^/?]+)");
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    static final String EVAL_DATABASE_PREFIX = "asvsj_eval";

    private final ConfigurableApplicationContext context;
    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final KnowledgeIndexService index;
    private final KnowledgeRepository repository;
    private final HybridRetriever retriever;
    private final AssistantService assistant;
    private final EmbeddingClient embeddings;
    private final AssistantLlm llm;
    private final ObjectMapper json;

    private final Path snapshotFile;
    private final Path questionsFile;
    private final Path reportFile;
    private final Path resultsFile;
    private final boolean judgeWanted;
    private final int maxRequests;
    private final long busyWaitMs;
    private final int maxBusy;
    private final boolean exitWhenDone;

    public AssistantEvalRunner(ConfigurableApplicationContext context, DataSource dataSource, JdbcTemplate jdbc,
                               PlatformTransactionManager transactions, KnowledgeIndexService index,
                               KnowledgeRepository repository, HybridRetriever retriever, AssistantService assistant,
                               EmbeddingClient embeddings, AssistantLlm llm, ObjectMapper json,
                               @Value("${app.assistant.eval.snapshot:src/test/resources/assistant/live-kb-snapshot.json}") String snapshotFile,
                               @Value("${app.assistant.eval.questions:src/test/resources/assistant/eval/questions.json}") String questionsFile,
                               @Value("${app.assistant.eval.report:docs/assistant/evaluation.md}") String reportFile,
                               @Value("${app.assistant.eval.results:target/assistant/eval-results.json}") String resultsFile,
                               @Value("${app.assistant.eval.judge:true}") boolean judgeWanted,
                               @Value("${app.assistant.eval.max-requests:300}") int maxRequests,
                               @Value("${app.assistant.eval.busy-wait-ms:130000}") long busyWaitMs,
                               @Value("${app.assistant.eval.max-busy:3}") int maxBusy,
                               @Value("${app.assistant.eval.exit:true}") boolean exitWhenDone) {
        this.context = context;
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.index = index;
        this.repository = repository;
        this.retriever = retriever;
        this.assistant = assistant;
        this.embeddings = embeddings;
        this.llm = llm;
        this.json = json;
        this.snapshotFile = Path.of(snapshotFile);
        this.questionsFile = Path.of(questionsFile);
        this.reportFile = Path.of(reportFile);
        this.resultsFile = Path.of(resultsFile);
        this.judgeWanted = judgeWanted;
        this.maxRequests = maxRequests;
        this.busyWaitMs = busyWaitMs;
        this.maxBusy = Math.max(1, maxBusy);
        this.exitWhenDone = exitWhenDone;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        Thread thread = new Thread(this::runAndExit, "rag-eval");
        thread.setDaemon(false);
        thread.start();
    }

    private void runAndExit() {
        int code;
        try {
            code = run() ? 0 : 1;
        } catch (RuntimeException | IOException e) {
            log.error("RAG evaluation failed", e);
            code = 2;
        }
        if (exitWhenDone) {
            int exit = code;
            System.exit(SpringApplication.exit(context, () -> exit));
        }
    }

    /** One run; false when it could not start (dataset invalid, wrong database). */
    boolean run() throws IOException {
        String startedAt = Instant.now().toString();
        Counters counted = new Counters(EvalClients.CountingEmbeddings.of(embeddings),
                EvalClients.CountingLlm.of(llm));
        EvalSnapshot snapshot = EvalSnapshot.read(snapshotFile);
        EvalDataset dataset = EvalDataset.read(questionsFile);
        List<String> problems = DatasetValidator.problems(dataset, snapshot);
        if (!problems.isEmpty()) {
            log.error("RAG evaluation: the dataset does not match the snapshot ({} problems):\n  {}", problems.size(),
                    String.join("\n  ", problems));
            return false;
        }
        log.info("RAG evaluation: {} questions, snapshot of {} ({} guides, {} FAQ)", dataset.questions().size(),
                snapshot.fetchedAt(), snapshot.guides().size(), snapshot.faqs().size());

        OfflineEvaluation.Result offline = OfflineEvaluation.run(dataset, snapshot);
        log.info("RAG evaluation: offline hybrid hit@3 {}, MRR {}", offline.summary().methods().get("HYBRID").hit3(),
                offline.summary().methods().get("HYBRID").mrr());

        String database = checkDatabase();
        log.info("RAG evaluation: database {} (local) is replaced by the snapshot", database);
        Map<String, Long> usageBefore = usage();
        List<String> warnings = new ArrayList<>();

        EvalKnowledgeLoader.Loaded loaded = EvalKnowledgeLoader.load(jdbc, transactions, snapshot);
        warnings.addAll(loaded.warnings());
        warnings.addAll(compareWithSnapshot(snapshot));
        Integer manuals = jdbc.queryForObject(
                "SELECT COUNT(*) FROM kb_documents WHERE source_type = 'MANUAL' AND status = 'ACTIVE'", Integer.class);
        if (manuals != null && manuals > 0) {
            warnings.add(manuals + " tài liệu MANUAL đang ACTIVE trong cơ sở dữ liệu đánh giá cũng được lập chỉ mục");
        }

        KnowledgeIndex.SyncReport sync = index.syncNow();
        String syncText = String.format(Locale.ROOT, "%d tài liệu, %d đoạn (%d đoạn có vector); đoạn thêm %d, đổi %d,"
                        + " xóa %d; %d ms%s", sync.documents(), sync.chunks(), sync.embedded(), sync.added(),
                sync.changed(), sync.removed(), sync.millis(), sync.error() == null ? "" : "; lỗi: " + sync.error());
        log.info("RAG evaluation: knowledge base synchronised: {}", syncText);
        if (sync.error() != null) {
            warnings.add("Đồng bộ kho báo lỗi: " + sync.error());
        }
        KnowledgeSearchEngine engine = index.engine();
        if (embeddings.aiEnabled() && !engine.acceptsQueryVectorsOf(embeddings.model())) {
            warnings.add("Kho chưa có vector của " + embeddings.model() + " (embedding lỗi khi đồng bộ?): truy hồi"
                    + " online chỉ dùng từ khóa");
        }
        boolean judgeOn = judgeWanted && llm.aiEnabled();
        EvalJudge judge = judgeOn ? new EvalJudge(llm, json) : null;
        RetrievalEvaluation.Probe probe = probe();
        FollowUpRule followUps = FollowUpRule.assistants();
        if (!followUps.exact()) {
            warnings.add("Không đọc được quy tắc câu hỏi tiếp nối của AssistantService (followUp): truy hồi coi mọi câu"
                    + " có câu trước là câu tiếp nối");
        }

        List<EvalRun.QuestionRecord> records = new ArrayList<>();
        String stopReason = null;
        int busyInRow = 0;
        int done = 0;
        for (EvalDataset.Question q : dataset.questions()) {
            int needed = (embeddings.aiEnabled() ? (q.hasPrevious() ? 2 : 1) : 0)
                    + (llm.aiEnabled() ? ANSWER_REQUESTS : 0);
            if (counted.requests() + needed > maxRequests) {
                stopReason = "đã dùng " + counted.requests() + " yêu cầu Gemini, giới hạn " + maxRequests
                        + " (app.assistant.eval.max-requests)";
                break;
            }
            Asked asked = ask(q, probe, followUps, judge, counted);
            records.add(asked.record());
            done++;
            if (asked.busy()) {
                busyInRow++;
                if (busyInRow >= maxBusy) {
                    stopReason = "Gemini báo bận " + busyInRow + " lần liên tiếp";
                    break;
                }
            } else {
                busyInRow = 0;
            }
            EvalRun.QuestionRecord r = asked.record();
            log.info("RAG evaluation [{}/{}] {} {}: {}{}", done, dataset.questions().size(), r.id(), r.category(),
                    r.skipped() != null ? "skipped (" + r.skipped() + ")"
                            : r.answerType() + (r.checks().passed() ? " ✓" : " ✗"),
                    r.retrieval() == null ? "" : ", hybrid rank " + r.retrieval().hybridRank());
        }
        if (stopReason != null) {
            log.warn("RAG evaluation stopped early: {}", stopReason);
        }

        List<RetrievalEvaluation.QuestionResult> online = records.stream().map(EvalRun.QuestionRecord::retrieval)
                .filter(Objects::nonNull).toList();
        String vectorModel = engine.vectorModel() != null ? engine.vectorModel() : embeddings.model();
        RetrievalEvaluation.Summary onlineSummary = online.isEmpty() ? null
                : RetrievalEvaluation.summarize(vectorModel, online, retriever.settings(engine),
                OfflineEvaluation.thresholdsFor(vectorModel));
        EvalRun.AnswerSummary answers = EvalRun.AnswerSummary.of(records);
        Map<String, Long> requests = delta(usageBefore, usage());
        EvalRun.Result result = new EvalRun.Result(startedAt, Instant.now().toString(), snapshot.fetchedAt(),
                dataset.questions().size(), embeddings.aiEnabled(), llm.aiEnabled(), vectorModel, llm.model(),
                judgeOn, stopReason, done, offline, onlineSummary, answers, records, requests, counted.requests(),
                syncText, List.copyOf(warnings));
        write(result, dataset);
        return true;
    }

    // ================================================================ one question

    private record Asked(EvalRun.QuestionRecord record, boolean busy) {
    }

    private Asked ask(EvalDataset.Question q, RetrievalEvaluation.Probe probe, FollowUpRule followUps, EvalJudge judge,
                      Counters counted) {
        String asked = q.asked();
        try {
            RetrievalEvaluation.Probed probed = retrieve(q, probe, followUps, counted);
            if (probed == null) {
                return new Asked(skipped(q, null, "BUSY (embedding câu hỏi)"), true);
            }
            long started = System.nanoTime();
            AssistantDtos.Message answer = preview(q);
            if ("BUSY".equals(answer.answerType()) && counted.requests() + 1 > maxRequests) {
                return new Asked(skipped(q, probed.result(), "BUSY (mô hình trả lời), hết hạn mức yêu cầu"), true);
            }
            if ("BUSY".equals(answer.answerType())) {
                log.warn("RAG evaluation {}: the model is busy, waiting {} s", q.id(), busyWaitMs / 1000);
                pause();
                started = System.nanoTime();
                answer = preview(q);
                if ("BUSY".equals(answer.answerType())) {
                    return new Asked(skipped(q, probed.result(), "BUSY (mô hình trả lời)"), true);
                }
            }
            long millis = (System.nanoTime() - started) / 1_000_000;
            List<String> cited = new ArrayList<>(new LinkedHashSet<>(answer.citations().stream()
                    .map(c -> EvalText.docKeyOfLink(c.sourceType(), c.link())).filter(Objects::nonNull).toList()));
            AnswerChecks.Result checks = AnswerChecks.check(q, answer.answerType(), answer.text(), answer.emergency(),
                    cited, new LinkedHashSet<>(probed.result().top5()));
            EvalRun.Verdict verdict = null;
            String judgeError = null;
            if (judge != null && "ANSWERED".equals(answer.answerType()) && counted.requests() + 1 > maxRequests) {
                judgeError = "bỏ qua: hết hạn mức " + maxRequests + " yêu cầu (app.assistant.eval.max-requests)";
            } else if (judge != null && "ANSWERED".equals(answer.answerType())) {
                try {
                    String judged = q.hasPrevious()
                            ? "(Câu hỏi trước: " + EvalText.normalizeQuestion(q.previous()) + ")" + EvalText.LINE + asked
                            : asked;
                    verdict = judgeOnce(judge, probed, judged, answer.text(), counted);
                } catch (LlmException e) {
                    judgeError = e.kind() + ": " + e.getMessage();
                }
            }
            return new Asked(new EvalRun.QuestionRecord(q.id(), q.category(), q.question(), q.previous(), asked,
                    q.expectedAnswerType(), q.expectedEmergency(), q.expectedSources(), probed.result(),
                    answer.answerType(), answer.emergency(), answer.text(), cited, checks, verdict, judgeError, millis,
                    null), false);
        } catch (RuntimeException e) {
            log.warn("RAG evaluation {}: {}", q.id(), e.toString());
            return new Asked(skipped(q, null, "lỗi: " + e.getClass().getSimpleName() + ": " + e.getMessage()), false);
        }
    }

    /** {@code AssistantService.preview}, with the question before it for a follow-up. */
    private AssistantDtos.Message preview(EvalDataset.Question q) {
        return q.hasPrevious() ? assistant.preview(q.question(), q.previous()) : assistant.preview(q.question());
    }

    /** The retrieval measures; null when the question's embedding stayed BUSY after one wait. */
    private RetrievalEvaluation.Probed retrieve(EvalDataset.Question q, RetrievalEvaluation.Probe probe,
                                                FollowUpRule followUps, Counters counted) {
        for (int attempt = 0; attempt < 2; attempt++) {
            long failures = counted.embeddings().failures();
            RetrievalEvaluation.Probed probed = RetrievalEvaluation.evaluate(q, probe, followUps);
            if (counted.embeddings().failures() == failures) {
                return probed;
            }
            if (attempt == 0) {
                log.warn("RAG evaluation {}: the question's embedding failed ({}), waiting {} s", q.id(),
                        counted.embeddings().lastFailure(), busyWaitMs / 1000);
                pause();
            }
        }
        return null;
    }

    private EvalRun.Verdict judgeOnce(EvalJudge judge, RetrievalEvaluation.Probed probed, String asked,
                                      String answer, Counters counted) {
        try {
            return judge.judge(probed.passages(), asked, answer);
        } catch (LlmException e) {
            if (e.kind() != LlmException.Kind.BUSY || counted.requests() + 1 > maxRequests) {
                throw e;
            }
            pause();
            return judge.judge(probed.passages(), asked, answer);
        }
    }

    private static EvalRun.QuestionRecord skipped(EvalDataset.Question q, RetrievalEvaluation.QuestionResult retrieval,
                                                  String why) {
        return new EvalRun.QuestionRecord(q.id(), q.category(), q.question(), q.previous(), q.asked(),
                q.expectedAnswerType(), q.expectedEmergency(), q.expectedSources(), retrieval, null, false, null,
                List.of(), null, null, null, 0, why);
    }

    private void pause() {
        try {
            Thread.sleep(busyWaitMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    private RetrievalEvaluation.Probe probe() {
        return new RetrievalEvaluation.Probe() {
            @Override
            public KnowledgeSearchEngine engine() {
                return index.engine();
            }

            @Override
            public KnowledgeSearchEngine.Settings settings() {
                return retriever.settings(index.engine());
            }

            @Override
            public KnowledgeSearchEngine.Outcome hybrid(String query, int topK) {
                return retriever.search(query, topK);
            }

            @Override
            public float[] queryVector(String query) {
                if (!index.engine().acceptsQueryVectorsOf(embeddings.model())) {
                    return null;
                }
                try {
                    return embeddings.embedQuery(query);
                } catch (LlmException e) {
                    return null;
                }
            }
        };
    }

    /** Both wrappers, for the request count. */
    private record Counters(EvalClients.CountingEmbeddings embeddings, EvalClients.CountingLlm llm) {

        long requests() {
            return embeddings.requests() + llm.requests();
        }
    }

    // ================================================================ database

    /** The database name, after checking it is a local {@value #EVAL_DATABASE_PREFIX}… database. */
    String checkDatabase() {
        try (Connection connection = dataSource.getConnection()) {
            String url = connection.getMetaData().getURL();
            String catalog = connection.getCatalog();
            String host = hostOf(url);
            if (host == null || !LOCAL_HOSTS.contains(host.toLowerCase(Locale.ROOT))
                    || catalog == null || !catalog.startsWith(EVAL_DATABASE_PREFIX)) {
                throw new IllegalStateException("Refusing to replace the guides and FAQ of database '" + catalog
                        + "' on host '" + host + "': the evaluation only runs on a local " + EVAL_DATABASE_PREFIX
                        + "… database (profile rag-eval)");
            }
            return catalog;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read the database connection", e);
        }
    }

    /** The single host of a MySQL JDBC URL ("localhost", "[::1]"); null when there are several or none. */
    static String hostOf(String url) {
        if (url == null) {
            return null;
        }
        Matcher m = JDBC_HOST.matcher(url.strip());
        if (!m.find()) {
            return null;
        }
        String hosts = m.group(1);
        if (hosts.contains(",") || hosts.contains("@") || hosts.contains("(")) {
            return null;
        }
        if (hosts.startsWith("[")) {
            int end = hosts.indexOf(']');
            return end < 0 ? null : hosts.substring(0, end + 1);
        }
        int colon = hosts.indexOf(':');
        return colon < 0 ? hosts : hosts.substring(0, colon);
    }

    /** The documents the database now gives the index, compared with the snapshot's. */
    private List<String> compareWithSnapshot(EvalSnapshot snapshot) {
        Map<String, Chunker.Document> expected = snapshot.documentsByKey();
        Map<String, Chunker.Document> actual = new LinkedHashMap<>();
        repository.publishedGuides().stream().map(Chunker::guide).filter(Objects::nonNull)
                .forEach(d -> actual.put(EvalText.docKey(d.sourceType(), d.sourceId()), d));
        repository.publishedFaqs().stream().map(Chunker::faq).filter(Objects::nonNull)
                .forEach(d -> actual.put(EvalText.docKey(d.sourceType(), d.sourceId()), d));
        List<String> differences = new ArrayList<>();
        for (Map.Entry<String, Chunker.Document> e : expected.entrySet()) {
            Chunker.Document a = actual.get(e.getKey());
            if (a == null) {
                differences.add(e.getKey() + " không có trong cơ sở dữ liệu đánh giá");
            } else if (!a.equals(e.getValue())) {
                differences.add(e.getKey() + " trong cơ sở dữ liệu khác snapshot");
            }
        }
        actual.keySet().stream().filter(k -> !expected.containsKey(k))
                .forEach(k -> differences.add(k + " có trong cơ sở dữ liệu nhưng không có trong snapshot"));
        return differences;
    }

    /** api_usage summed over all days, by service. */
    private Map<String, Long> usage() {
        Map<String, Long> usage = new TreeMap<>();
        jdbc.query("SELECT service, SUM(amount) FROM api_usage GROUP BY service",
                rs -> {
                    usage.put(rs.getString(1), rs.getBigDecimal(2).longValue());
                });
        return usage;
    }

    static Map<String, Long> delta(Map<String, Long> before, Map<String, Long> after) {
        Map<String, Long> grown = new TreeMap<>();
        after.forEach((service, count) -> {
            long d = count - before.getOrDefault(service, 0L);
            if (d != 0) {
                grown.put(service, d);
            }
        });
        return grown;
    }

    // ================================================================ output

    private void write(EvalRun.Result result, EvalDataset dataset) throws IOException {
        Path results = resultsFile.toAbsolutePath();
        Files.createDirectories(results.getParent());
        json.writerWithDefaultPrettyPrinter().writeValue(results.toFile(), result);
        Path report = reportFile.toAbsolutePath();
        Files.createDirectories(report.getParent());
        String document = Files.exists(report) ? Files.readString(report, StandardCharsets.UTF_8) : "";
        String updated = EvalReport.replaceGenerated(document, EvalReport.generated(result, dataset));
        if (document.contains("\r\n")) {
            updated = updated.replace("\r\n", "\n").replace("\n", "\r\n");
        }
        Files.writeString(report, updated, StandardCharsets.UTF_8);
        log.info("RAG evaluation written: {} and {}", results, report);
    }
}
