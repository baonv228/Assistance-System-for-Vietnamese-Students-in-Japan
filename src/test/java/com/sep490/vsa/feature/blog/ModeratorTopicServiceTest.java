package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.exception.ApiException;
import com.sep490.vsa.feature.admin.ActivityLogService;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Board;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Deleted;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.OtherPostPage;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Saved;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.TopicRow;
import com.sep490.vsa.feature.blog.ModeratorTopicRepository.Counts;
import com.sep490.vsa.feature.blog.ModeratorTopicRepository.Topic;
import com.sep490.vsa.feature.quest.QuestSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestClassOrder;
import org.junit.jupiter.api.TestMethodOrder;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests of UC-M09 "Quản lý chủ đề blog" ({@link ModeratorTopicService}) and of the excerpt of
 * {@link ModeratorTopicRepository}: the rules of adding, renaming, hiding, reordering and deleting a topic, from the use
 * case (prototype {@code uc-moderator-vi.json}) and CLAUDE.md. The database is not used: the repository and the
 * activity log are mocks; {@link QuestSettings} is a real object knowing one blog topic ("Nhà ở"). The same behaviour
 * against MySQL, with requests at the same moment, is {@code ModeratorTopicFlowTest}.
 */
@TestClassOrder(ClassOrderer.DisplayName.class)
@DisplayName("ModeratorTopicService – Quản lý chủ đề blog (UC-M09)")
class ModeratorTopicServiceTest {

    private static final long MOD = 7L;
    private static final Topic EXPERIENCE = new Topic(1, "Kinh nghiệm", false, true, 1);
    private static final Topic SCAM = new Topic(2, BlogWriteRepository.SCAM_WARNING_TOPIC, false, true, 2);
    private static final Topic HOUSING = new Topic(5, "Nhà ở", false, true, 5);
    private static final Topic HIDDEN = new Topic(20, "Thể thao", false, false, 14);
    private static final Topic OTHER = new Topic(14, "Khác", true, true, 99);
    private static final List<Topic> ALL = List.of(EXPERIENCE, SCAM, HOUSING, HIDDEN, OTHER);

    private ModeratorTopicRepository repository;
    private ActivityLogService activityLog;
    private ModeratorTopicService service;

    @BeforeEach
    void setUp() {
        repository = mock(ModeratorTopicRepository.class);
        activityLog = mock(ActivityLogService.class);
        QuestSettings quests = new QuestSettings();
        quests.getInterest().setBlogTopics(Map.of("nhao", List.of("category:housing")));
        service = new ModeratorTopicService(repository, activityLog, quests);
        when(repository.lockAll()).thenReturn(new ArrayList<>(ALL));
        when(repository.topics()).thenReturn(ALL);
    }

