package com.sep490.vsa.feature.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sep490.vsa.feature.assistant.AssistantDtos.Document;
import com.sep490.vsa.feature.assistant.AssistantService.PhotoVerdict;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the photos of a letter are judged from the model's {@code photos} entries, and the rules and schema that ask for
 * them. The bug this guards against: a disembarkation card (外国人入国記録, "DISEMBARKATION CARD FOR FOREIGNER") was
 * refused as an identity card, while a residence card sent as the second photo of a letter was read.
 */
class AssistantPhotoVerdictTest {

    private final ObjectMapper json = new ObjectMapper();

    private JsonNode reading(String... kinds) {
        ObjectNode node = json.createObjectNode();
        ArrayNode photos = node.putArray("photos");
        for (String kind : kinds) {
            photos.addObject().put("what", "ảnh").put("kind", kind);
        }
        return node;
    }

    @Test
    void formsAndLettersAreDocuments() {
        assertThat(AssistantService.photoVerdict(reading("FORM"), 1)).isEqualTo(PhotoVerdict.DOCUMENT);
        assertThat(AssistantService.photoVerdict(reading("LETTER", "LETTER", "FORM"), 3))
                .isEqualTo(PhotoVerdict.DOCUMENT);
        // A document among other photos is read (the others are left out of the reading)
        assertThat(AssistantService.photoVerdict(reading("OTHER", "LETTER"), 2)).isEqualTo(PhotoVerdict.DOCUMENT);
        // Kinds as the model may spell them
        assertThat(AssistantService.photoVerdict(reading(" form "), 1)).isEqualTo(PhotoVerdict.DOCUMENT);
    }

    @Test
    void oneIdentityCardOrPassportRefusesEveryPhoto() {
        for (String card : AssistantPrompts.PHOTO_ID_KINDS) {
            assertThat(AssistantService.photoVerdict(reading(card), 1)).as(card).isEqualTo(PhotoVerdict.IDENTITY_CARD);
            assertThat(AssistantService.photoVerdict(reading("LETTER", card), 2)).as("letter + " + card)
                    .isEqualTo(PhotoVerdict.IDENTITY_CARD);
            assertThat(AssistantService.photoVerdict(reading(card, "FORM", "LETTER"), 3)).as(card + " first")
                    .isEqualTo(PhotoVerdict.IDENTITY_CARD);
        }
        assertThat(AssistantService.photoVerdict(reading("passport"), 1)).isEqualTo(PhotoVerdict.IDENTITY_CARD);
        assertThat(AssistantPrompts.PHOTO_ID_KINDS).containsExactly("RESIDENCE_CARD", "MY_NUMBER_CARD", "PASSPORT",
                "DRIVING_LICENCE", "HEALTH_INSURANCE_CARD", "SCHOOL_OR_STAFF_ID");
    }

    @Test
    void photosWithoutAFormOrLetterAreNoDocument() {
        assertThat(AssistantService.photoVerdict(reading("OTHER"), 1)).isEqualTo(PhotoVerdict.NOT_DOCUMENT);
        assertThat(AssistantService.photoVerdict(reading("OTHER", "OTHER"), 2)).isEqualTo(PhotoVerdict.NOT_DOCUMENT);
        // A kind the schema does not offer counts as OTHER
        assertThat(AssistantService.photoVerdict(reading("IDENTITY_CARD_MAYBE", "DOCUMENT"), 2))
                .isEqualTo(PhotoVerdict.NOT_DOCUMENT);
    }

    @Test
    void aReadingThatDidNotSortEveryPhotoIsNotKept() {
        assertThat(AssistantService.photoVerdict(reading("LETTER"), 2)).isEqualTo(PhotoVerdict.UNSORTED);
        assertThat(AssistantService.photoVerdict(reading(), 1)).isEqualTo(PhotoVerdict.UNSORTED);
        assertThat(AssistantService.photoVerdict(json.createObjectNode().put("isDocument", true)
                .put("isIdentityCard", false), 1)).isEqualTo(PhotoVerdict.UNSORTED);
        assertThat(AssistantService.photoVerdict(json.createObjectNode().put("photos", "FORM"), 1))
                .isEqualTo(PhotoVerdict.UNSORTED);
        assertThat(AssistantService.photoVerdict(null, 1)).isEqualTo(PhotoVerdict.UNSORTED);
        // More entries than photos (a photo holding two papers) is fine
        assertThat(AssistantService.photoVerdict(reading("LETTER", "FORM"), 1)).isEqualTo(PhotoVerdict.DOCUMENT);
    }

    @Test
    void aReadingWithNothingToShowIsUnread() {
        assertThat(AssistantService.unread(document("", "", ""))).isTrue();
        assertThat(AssistantService.unread(document("Tờ khai nhập cảnh.", "", ""))).isFalse();
        assertThat(AssistantService.unread(document("", "Họ: NGUYEN", ""))).isFalse();
        assertThat(AssistantService.unread(document("", "", "外国人入国記録"))).isFalse();
    }

    private static Document document(String summary, String translation, String originalText) {
        return new Document("Tờ khai", "", summary, List.of(), List.of(), List.of("Điền họ tên"), translation,
                originalText, "LOW", null);
    }

    @Test
    void theRulesAndTheSchemaAskForEachPhotoFirst() {
        JsonNode schema = AssistantPrompts.documentSchema(json);
        assertThat(schema.path("properties").fieldNames().next()).isEqualTo("photos");
        assertThat(schema.at("/properties/photos/items/properties/kind/enum")).extracting(JsonNode::asText)
                .containsExactlyElementsOf(AssistantPrompts.PHOTO_KINDS);
        assertThat(schema.at("/properties/photos/items/required")).extracting(JsonNode::asText)
                .containsExactly("what", "kind");
        assertThat(schema.path("required")).extracting(JsonNode::asText).contains("photos")
                .doesNotContain("isDocument", "isIdentityCard");
        assertThat(schema.at("/properties/isIdentityCard").isMissingNode()).isTrue();
        // Every kind the schema offers is explained in the rules, and the forms called "card" are named there
        assertThat(AssistantPrompts.PHOTO_KINDS).hasSize(9).allSatisfy(kind ->
                assertThat(AssistantPrompts.DOCUMENT_RULES).contains(kind));
        assertThat(AssistantPrompts.DOCUMENT_RULES).contains("外国人入国記録").contains("携帯品・別送品申告書")
                .contains("在留期間更新許可申請書").contains("住民票の写し").doesNotContain("isIdentityCard");
        assertThat(AssistantPrompts.documentTurn(2, java.time.LocalDate.of(2026, 12, 10),
                AssistantPrompts.DocumentAsk.FIRST))
                .contains("2 ảnh").contains("\"photos\"").doesNotContain("cùng một giấy tờ, theo thứ tự trang");
    }
}
