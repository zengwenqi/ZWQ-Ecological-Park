package com.agenthub.announcement;

import com.agenthub.announcement.dto.CreateAnnouncementRequest;
import com.agenthub.announcement.vo.AnnouncementReadStatsVO;
import com.agenthub.announcement.vo.AnnouncementVO;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员公告接口，契约见 05 §12.14。
 */
@RestController
@RequestMapping("/admin/announcements")
public class AdminAnnouncementController {

    private final AnnouncementService announcementService;

    public AdminAnnouncementController(AnnouncementService announcementService) {
        this.announcementService = announcementService;
    }

    @GetMapping
    public Result<PageResult<AnnouncementVO>> list(@RequestParam(required = false) String status,
                                                   @RequestParam(defaultValue = "1") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return Result.ok(announcementService.adminList(status, page, size));
    }

    @PostMapping
    public ResponseEntity<Result<AnnouncementVO>> create(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody CreateAnnouncementRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(announcementService.create(principal.userId(), request)));
    }

    /** 立即发布草稿或定时公告。 */
    @PostMapping("/{id}/publish")
    public Result<AnnouncementVO> publish(@PathVariable String id) {
        return Result.ok(announcementService.publish(id));
    }

    /** 公告阅读统计：已读人数 / 当前有效用户数。 */
    @GetMapping("/{id}/read-stats")
    public Result<AnnouncementReadStatsVO> readStats(@PathVariable String id) {
        return Result.ok(announcementService.readStats(id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id) {
        announcementService.delete(id);
        return Result.ok();
    }
}
