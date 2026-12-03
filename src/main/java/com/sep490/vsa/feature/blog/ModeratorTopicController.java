package com.sep490.vsa.feature.blog;

import com.sep490.vsa.common.dto.ApiResponse;
import com.sep490.vsa.common.security.AppUserPrincipal;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Board;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Deleted;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.NameRequest;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.OrderRequest;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.OtherPostPage;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.Saved;
import com.sep490.vsa.feature.blog.ModeratorTopicDtos.VisibilityRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * UC-M09 "Chủ đề blog" (page {@code /moderator/topics}); {@code /api/moderator/**} needs the MODERATOR role
 * (SecurityConfig).
 */
@RestController
@RequestMapping("/api/moderator/blog-topics")
public class ModeratorTopicController {

    private final ModeratorTopicService service;

    public ModeratorTopicController(ModeratorTopicService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<Board> board() {
        return ApiResponse.ok("OK", service.board());
    }

    @PostMapping
    public ApiResponse<Saved> create(@RequestBody(required = false) NameRequest request,
                                     @AuthenticationPrincipal AppUserPrincipal me) {
        Saved saved = service.create(me.id(), request == null ? null : request.name());
        return ApiResponse.ok("Đã thêm chủ đề “" + saved.name() + "”.", saved);
    }

    @PutMapping("/{id:\\d+}")
    public ApiResponse<Saved> rename(@PathVariable long id, @RequestBody(required = false) NameRequest request,
                                     @AuthenticationPrincipal AppUserPrincipal me) {
        Saved saved = service.rename(me.id(), id, request == null ? null : request.name());
        return ApiResponse.ok(saved.changed() ? "Đã đổi tên chủ đề thành “" + saved.name() + "”." : "Không có thay đổi nào.",
                saved);
    }

    @PutMapping("/{id:\\d+}/visibility")
    public ApiResponse<Saved> visibility(@PathVariable long id, @RequestBody(required = false) VisibilityRequest request,
                                         @AuthenticationPrincipal AppUserPrincipal me) {
        Saved saved = service.setActive(me.id(), id, request == null ? null : request.active());
        String message = !saved.changed() ? "Không có thay đổi nào."
                : saved.active() ? "Đã hiện lại chủ đề “" + saved.name() + "”."
                : "Đã ẩn chủ đề “" + saved.name() + "”. Thành viên không chọn hay lọc theo chủ đề này nữa.";
        return ApiResponse.ok(message, saved);
    }

    @PutMapping("/order")
    public ApiResponse<Void> reorder(@RequestBody(required = false) OrderRequest request,
                                     @AuthenticationPrincipal AppUserPrincipal me) {
        boolean changed = service.reorder(me.id(), request == null ? null : request.topicIds());
        return ApiResponse.ok(changed ? "Đã lưu thứ tự chủ đề." : "Không có thay đổi nào.", null);
    }

    @DeleteMapping("/{id:\\d+}")
    public ApiResponse<Deleted> delete(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal me) {
        Deleted deleted = service.delete(me.id(), id);
        long moved = deleted.posts() + deleted.questions();
        String message = "Đã xóa chủ đề “" + deleted.name() + "”." + (moved == 0 ? ""
                : " " + deleted.posts() + " bài viết và " + deleted.questions() + " câu hỏi chuyển sang “Khác”.");
        return ApiResponse.ok(message, deleted);
    }

    @GetMapping("/other-posts")
    public ApiResponse<OtherPostPage> otherPosts(@RequestParam(defaultValue = "0") int page) {
        return ApiResponse.ok("OK", service.otherPosts(page));
    }
}
