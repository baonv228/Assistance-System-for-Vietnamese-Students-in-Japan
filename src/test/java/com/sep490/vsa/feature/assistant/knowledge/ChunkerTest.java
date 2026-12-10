package com.sep490.vsa.feature.assistant.knowledge;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkerTest {

    private static Chunker.Guide guide(String summary, List<Chunker.Section> sections, List<Chunker.Task> tasks) {
        return new Chunker.Guide(22, "Thẻ cư trú 在留カード", summary, "Khi mới đến", "Thủ tục",
                "https://www.moj.go.jp/isa/guidebook_all.html", sections, tasks);
    }

    @Test
    void guideHasAnOpeningPassageOnePerSectionAndTheChecklist() {
        Chunker.Document doc = Chunker.guide(guide("Những điều cần biết về thẻ cư trú.",
                List.of(new Chunker.Section("Thẻ cư trú là gì?", "Thẻ do Cục Xuất nhập cảnh cấp."),
                        new Chunker.Section("Trống", "   \r\n  "),
                        new Chunker.Section("Khi bị mất", "Báo cảnh sát rồi xin cấp lại trong 14 ngày.")),
                List.of(new Chunker.Task("Hộ chiếu", ""), new Chunker.Task("Ảnh 4x3", "chụp trong 3 tháng"),
                        new Chunker.Task("  ", "bỏ qua"))));

        assertThat(doc.sourceType()).isEqualTo("GUIDE");
        assertThat(doc.sourceId()).isEqualTo(22);
        assertThat(doc.link()).isEqualTo("/guides/22");
        assertThat(doc.sourceUrl()).isEqualTo("https://www.moj.go.jp/isa/guidebook_all.html");
        assertThat(doc.chunks()).extracting(Chunker.Chunk::chunkNo).containsExactly(0, 1, 2, 3);
        assertThat(doc.chunks()).extracting(Chunker.Chunk::heading)
                .containsExactly("Giới thiệu", "Thẻ cư trú là gì?", "Khi bị mất", "Việc cần chuẩn bị");
        assertThat(doc.chunks().get(0).content())
                .isEqualTo("Những điều cần biết về thẻ cư trú.\nGiai đoạn: Khi mới đến · Chủ đề: Thủ tục");
        assertThat(doc.chunks().get(3).content()).isEqualTo("- Hộ chiếu\n- Ảnh 4x3: chụp trong 3 tháng");
    }

    @Test
    void guideWithoutSummaryStartsWithItsFirstSection() {
        Chunker.Document doc = Chunker.guide(guide(null,
                List.of(new Chunker.Section("Tổng quan", "Nội dung.")), List.of()));
        assertThat(doc.chunks()).hasSize(1);
        assertThat(doc.chunks().get(0).heading()).isEqualTo("Tổng quan");
    }

    @Test
    void longSectionIsSplitAtParagraphsWithOneParagraphOfOverlap() {
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= 12; i++) {
            text.append("Đoạn ").append(i).append(": ").append("nội dung ".repeat(30).strip()).append("\n\n");
        }
        assertThat(text.length()).isGreaterThan(Chunker.SPLIT_ABOVE);
        Chunker.Document doc = Chunker.guide(guide(null,
                List.of(new Chunker.Section("Dài", text.toString())), List.of()));

        List<Chunker.Chunk> chunks = doc.chunks();
        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks).allSatisfy(c -> {
            assertThat(c.content().length()).isLessThanOrEqualTo(Chunker.PIECE_MAX);
            assertThat(c.heading()).isEqualTo("Dài");
        });
        for (int i = 0; i + 1 < chunks.size(); i++) {
            List<String> previous = chunks.get(i).content().lines().toList();
            String next = chunks.get(i + 1).content().lines().findFirst().orElseThrow();
            assertThat(next).isEqualTo(previous.get(previous.size() - 1));
        }
        assertThat(chunks.get(0).content()).startsWith("Đoạn 1:");
        assertThat(chunks.get(chunks.size() - 1).content()).contains("Đoạn 12:");
    }

    @Test
    void oneHugeParagraphIsSplitAtSentencesThenSpaces() {
        String sentences = "Câu số một khá dài để thử cách cắt văn bản. ".repeat(60);
        List<String> parts = Chunker.split(sentences);
        assertThat(parts.size()).isGreaterThan(1);
        assertThat(parts).allSatisfy(p -> {
            assertThat(p.length()).isLessThanOrEqualTo(Chunker.PIECE_MAX);
            assertThat(p).endsWith(".");
        });
        String noSentences = "chữ ".repeat(800);
        assertThat(Chunker.split(noSentences)).allSatisfy(p -> assertThat(p.length()).isLessThanOrEqualTo(Chunker.PIECE_MAX));
        assertThat(String.join(" ", Chunker.split(noSentences)).replace(" ", "")).isEqualTo(noSentences.replace(" ", ""));
    }

    @Test
    void shortTextIsOnePiece() {
        assertThat(Chunker.split("  Một đoạn ngắn.  ")).containsExactly("Một đoạn ngắn.");
        assertThat(Chunker.split("   ")).isEmpty();
        assertThat(Chunker.split(null)).isEmpty();
    }

    @Test
    void faqHoldsTheQuestionTheAnswerAndTheAnswersKeptFromHoiDap() {
        Chunker.Document doc = Chunker.faq(new Chunker.Faq(8, "Mất thẻ cư trú phải làm gì?", "Báo cảnh sát.",
                List.of("Xin cấp lại trong 14 ngày.", " ")));
        assertThat(doc.sourceType()).isEqualTo("FAQ");
        assertThat(doc.link()).isEqualTo("/qa?tab=faq&id=8");
        assertThat(doc.title()).isEqualTo("Mất thẻ cư trú phải làm gì?");
        assertThat(doc.sourceUrl()).isNull();
        assertThat(doc.chunks()).singleElement().satisfies(c -> {
            assertThat(c.heading()).isEqualTo("Mất thẻ cư trú phải làm gì?");
            assertThat(c.content()).isEqualTo("Mất thẻ cư trú phải làm gì?\nBáo cảnh sát.\n\nXin cấp lại trong 14 ngày.");
        });
    }

    @Test
    void faqWhoseOwnAnswerIsEmptyUsesFaqAnswersAndOneWithoutAnyAnswerIsLeftOut() {
        Chunker.Document fromAnswers = Chunker.faq(new Chunker.Faq(11, "Làm thêm bao nhiêu giờ?", "",
                List.of("28 giờ một tuần.")));
        assertThat(fromAnswers.chunks()).singleElement()
                .satisfies(c -> assertThat(c.content()).isEqualTo("Làm thêm bao nhiêu giờ?\n28 giờ một tuần."));
        assertThat(Chunker.faq(new Chunker.Faq(12, "Câu hỏi?", "  ", List.of()))).isNull();
    }

    @Test
    void manualParagraphsAreGroupedUnderTheirHeadings() {
        String body = """
                # Đi khám bệnh

                Mang thẻ bảo hiểm và thẻ cư trú.
                Hỏi trước giờ khám.

                Nhà thuốc
                Mua thuốc theo đơn ở nhà thuốc gần bệnh viện.

                - Giữ hóa đơn
                - Hỏi cách uống thuốc
                """;
        Chunker.Document doc = Chunker.manual(new Chunker.Manual(5, "Đi khám bệnh ở Nhật", "https://example.org/kham",
                body));
        assertThat(doc.sourceType()).isEqualTo("MANUAL");
        assertThat(doc.link()).isNull();
        assertThat(doc.sourceUrl()).isEqualTo("https://example.org/kham");
        assertThat(doc.chunks()).extracting(Chunker.Chunk::heading).containsExactly("Đi khám bệnh", "Nhà thuốc");
        assertThat(doc.chunks().get(0).content()).isEqualTo("Mang thẻ bảo hiểm và thẻ cư trú.\nHỏi trước giờ khám.");
        assertThat(doc.chunks().get(1).content())
                .isEqualTo("Mua thuốc theo đơn ở nhà thuốc gần bệnh viện.\n\n- Giữ hóa đơn\n- Hỏi cách uống thuốc");
        assertThat(Chunker.manual(new Chunker.Manual(6, "Trống", null, "\n \n"))).isNull();
    }

    @Test
    void manualGroupsStayWithinThePieceLimit() {
        StringBuilder body = new StringBuilder("Hướng dẫn chung\n\n");
        for (int i = 0; i < 20; i++) {
            body.append("Đoạn văn số ").append(i).append(" nói về thủ tục. ").append("Chi tiết thêm. ".repeat(8))
                    .append("\n\n");
        }
        Chunker.Document doc = Chunker.manual(new Chunker.Manual(7, "Dài", null, body.toString()));
        assertThat(doc.chunks().size()).isGreaterThan(1);
        assertThat(doc.chunks()).allSatisfy(c -> {
            assertThat(c.content().length()).isLessThanOrEqualTo(Chunker.PIECE_MAX);
            assertThat(c.heading()).isEqualTo("Hướng dẫn chung");
        });
    }

    @Test
    void hashesChangeOnlyWithWhatIsEmbedded() {
        List<Chunker.Section> sections = List.of(new Chunker.Section("A", "Nội dung A."),
                new Chunker.Section("B", "Nội dung B."));
        Chunker.Document first = Chunker.guide(guide("Tóm tắt.", sections, List.of()));
        Chunker.Document same = Chunker.guide(guide("Tóm tắt.", sections, List.of()));
        assertThat(same.contentHash()).isEqualTo(first.contentHash());
        assertThat(same.chunks()).extracting(Chunker.Chunk::contentHash)
                .containsExactlyElementsOf(first.chunks().stream().map(Chunker.Chunk::contentHash).toList());

        Chunker.Document edited = Chunker.guide(guide("Tóm tắt.", List.of(sections.get(0),
                new Chunker.Section("B", "Nội dung B đã sửa.")), List.of()));
        assertThat(edited.contentHash()).isNotEqualTo(first.contentHash());
        assertThat(edited.chunks().get(0).contentHash()).isEqualTo(first.chunks().get(0).contentHash());
        assertThat(edited.chunks().get(1).contentHash()).isEqualTo(first.chunks().get(1).contentHash());
        assertThat(edited.chunks().get(2).contentHash()).isNotEqualTo(first.chunks().get(2).contentHash());

        // A new title is part of every passage's embedding text: every hash changes
        Chunker.Document renamed = Chunker.guide(new Chunker.Guide(22, "Tên mới", "Tóm tắt.", "Khi mới đến", "Thủ tục",
                "https://www.moj.go.jp/isa/guidebook_all.html", sections, List.of()));
        for (int i = 0; i < 3; i++) {
            assertThat(renamed.chunks().get(i).contentHash()).isNotEqualTo(first.chunks().get(i).contentHash());
            assertThat(renamed.chunks().get(i).dedupeKey()).isEqualTo(first.chunks().get(i).dedupeKey());
        }
    }

    @Test
    void dedupeKeyIgnoresCaseAndSpacing() {
        assertThat(KnowledgeText.dedupeKey("Nộp  đơn\ntrước hạn.")).isEqualTo(KnowledgeText.dedupeKey("nộp đơn TRƯỚC hạn."));
        assertThat(KnowledgeText.dedupeKey("Nộp đơn trước hạn.")).isNotEqualTo(KnowledgeText.dedupeKey("Nộp đơn sau hạn."));
    }

    @Test
    void wordsFoldAccentsDropQuestionWordsAndPairJapanese() {
        assertThat(KnowledgeText.tokens("Thẻ CƯ TRÚ, đổ rác!")).containsExactly("the", "cu", "tru", "do", "rac");
        assertThat(KnowledgeText.tokens("在留カードを紛失")).containsExactly("在留", "留カ", "カー", "ード", "ドを", "を紛", "紛失");
        assertThat(KnowledgeText.tokens("カード")).isNotEqualTo(KnowledgeText.tokens("カート"));
        assertThat(KnowledgeText.accentedTokens("Động Đất")).containsExactly("động", "đất");
        assertThat(KnowledgeText.meaningful("lam")).isFalse();
        assertThat(KnowledgeText.meaningful("a")).isFalse();
        assertThat(KnowledgeText.meaningful("rac")).isTrue();
        assertThat(KnowledgeText.meaningful("留カ")).isTrue();
        assertThat(KnowledgeText.meaningfulAccented("làm")).isFalse();
    }
}