    private static void assertApiError(Runnable call, HttpStatus status, String message) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .hasMessage(message)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(status);
    }

    private void assertNothingLogged() {
        verifyNoInteractions(activityLog);
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("01. board – Danh sách chủ đề và số bài (UTC-001 → UTC-004)")
    class BoardTests {

        @Test
        @DisplayName("UTC-001 Mỗi chủ đề có số bài viết, câu hỏi, bài gắn và thành viên quan tâm; thiếu số = 0")
        void utc001_board_carriesCounts() {
            when(repository.counts()).thenReturn(Map.of(5L, new Counts(4, 2, 9)));
            when(repository.members()).thenReturn(Map.of(5L, 3L));
            Board board = service.board();
            TopicRow housing = board.topics().get(2);
            assertThat(housing.name()).isEqualTo("Nhà ở");
            assertThat(List.of(housing.posts(), housing.questions(), housing.linked(), housing.members()))
                    .containsExactly(4L, 2L, 9L, 3L);
            TopicRow experience = board.topics().get(0);
            assertThat(List.of(experience.posts(), experience.questions(), experience.linked(), experience.members()))
                    .containsExactly(0L, 0L, 0L, 0L);
            assertThat(board.topics()).extracting(TopicRow::id).containsExactly(1L, 2L, 5L, 20L, 14L);
        }

        @Test
        @DisplayName("UTC-002 “Khác” và “Cảnh báo lừa đảo” bị khóa, các chủ đề khác thì không")
        void utc002_board_lockedTopics() {
            Board board = service.board();
            assertThat(board.topics()).extracting(TopicRow::locked).containsExactly(null,
                    ModeratorTopicService.LOCKED_SCAM, null, null, ModeratorTopicService.LOCKED_OTHER);
        }

        @Test
        @DisplayName("UTC-003 Báo chủ đề đang được tìm theo tên: gợi ý theo giai đoạn, nhiệm vụ hằng ngày")
        void utc003_board_usedBy() {
            Board board = service.board();
            assertThat(board.topics().get(2).usedBy()).containsExactly(ModeratorTopicService.USED_STAGE,
                    ModeratorTopicService.USED_QUEST);
            assertThat(board.topics().get(0).usedBy()).containsExactly(ModeratorTopicService.USED_STAGE);
            assertThat(board.topics().get(3).usedBy()).isEmpty();
            assertThat(board.topics().get(4).usedBy()).isEmpty();
        }

        @Test
        @DisplayName("UTC-004 Trang biết độ dài tên tối đa (60) và số chủ đề mỗi bài (3)")
        void utc004_board_limits() {
            Board board = service.board();
            assertThat(board.nameMax()).isEqualTo(60);
            assertThat(board.topicsPerPost()).isEqualTo(BlogWriteRules.TOPICS_MAX).isEqualTo(3);
        }
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("02. create – Thêm chủ đề (UTC-005 → UTC-013)")
    class CreateTests {

        @Test
        @DisplayName("UTC-005 Tên được dọn khoảng trắng, đứng cuối trước “Khác” và được ghi nhật ký")
        void utc005_create_insertsLastBeforeOther() {
            when(repository.insert("Ẩm thực Nhật", 15)).thenReturn(30L);
            Saved saved = service.create(MOD, "  Ẩm \t thực  Nhật​ ");
            assertThat(saved).isEqualTo(new Saved(30, "Ẩm thực Nhật", true, true));
            verify(repository).insert("Ẩm thực Nhật", 15);           // max sort order of the others (14) + 1
            verify(activityLog).recordLog(MOD, "BLOG_TOPIC_CREATED", "BLOG_TOPIC", 30L, null,
                    Map.of("name", "Ẩm thực Nhật", "sortOrder", 15), "Thêm chủ đề blog “Ẩm thực Nhật”");
        }

        @Test
        @DisplayName("UTC-006 Tên trống thì không thêm (AF2), không khóa bảng")
        void utc006_create_emptyName() {
            for (String empty : Arrays.asList(null, "", "   ", "　\n")) {
                assertApiError(() -> service.create(MOD, empty), HttpStatus.BAD_REQUEST, ModeratorTopicService.EMPTY);
            }
            verify(repository, never()).lockAll();
            verify(repository, never()).insert(anyString(), anyInt());
        }

        @Test
        @DisplayName("UTC-007 Tên chỉ có dấu câu thì báo cần có chữ hoặc số")
        void utc007_create_noLetter() {
            assertApiError(() -> service.create(MOD, "!!! ???"), HttpStatus.BAD_REQUEST, ModeratorTopicService.NO_LETTER);
        }

        @Test
        @DisplayName("UTC-008 Quá 60 ký tự thì từ chối; 60 ký tự (emoji tính 1) thì được")
        void utc008_create_length() {
            assertApiError(() -> service.create(MOD, "a".repeat(61)), HttpStatus.BAD_REQUEST, ModeratorTopicService.TOO_LONG);
            String sixty = "🍜" + "b".repeat(59);
            service.create(MOD, sixty);
            verify(repository).insert(sixty, 15);
        }

        @Test
        @DisplayName("UTC-009 Tên trùng (bỏ qua dấu, hoa thường, khoảng trắng, dấu câu) → “Chủ đề này đã có.”")
        void utc009_create_duplicate() {
            for (String same : List.of("nha o", "NHÀ-Ở", "Khac", "kinh  nghiem!")) {
                assertApiError(() -> service.create(MOD, same), HttpStatus.BAD_REQUEST, ModeratorTopicService.DUPLICATE);
            }
            verify(repository, never()).insert(anyString(), anyInt());
            assertNothingLogged();
        }

        @Test
        @DisplayName("UTC-010 Trùng tên một chủ đề đang ẩn thì hướng dẫn bấm “Hiện”")
        void utc010_create_duplicateOfHidden() {
            assertApiError(() -> service.create(MOD, "the thao"), HttpStatus.BAD_REQUEST,
                    ModeratorTopicService.DUPLICATE_HIDDEN);
        }

        @Test
        @DisplayName("UTC-011 Lỗi trùng của khóa UNIQUE cũng trả “Chủ đề này đã có.”, không ghi nhật ký")
        void utc011_create_uniqueKey() {
            when(repository.insert(anyString(), anyInt())).thenThrow(new DuplicateKeyException("uq"));
            assertApiError(() -> service.create(MOD, "Y tế"), HttpStatus.BAD_REQUEST, ModeratorTopicService.DUPLICATE);
            assertNothingLogged();
        }

        @Test
        @DisplayName("UTC-012 Lỗi trả về kèm trường name để trang hiện dưới ô nhập")
        void utc012_create_fieldError() {
            assertThatThrownBy(() -> service.create(MOD, "Nhà ở"))
                    .isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getFields())
                    .isEqualTo(Map.of("name", ModeratorTopicService.DUPLICATE));
        }

        @Test
        @DisplayName("UTC-013 Khi chỉ có “Khác”, chủ đề đầu tiên có thứ tự 1")
        void utc013_create_firstTopic() {
            when(repository.lockAll()).thenReturn(new ArrayList<>(List.of(OTHER)));
            service.create(MOD, "Kinh nghiệm");
            verify(repository).insert("Kinh nghiệm", 1);
        }
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("03. rename – Đổi tên chủ đề (UTC-014 → UTC-020)")
    class RenameTests {

        @Test
        @DisplayName("UTC-014 Đổi tên và ghi tên cũ, tên mới vào nhật ký")
        void utc014_rename_writesAndLogs() {
            Saved saved = service.rename(MOD, 5, "Nhà ở và phòng trọ");
            assertThat(saved).isEqualTo(new Saved(5, "Nhà ở và phòng trọ", true, true));
            verify(repository).rename(5, "Nhà ở và phòng trọ");
            verify(activityLog).recordLog(MOD, "BLOG_TOPIC_RENAMED", "BLOG_TOPIC", 5L, Map.of("name", "Nhà ở"),
                    Map.of("name", "Nhà ở và phòng trọ"), "Đổi tên chủ đề blog “Nhà ở” thành “Nhà ở và phòng trọ”");
        }

        @Test
        @DisplayName("UTC-015 Cùng tên thì không ghi gì")
        void utc015_rename_sameName() {
            Saved saved = service.rename(MOD, 5, "  Nhà ở ");
            assertThat(saved.changed()).isFalse();
            verify(repository, never()).rename(anyLong(), anyString());
            assertNothingLogged();
        }

        @Test
        @DisplayName("UTC-016 Đổi chữ hoa/thường của chính tên mình thì được")
        void utc016_rename_ownNameOtherCase() {
            assertThat(service.rename(MOD, 5, "NHÀ Ở").changed()).isTrue();
            verify(repository).rename(5, "NHÀ Ở");
        }

        @Test
        @DisplayName("UTC-017 Tên của chủ đề khác (kể cả đang ẩn) thì báo trùng")
        void utc017_rename_takenName() {
            assertApiError(() -> service.rename(MOD, 5, "kinh nghiem"), HttpStatus.BAD_REQUEST,
                    ModeratorTopicService.DUPLICATE);
            assertApiError(() -> service.rename(MOD, 5, "Thể thao"), HttpStatus.BAD_REQUEST,
                    ModeratorTopicService.DUPLICATE_HIDDEN);
            verify(repository, never()).rename(anyLong(), anyString());
        }

        @Test
        @DisplayName("UTC-018 “Khác” và “Cảnh báo lừa đảo” không đổi tên được")
        void utc018_rename_locked() {
            assertApiError(() -> service.rename(MOD, 14, "Linh tinh"), HttpStatus.BAD_REQUEST,
                    "Không thể đổi tên chủ đề “Khác”. " + ModeratorTopicService.LOCKED_OTHER);
            assertApiError(() -> service.rename(MOD, 2, "Lừa đảo"), HttpStatus.BAD_REQUEST,
                    "Không thể đổi tên chủ đề “Cảnh báo lừa đảo”. " + ModeratorTopicService.LOCKED_SCAM);
            verify(repository, never()).rename(anyLong(), anyString());
        }

        @Test
        @DisplayName("UTC-019 Chủ đề không còn → 404")
        void utc019_rename_notFound() {
            assertApiError(() -> service.rename(MOD, 999, "Mới"), HttpStatus.NOT_FOUND, ModeratorTopicService.NOT_FOUND);
        }

        @Test
        @DisplayName("UTC-020 Tên không hợp lệ bị từ chối trước khi khóa bảng")
        void utc020_rename_invalidBeforeLock() {
            assertApiError(() -> service.rename(MOD, 5, " "), HttpStatus.BAD_REQUEST, ModeratorTopicService.EMPTY);
            verify(repository, never()).lockAll();
        }
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("04. setActive – Ẩn / Hiện chủ đề (UTC-021 → UTC-026)")
    class VisibilityTests {

        @Test
        @DisplayName("UTC-021 Ẩn một chủ đề và ghi BLOG_TOPIC_HIDDEN")
        void utc021_hide() {
            assertThat(service.setActive(MOD, 5, false)).isEqualTo(new Saved(5, "Nhà ở", false, true));
            verify(repository).setActive(5, false);
            verify(activityLog).recordLog(eq(MOD), eq("BLOG_TOPIC_HIDDEN"), eq("BLOG_TOPIC"), eq(5L), any(), any(),
                    eq("Ẩn chủ đề blog “Nhà ở”"));
        }

        @Test
        @DisplayName("UTC-022 Hiện lại chủ đề đang ẩn và ghi BLOG_TOPIC_SHOWN")
        void utc022_show() {
            assertThat(service.setActive(MOD, 20, true).changed()).isTrue();
            verify(repository).setActive(20, true);
            verify(activityLog).recordLog(eq(MOD), eq("BLOG_TOPIC_SHOWN"), eq("BLOG_TOPIC"), eq(20L), any(), any(),
                    eq("Hiện lại chủ đề blog “Thể thao”"));
        }

        @Test
        @DisplayName("UTC-023 Đã đúng trạng thái thì không ghi gì")
        void utc023_sameState() {
            assertThat(service.setActive(MOD, 20, false).changed()).isFalse();
            assertThat(service.setActive(MOD, 14, true).changed()).isFalse();      // showing "Khác" is harmless
            verify(repository, never()).setActive(anyLong(), anyBoolean());
            assertNothingLogged();
        }

        @Test
        @DisplayName("UTC-024 Thiếu lựa chọn ẩn/hiện → 400, không khóa bảng")
        void utc024_missingChoice() {
            assertApiError(() -> service.setActive(MOD, 5, null), HttpStatus.BAD_REQUEST, "Hãy chọn ẩn hoặc hiện chủ đề.");
            verify(repository, never()).lockAll();
        }

        @Test
        @DisplayName("UTC-025 “Khác” và “Cảnh báo lừa đảo” không ẩn được")
        void utc025_hideLocked() {
            assertApiError(() -> service.setActive(MOD, 14, false), HttpStatus.BAD_REQUEST,
                    "Không thể ẩn chủ đề “Khác”. " + ModeratorTopicService.LOCKED_OTHER);
            assertApiError(() -> service.setActive(MOD, 2, false), HttpStatus.BAD_REQUEST,
                    "Không thể ẩn chủ đề “Cảnh báo lừa đảo”. " + ModeratorTopicService.LOCKED_SCAM);
            verify(repository, never()).setActive(anyLong(), anyBoolean());
        }

        @Test
        @DisplayName("UTC-026 Chủ đề không còn → 404")
        void utc026_notFound() {
            assertApiError(() -> service.setActive(MOD, 999, false), HttpStatus.NOT_FOUND, ModeratorTopicService.NOT_FOUND);
        }
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("05. reorder – Sắp xếp chủ đề (UTC-027 → UTC-030)")
    class ReorderTests {

        @Test
        @DisplayName("UTC-027 Lưu thứ tự mới (cả chủ đề đang ẩn) và ghi tên theo thứ tự cũ, mới")
        void utc027_reorder_saves() {
            assertThat(service.reorder(MOD, List.of(20L, 5L, 2L, 1L))).isTrue();
            verify(repository).setOrder(List.of(20L, 5L, 2L, 1L));
            verify(activityLog).recordLog(MOD, "BLOG_TOPIC_REORDERED", "BLOG_TOPIC", null,
                    Map.of("order", List.of("Kinh nghiệm", "Cảnh báo lừa đảo", "Nhà ở", "Thể thao")),
                    Map.of("order", List.of("Thể thao", "Nhà ở", "Cảnh báo lừa đảo", "Kinh nghiệm")),
                    "Sắp xếp lại thứ tự chủ đề blog");
        }

        @Test
        @DisplayName("UTC-028 Thứ tự như cũ thì không ghi gì")
        void utc028_reorder_unchanged() {
            assertThat(service.reorder(MOD, List.of(1L, 2L, 5L, 20L))).isFalse();
            verify(repository, never()).setOrder(any());
            assertNothingLogged();
        }

        @Test
        @DisplayName("UTC-029 Danh sách không khớp (thiếu, có “Khác”, lặp, lạ, rỗng) → 409")
        void utc029_reorder_listChanged() {
            for (List<Long> wrong : List.of(List.of(1L, 2L, 5L), List.of(1L, 2L, 5L, 20L, 14L), List.of(1L, 2L, 5L, 5L),
                    List.of(1L, 2L, 5L, 99L), List.<Long>of())) {
                assertApiError(() -> service.reorder(MOD, wrong), HttpStatus.CONFLICT, ModeratorTopicService.LIST_CHANGED);
            }
            verify(repository, never()).setOrder(any());
        }

        @Test
        @DisplayName("UTC-030 Không có danh sách hoặc có phần tử null → 400")
        void utc030_reorder_invalid() {
            assertApiError(() -> service.reorder(MOD, null), HttpStatus.BAD_REQUEST, "Danh sách chủ đề không hợp lệ.");
            assertApiError(() -> service.reorder(MOD, Arrays.asList(1L, null)), HttpStatus.BAD_REQUEST,
                    "Danh sách chủ đề không hợp lệ.");
            verify(repository, never()).lockAll();
        }
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("06. delete – Xóa chủ đề, bài chuyển sang “Khác” (UTC-031 → UTC-034)")
    class DeleteTests {

        @Test
        @DisplayName("UTC-031 Khóa bảng, đếm, chuyển bài sang “Khác” rồi mới xóa; ghi nhật ký")
        void utc031_delete_movesThenDeletes() {
            when(repository.linkedByKind(5)).thenReturn(Map.of("POST", 6L, "QA", 2L));
            when(repository.interestedMembers(5)).thenReturn(4L);
            Deleted deleted = service.delete(MOD, 5);
            assertThat(deleted).isEqualTo(new Deleted(5, "Nhà ở", 6, 2, 4));
            InOrder order = inOrder(repository, activityLog);
            order.verify(repository).lockAll();
            order.verify(repository).linkedByKind(5);
            order.verify(repository).moveLinks(5, 14);
            order.verify(repository).delete(5);
            @SuppressWarnings({"unchecked", "rawtypes"})
            ArgumentCaptor<Map<String, ?>> old = ArgumentCaptor.forClass((Class) Map.class);
            order.verify(activityLog).recordLog(eq(MOD), eq("BLOG_TOPIC_DELETED"), eq("BLOG_TOPIC"), eq(5L),
                    old.capture(), isNull(), eq("Xóa chủ đề blog “Nhà ở”: 6 bài viết và 2 câu hỏi chuyển sang “Khác”"));
            assertThat(Map.<String, Object>copyOf(old.getValue())).containsEntry("posts", 6L).containsEntry("questions", 2L)
                    .containsEntry("members", 4L).containsEntry("name", "Nhà ở");
        }

        @Test
        @DisplayName("UTC-032 “Khác” và “Cảnh báo lừa đảo” không xóa được, không bài nào bị chuyển")
        void utc032_delete_locked() {
            assertApiError(() -> service.delete(MOD, 14), HttpStatus.BAD_REQUEST,
                    "Không thể xóa chủ đề “Khác”. " + ModeratorTopicService.LOCKED_OTHER);
            assertApiError(() -> service.delete(MOD, 2), HttpStatus.BAD_REQUEST,
                    "Không thể xóa chủ đề “Cảnh báo lừa đảo”. " + ModeratorTopicService.LOCKED_SCAM);
            verify(repository, never()).moveLinks(anyLong(), anyLong());
            verify(repository, never()).delete(anyLong());
        }

        @Test
        @DisplayName("UTC-033 Chủ đề không còn → 404")
        void utc033_delete_notFound() {
            assertApiError(() -> service.delete(MOD, 999), HttpStatus.NOT_FOUND, ModeratorTopicService.NOT_FOUND);
        }

        @Test
        @DisplayName("UTC-034 Không có “Khác” để chuyển bài sang → 409, không xóa")
        void utc034_delete_noOther() {
            when(repository.lockAll()).thenReturn(new ArrayList<>(List.of(EXPERIENCE, HOUSING)));
            assertApiError(() -> service.delete(MOD, 5), HttpStatus.CONFLICT, ModeratorTopicService.NO_OTHER);
            verify(repository, never()).delete(anyLong());
        }
    }

    // =================================================================================================================
    @Nested
    @TestMethodOrder(MethodOrderer.DisplayName.class)
    @DisplayName("07. otherPosts – Bài trong “Khác” (UTC-035 → UTC-037)")
    class OtherPostsTests {

        @Test
        @DisplayName("UTC-035 Trang được giữ trong 0–199, 10 bài một trang")
        void utc035_otherPosts_pageKept() {
            when(repository.countOtherPosts(14)).thenReturn(25L);
            OtherPostPage first = service.otherPosts(-3);
            assertThat(List.of(first.page(), first.size())).containsExactly(0, 10);
            assertThat(first.total()).isEqualTo(25);
            verify(repository).otherPosts(14, ModeratorTopicService.EXCERPT, 10, 0);
            assertThat(service.otherPosts(5000).page()).isEqualTo(199);
            verify(repository).otherPosts(14, ModeratorTopicService.EXCERPT, 10, 1990);
        }

        @Test
        @DisplayName("UTC-036 Không có “Khác” thì danh sách rỗng")
        void utc036_otherPosts_noOther() {
            when(repository.topics()).thenReturn(List.of(EXPERIENCE));
            OtherPostPage page = service.otherPosts(0);
            assertThat(page.items()).isEmpty();
            assertThat(page.total()).isZero();
            verify(repository, never()).otherPosts(anyLong(), anyInt(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("UTC-037 Đoạn trích một dòng, cắt ở 200 ký tự với “…”")
        void utc037_excerpt() {
            assertThat(ModeratorTopicRepository.excerpt("Dòng 1\n\n  dòng   2 ", false, 200)).isEqualTo("Dòng 1 dòng 2");
            assertThat(ModeratorTopicRepository.excerpt("x".repeat(250), false, 200)).isEqualTo("x".repeat(200) + "…");
            assertThat(ModeratorTopicRepository.excerpt("Câu " + "y".repeat(10), true, 200)).isEqualTo("Câu yyyyyyyyyy…");
            assertThat(ModeratorTopicRepository.excerpt("ab cd", false, 3)).isEqualTo("ab…");
            assertThat(ModeratorTopicRepository.excerpt(null, true, 200)).isEmpty();
            assertThat(ModeratorTopicRepository.excerpt("🍜".repeat(5), false, 3)).isEqualTo("🍜🍜🍜…");
        }
    }
}
