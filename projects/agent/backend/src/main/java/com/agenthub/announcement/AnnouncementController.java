package com.agenthub.announcement;

import com.agenthub.announcement.vo.AnnouncementVO;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户侧公告接口，契约见 05 §12.14 与 §12.20。
 */
@RestController
@RequestMapping("/announcements")
public class AnnouncementController {

    private final AnnouncementService announcementService;

    public AnnouncementController(AnnouncementService announcementService) {
        this.announcementService = announcementService;
    }

    @GetMapping("/active")
    public Result<List<AnnouncementVO>> active(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(announcementService.listActive(principal.userId()));
    }

    /** 当前用户未读的有效公告数量。 */
    @GetMapping("/unread-count")
    public Result<Long> unreadCount(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(announcementService.unreadCount(principal.userId()));
    }

    @PostMapping("/{id}/read")
    public Result<Void> markRead(@AuthenticationPrincipal AuthPrincipal principal,
                                 @PathVariable String id) {
        announcementService.markRead(principal.userId(), id);
        return Result.ok();
    }

    @PostMapping("/read-all")
    public Result<Integer> markAllRead(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(announcementService.markAllRead(principal.userId()));
    }
}
