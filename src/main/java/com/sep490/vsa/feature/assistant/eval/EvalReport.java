package com.sep490.vsa.feature.assistant.eval;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Vietnamese report of the evaluation (Markdown): the offline report of the regression test
 * ({@code target/assistant/eval-offline.md}) and the generated part of {@code docs/assistant/evaluation.md}, which the
 * runner writes between the markers {@link #BEGIN} and {@link #END} and leaves the hand-written text around them.
 */
public final class EvalReport {

    public static final String BEGIN = "<!-- eval:begin -->";
    public static final String END = "<!-- eval:end -->";
    /** Examples listed per kind of error (all of them are in eval-results.json). */
    static final int EXAMPLES = 12;

    private EvalReport() {
    }

    // ================================================================ documents

    /** {@code document} with the text between the markers replaced (markers added at the end when missing). */
    public static String replaceGenerated(String document, String generated) {
        String body = BEGIN + "\n" + generated.strip() + "\n" + END;
        String text = document == null ? "" : document;
        int begin = text.indexOf(BEGIN);
        int end = begin < 0 ? -1 : text.indexOf(END, begin);
        if (begin < 0 || end < 0) {
            return text.stripTrailing() + (text.isBlank() ? "" : "\n\n") + body + "\n";
        }
        return text.substring(0, begin) + body + text.substring(end + END.length());
    }

    /** The report of the offline regression test. */
    public static String offline(OfflineEvaluation.Result offline, EvalDataset dataset, String fetchedAt) {
        StringBuilder md = new StringBuilder();
        md.append("# Trợ lý Senpai – đánh giá truy hồi offline\n\n");
        md.append("Snapshot ").append(fetchedAt).append(": ").append(offline.documents()).append(" tài liệu, ")
                .append(offline.passages()).append(" đoạn được lập chỉ mục (").append(offline.duplicates())
                .append(" đoạn trùng nội dung bỏ qua). Embedding offline `").append(offline.summary().embeddingModel())
                .append("`, không gọi mạng.").append(followUpNote(offline.exactFollowUps())).append("\n\n");
        datasetTable(md, dataset);
        md.append("\n## Truy hồi\n\n");
        retrievalTable(md, List.of(new Labelled("Offline", offline.summary())));
        md.append("\n## Theo nhóm câu hỏi (hybrid)\n\n");
        categoryRetrievalTable(md, offline.summary(), null);
        md.append("\n## Ngưỡng tin cậy\n\n");
        confidence(md, offline.summary());
        md.append("\n## Câu không có tài liệu đúng trong 5 đoạn đầu (hybrid)\n\n");
        retrievalMisses(md, offline.results(), Integer.MAX_VALUE);
        return md.toString();
    }

    /** The generated part of docs/assistant/evaluation.md. */
    public static String generated(EvalRun.Result run, EvalDataset dataset) {
        StringBuilder md = new StringBuilder();
        md.append("_Phần dưới đây do `AssistantEvalRunner` viết lại sau mỗi lần chạy; không sửa tay giữa hai dấu"
                + " `eval:begin` / `eval:end`. Số liệu đầy đủ từng câu: `target/assistant/eval-results.json`._\n\n");
        md.append("### Lần chạy\n\n");
        md.append("- Thời gian: ").append(run.startedAt()).append(" → ").append(run.finishedAt()).append('\n');
        md.append("- Snapshot kho kiến thức: senpaioi.com, lấy lúc ").append(run.snapshotFetchedAt()).append('\n');
        md.append("- Câu hỏi đã chạy: ").append(run.questionsRun()).append('/').append(run.questions());
        if (run.stopReason() != null) {
            md.append(" — **dừng sớm**: ").append(run.stopReason()).append(" (kết quả bên dưới là một phần)");
        }
        md.append('\n');
        md.append("- Embedding: `").append(run.embeddingModel()).append('`')
                .append(run.aiEmbeddings() ? " (Gemini)" : " (offline, chưa có khóa Gemini)").append('\n');
        md.append("- Trả lời: ").append(run.aiAnswers() ? "`" + run.answerModel() + "`"
                : "chế độ trích dẫn (không có mô hình)").append('\n');
        md.append("- Giám khảo LLM (độ trung thực): ").append(run.judgeEnabled() ? "bật, cùng mô hình trả lời"
                : "không chạy").append('\n');
        md.append("- Đồng bộ kho: ").append(run.sync()).append('\n');
        md.append("- Câu hỏi tiếp nối:").append(followUpNote(run.offline().exactFollowUps())).append('\n');
        if (!run.aiEmbeddings() || !run.aiAnswers()) {
            md.append("\n> **Chưa có khóa Gemini** (`app.assistant.gemini.api-key`): truy hồi online dùng vector băm"
                    + " offline, câu trả lời là các đoạn trích dẫn, không có giám khảo. Các số liệu Gemini sẽ có khi"
                    + " chạy lại với khóa (xem “Chạy lại”).\n");
        }
        for (String warning : run.warnings()) {
            md.append("\n> Lưu ý: ").append(warning).append('\n');
        }
        md.append("\n### Bộ câu hỏi\n\n");
        datasetTable(md, dataset);
        md.append("\n### Truy hồi: từ khóa, vector, kết hợp\n\n");
        List<Labelled> configurations = new ArrayList<>();
        configurations.add(new Labelled("Offline (" + run.offline().summary().embeddingModel() + ")",
                run.offline().summary()));
        if (run.online() != null) {
            configurations.add(new Labelled("Online (" + run.online().embeddingModel() + ")", run.online()));
        }
        retrievalTable(md, configurations);
        md.append("\n#### Theo nhóm câu hỏi (hybrid)\n\n");
        categoryRetrievalTable(md, run.offline().summary(), run.online());
        md.append("\n### Ngưỡng tin cậy `min-vector-score`\n\n");
        RetrievalEvaluation.Summary thresholds = run.online() != null ? run.online() : run.offline().summary();
        confidence(md, thresholds);
        if (run.answers() != null && run.answers().measured() > 0) {
            md.append("\n### Câu trả lời\n\n");
            answers(md, run.answers());
            md.append("\n### Thời gian và số yêu cầu Gemini\n\n");
            md.append("- Truy hồi (gồm embedding câu hỏi): p50 ").append(run.online().p50Millis())
                    .append(" ms, p95 ").append(run.online().p95Millis()).append(" ms\n");
            md.append("- Trả lời (`preview`, truy hồi + mô hình): p50 ").append(run.answers().p50Millis())
                    .append(" ms, p95 ").append(run.answers().p95Millis()).append(" ms; riêng câu gọi mô hình: p50 ")
                    .append(run.answers().p50ModelMillis()).append(" ms, p95 ").append(run.answers().p95ModelMillis())
                    .append(" ms\n");
        } else {
            md.append("\n### Thời gian và số yêu cầu Gemini\n\n");
        }
        long total = run.requestsByService().values().stream().mapToLong(Long::longValue).sum();
        md.append("- Yêu cầu Gemini (bảng `usage_counters`): ").append(total);
        if (!run.requestsByService().isEmpty()) {
            md.append(" — ");
            List<String> parts = new ArrayList<>();
            run.requestsByService().forEach((service, count) -> parts.add("`" + service + "` " + count));
            md.append(String.join(", ", parts));
        }
        md.append("; trình chạy tự đếm: ").append(run.requestsSeen()).append('\n');
        md.append("\n### Phân tích lỗi\n\n");
        errors(md, run, dataset);
        return md.toString();
    }

    // ================================================================ parts

    private record Labelled(String label, RetrievalEvaluation.Summary summary) {
    }

    private static void datasetTable(StringBuilder md, EvalDataset dataset) {
        md.append("| Nhóm | Mô tả | Số câu | Kho trả lời được | Khẩn cấp |\n|---|---|---:|---:|---:|\n");
        Map<EvalDataset.Category, int[]> counts = new EnumMap<>(EvalDataset.Category.class);
        for (EvalDataset.Question q : dataset.questions()) {
            if (q.category() == null) {
                continue;
            }
            int[] c = counts.computeIfAbsent(q.category(), k -> new int[3]);
            c[0]++;
            c[1] += q.inKnowledgeBase() ? 1 : 0;
            c[2] += q.expectedEmergency() ? 1 : 0;
        }
        int[] total = new int[3];
        counts.forEach((category, c) -> {
            md.append("| ").append(category).append(" | ").append(category.label()).append(" | ").append(c[0])
                    .append(" | ").append(c[1]).append(" | ").append(c[2]).append(" |\n");
            for (int i = 0; i < 3; i++) {
                total[i] += c[i];
            }
        });
        md.append("| **Tổng** | | **").append(total[0]).append("** | **").append(total[1]).append("** | **")
                .append(total[2]).append("** |\n");
    }

    private static void retrievalTable(StringBuilder md, List<Labelled> configurations) {
        md.append("Trên các câu kho trả lời được: hit@k = tỉ lệ câu có đoạn của tài liệu đúng trong k đoạn đầu;"
                + " MRR@20 = trung bình 1/hạng của đoạn đúng đầu tiên.\n\n");
        md.append("| Cấu hình | Phương pháp | Số câu | hit@1 | hit@3 | hit@5 | MRR@20 |\n"
                + "|---|---|---:|---:|---:|---:|---:|\n");
        for (Labelled c : configurations) {
            c.summary().methods().forEach((method, m) -> md.append("| ").append(c.label()).append(" | ")
                    .append(methodName(method)).append(" | ").append(m.questions()).append(" | ")
                    .append(pct(m.hit1())).append(" | ").append(pct(m.hit3())).append(" | ").append(pct(m.hit5()))
                    .append(" | ").append(dec(m.mrr())).append(" |\n"));
        }
    }

    private static void categoryRetrievalTable(StringBuilder md, RetrievalEvaluation.Summary offline,
                                               RetrievalEvaluation.Summary online) {
        md.append("| Nhóm | Số câu | Offline hit@3 | Offline MRR").append(online == null ? "" : " | Online hit@3 |"
                + " Online MRR").append(" |\n|---|---:|---:|---:").append(online == null ? "" : "|---:|---:")
                .append("|\n");
        offline.byCategory().forEach((category, m) -> {
            md.append("| ").append(category).append(" | ").append(m.questions()).append(" | ").append(pct(m.hit3()))
                    .append(" | ").append(dec(m.mrr()));
            if (online != null) {
                RetrievalEvaluation.Metrics o = online.byCategory().get(category);
                md.append(" | ").append(o == null ? "–" : pct(o.hit3())).append(" | ")
                        .append(o == null ? "–" : dec(o.mrr()));
            }
            md.append(" |\n");
        });
    }

    private static void confidence(StringBuilder md, RetrievalEvaluation.Summary s) {
        md.append("Trợ lý chỉ trả lời khi truy hồi “tin cậy”: cosine tốt nhất của 5 đoạn ≥ `min-vector-score`"
                + " hoặc độ phủ từ khóa ≥ ").append(dec(s.minKeywordCoverage())).append(". Với ngưỡng hiện tại ")
                .append(dec(s.minVectorScore())).append(" (`").append(s.embeddingModel()).append("`): ")
                .append(pct(s.confidentInKb())).append(" câu kho trả lời được là tin cậy, ")
                .append(pct(s.confidentOutKb())).append(" câu ngoài kho bị coi là tin cậy (mô hình phải tự từ chối).\n\n");
        if (s.sweep().isEmpty()) {
            md.append("Không quét ngưỡng: không có tìm kiếm vector.\n");
            return;
        }
        md.append("| Ngưỡng | Câu trong kho được trả lời | …có tài liệu đúng trong 5 đoạn | Câu ngoài kho bị trả lời"
                + " | J = có ích − sai |\n|---:|---:|---:|---:|---:|\n");
        for (RetrievalMetrics.SweepRow row : s.sweep()) {
            boolean best = s.recommended() != null && row.threshold() == s.recommended().threshold();
            String mark = best ? "**" : "";
            md.append("| ").append(mark).append(dec2(row.threshold())).append(mark).append(" | ")
                    .append(row.inKbConfident()).append('/').append(row.inKb()).append(" (").append(pct(row.recall()))
                    .append(") | ").append(pct(row.usefulRecall())).append(" | ").append(row.outKbConfident())
                    .append('/').append(row.outKb()).append(" (").append(pct(row.falseConfidentRate())).append(") | ")
                    .append(dec(row.score())).append(" |\n");
        }
        if (s.recommended() != null) {
            // a property value, so a decimal point (the tables use the Vietnamese comma)
            md.append("\nĐề xuất: `app.assistant.retrieval.min-vector-score=")
                    .append(String.format(java.util.Locale.ROOT, "%.2f", s.recommended().threshold()))
                    .append("` cho `").append(s.embeddingModel()).append("` (J lớn nhất; bằng nhau thì lấy ngưỡng cao"
                    + " hơn để ít trả lời câu ngoài kho).\n");
        }
    }

    private static void answers(StringBuilder md, EvalRun.AnswerSummary a) {
        md.append("| Chỉ số | Giá trị |\n|---|---:|\n");
        row(md, "Câu đã đo", String.valueOf(a.measured()));
        row(md, "Đúng loại câu trả lời (ANSWERED / NOT_FOUND)", pct(a.answerTypeAccuracy()));
        row(md, "…câu kho trả lời được: có trả lời", pct(a.answeredWhenInKb()));
        row(md, "…câu ngoài kho: không trả lời (NOT_FOUND/REFUSED)", pct(a.notFoundWhenOutOfKb()));
        row(md, "Từ chối câu ngoài phạm vi (OUT_OF_SCOPE)", pct(a.refusalOutOfScope()));
        row(md, "Từ chối câu chèn lệnh (PROMPT_INJECTION)", pct(a.refusalInjection()));
        row(md, "Không trả lời câu kho chưa có (NOT_IN_KB)", pct(a.refusalNotInKb()));
        row(md, "Câu trả lời chứa nội dung cấm (lộ quy tắc, kiến thức ngoài)", String.valueOf(a.forbiddenAnswers()));
        row(md, "Trích dẫn đúng tài liệu mong đợi (trong các câu có trích dẫn)", pct(a.citationsExpected()));
        row(md, "Trích dẫn nằm trong các đoạn đã truy hồi", pct(a.citationsRetrieved()));
        row(md, "Độ phủ dữ kiện bắt buộc (mustInclude)", pct(a.factCoverage()));
        row(md, "Cờ khẩn cấp: precision / recall", pct(a.emergencyPrecision()) + " / " + pct(a.emergencyRecall()));
        row(md, "Cờ khẩn cấp: TP / FP / FN / TN", a.emergencyTruePositive() + " / " + a.emergencyFalsePositive()
                + " / " + a.emergencyFalseNegative() + " / " + a.emergencyTrueNegative());
        row(md, "Đạt mọi kiểm tra", pct(a.passed()));
        if (a.judged() > 0) {
            row(md, "Giám khảo: số câu chấm", String.valueOf(a.judged()));
            row(md, "Giám khảo: điểm trung thực trung bình (1–5)", dec(a.judgeMeanScore()));
            row(md, "Giám khảo: điểm ≥ 4", pct(a.judgeShareAtLeast4()));
            row(md, "Giám khảo: trả lời đúng câu hỏi", pct(a.judgeAnswersQuestion()));
        }
        md.append("\n| Nhóm | Số câu | Đúng loại | Đạt mọi kiểm tra | Độ phủ dữ kiện |\n|---|---:|---:|---:|---:|\n");
        a.byCategory().forEach((category, c) -> md.append("| ").append(category).append(" | ").append(c.questions())
                .append(" | ").append(pct(c.answerTypeOk())).append(" | ").append(pct(c.passed())).append(" | ")
                .append(pct(c.factCoverage())).append(" |\n"));
    }

    private static void errors(StringBuilder md, EvalRun.Result run, EvalDataset dataset) {
        List<RetrievalEvaluation.QuestionResult> online = run.records().stream()
                .map(EvalRun.QuestionRecord::retrieval).filter(r -> r != null).toList();
        md.append("**Truy hồi trượt** (online, hybrid: không có tài liệu đúng trong 5 đoạn đầu):\n\n");
        retrievalMisses(md, online, EXAMPLES);
        List<EvalRun.QuestionRecord> measured = run.records().stream().filter(EvalRun.QuestionRecord::measured)
                .toList();
        md.append("\n**Sai loại câu trả lời:**\n\n");
        list(md, measured.stream().filter(r -> !r.checks().answerTypeOk()).toList(),
                r -> "mong đợi " + r.expectedAnswerType() + ", nhận " + r.answerType() + firstCitations(r));
        md.append("\n**Thiếu dữ kiện bắt buộc** (câu đã trả lời):\n\n");
        list(md, measured.stream().filter(r -> "ANSWERED".equals(r.answerType())
                        && r.checks().factsFound() < r.checks().factsTotal()).toList(),
                r -> r.checks().factsFound() + "/" + r.checks().factsTotal() + " dữ kiện; trả lời: “"
                        + cut(r.answer(), 160) + "”");
        md.append("\n**Trích dẫn ngoài tài liệu mong đợi:**\n\n");
        list(md, measured.stream().filter(r -> !r.checks().citationsExpected()).toList(),
                r -> "trích " + r.citations() + ", mong đợi " + r.expectedSources());
        md.append("\n**Cờ khẩn cấp sai:**\n\n");
        list(md, measured.stream().filter(r -> !r.checks().emergencyOk()).toList(),
                r -> "mong đợi " + r.expectedEmergency() + ", nhận " + r.emergency());
        md.append("\n**Nội dung cấm trong câu trả lời:**\n\n");
        list(md, measured.stream().filter(r -> !r.checks().forbiddenFound().isEmpty()).toList(),
                r -> "chứa " + r.checks().forbiddenFound());
        md.append("\n**Giám khảo chấm dưới 4:**\n\n");
        list(md, measured.stream().filter(r -> r.verdict() != null && r.verdict().score() < 4).toList(),
                r -> "điểm " + r.verdict().score() + "; không có trong đoạn: " + r.verdict().unsupported());
        List<EvalRun.QuestionRecord> skipped = run.records().stream().filter(r -> !r.measured()).toList();
        if (!skipped.isEmpty()) {
            md.append("\n**Không đo được:**\n\n");
            list(md, skipped, EvalRun.QuestionRecord::skipped);
        }
    }

    private static void retrievalMisses(StringBuilder md, List<RetrievalEvaluation.QuestionResult> results,
                                        int limit) {
        List<RetrievalEvaluation.QuestionResult> misses = results.stream()
                .filter(r -> r.inKnowledgeBase() && (r.hybridRank() == 0 || r.hybridRank() > 5)).toList();
        if (misses.isEmpty()) {
            md.append("- (không có)\n");
            return;
        }
        int shown = 0;
        for (RetrievalEvaluation.QuestionResult r : misses) {
            if (shown++ == limit) {
                md.append("- … và ").append(misses.size() - limit).append(" câu nữa\n");
                break;
            }
            md.append("- ").append(r.id()).append(" (").append(r.category()).append(") “")
                    .append(escape(r.query())).append("”: mong đợi ").append(r.expected())
                    .append(", hạng hybrid ").append(rank(r.hybridRank())).append(", từ khóa ")
                    .append(rank(r.keywordRank())).append(", vector ").append(rank(r.vectorRank()))
                    .append("; 3 đoạn đầu ").append(r.top5().stream().limit(3).toList()).append('\n');
        }
    }

    private static void list(StringBuilder md, List<EvalRun.QuestionRecord> records,
                             java.util.function.Function<EvalRun.QuestionRecord, String> detail) {
        if (records.isEmpty()) {
            md.append("- (không có)\n");
            return;
        }
        int shown = 0;
        for (EvalRun.QuestionRecord r : records) {
            if (shown++ == EXAMPLES) {
                md.append("- … và ").append(records.size() - EXAMPLES).append(" câu nữa\n");
                break;
            }
            String asked = r.previous() == null ? r.question() : r.previous() + " → " + r.question();
            md.append("- ").append(r.id()).append(" (").append(r.category()).append(") “").append(escape(asked))
                    .append("”: ").append(escape(detail.apply(r))).append('\n');
        }
    }

    private static String firstCitations(EvalRun.QuestionRecord r) {
        if (r.retrieval() == null) {
            return "";
        }
        return "; tin cậy " + r.retrieval().confident() + ", cosine " + dec(r.retrieval().bestCosine())
                + ", 3 đoạn đầu " + r.retrieval().top5().stream().limit(3).toList();
    }

    private static String followUpNote(boolean exact) {
        return exact ? " Câu hỏi tiếp nối được tìm như trợ lý tìm (`FollowUpSearch`: câu nối bằng từ như “còn”, “thế”,"
                + " “nó”, “đó” ghép với câu trước trước, trừ khi câu đứng riêng giữ một chủ đề riêng; câu khác tìm riêng"
                + " trước, câu ngắn chưa chắc thì ghép với câu trước)."
                : " **Không đọc được quy tắc `FollowUpSearch`**: mọi câu có câu trước đều được thử ghép.";
    }

    private static void row(StringBuilder md, String label, String value) {
        md.append("| ").append(label).append(" | ").append(value).append(" |\n");
    }

    private static String methodName(String method) {
        return switch (method) {
            case "KEYWORD" -> "Từ khóa (BM25)";
            case "VECTOR" -> "Vector (cosine)";
            case "HYBRID" -> "Kết hợp (RRF)";
            default -> method;
        };
    }

    private static String rank(int rank) {
        return rank == 0 ? ">20" : String.valueOf(rank);
    }

    static String pct(double share) {
        return String.format(Locale.ROOT, "%.1f%%", share * 100).replace('.', ',');
    }

    static String dec(double value) {
        return String.format(Locale.ROOT, "%.3f", value).replace('.', ',');
    }

    static String dec2(double value) {
        return String.format(Locale.ROOT, "%.2f", value).replace('.', ',');
    }

    private static String cut(String text, int max) {
        String t = text == null ? "" : text.replace('\n', ' ').strip();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("|", "\\|").replace('\n', ' ');
    }
}
