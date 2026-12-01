package com.agenthub.notification;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.notification.dto.NotificationBatchRequest;
import com.agenthub.notification.dto.UpdateNotificationPreferencesRequest;
import com.agenthub.notification.vo.NotificationPreferenceVO;
import com.agenthub.notification.vo.NotificationVO;
import com.agenthub.notification.vo.UnreadCountVO;
import jakarta.validation.Valid;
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

import java.util.List;

/**
 * 站内通知接口，契约见 05 §12.11 与 §12.12。
 */
@RestController
@RequestMapping("/notifications")
public class NotificationController {

    private final NotificationService notificationService;
    private final NotificationPreferenceService preferenceService;

    public NotificationController(NotificationService notificationService,
                                  NotificationPreferenceService preferenceService) {
        this.notificationService = notificationService;
        this.preferenceService = preferenceService;
    }

    @GetMapping
    public Result<PageResult<NotificationVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @RequestParam(required = false) String type,
                                                   @RequestParam(defaultValue = "false") boolean unreadOnly,
                                                   @RequestParam(defaultValue = "1") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return Result.ok(notificationService.list(principal.userId(), type, unreadOnly, page, size));
    }

    @GetMapping("/unread-count")
    public Result<UnreadCountVO> unreadCount(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(new UnreadCountVO(notificationService.unreadCount(principal.userId())));
    }

    @PostMapping("/read-all")
    public Result<Void> markAllRead(@AuthenticationPrincipal AuthPrincipal principal) {
        notificationService.markAllRead(principal.userId());
        return Result.ok();
    }

    @GetMapping("/preferences")
    public Result<List<NotificationPreferenceVO>> preferences(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(preferenceService.list(principal.userId()));
    }

    @PutMapping("/preferences")
    public Result<List<NotificationPreferenceVO>> updatePreferences(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody UpdateNotificationPreferencesRequest request) {
        return Result.ok(preferenceService.update(principal.userId(), request));
    }

    @PostMapping("/batch-read")
    public Result<Integer> batchRead(@AuthenticationPrincipal AuthPrincipal principal,
                                     @Valid @RequestBody NotificationBatchRequest request) {
        return Result.ok(notificationService.markReadBatch(principal.userId(), request.ids()));
    }

    @DeleteMapping("/batch")
    public Result<Integer> batchDelete(@AuthenticationPrincipal AuthPrincipal principal,
                                       @Valid @RequestBody NotificationBatchRequest request) {
        return Result.ok(notificationService.deleteBatch(principal.userId(), request.ids()));
    }

    /** 按类型清空本人通知，type 取 quota/security/eval/workflow/system。 */
    @DeleteMapping
    public Result<Integer> clearByType(@AuthenticationPrincipal AuthPrincipal principal,
                                       @RequestParam String type) {
        return Result.ok(notificationService.deleteByType(principal.userId(), type));
    }

    @PostMapping("/{id}/read")
    public Result<NotificationVO> markRead(@AuthenticationPrincipal AuthPrincipal principal,
                                           @PathVariable String id) {
        return Result.ok(notificationService.markRead(principal.userId(), id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                               @PathVariable String id) {
        notificationService.delete(principal.userId(), id);
        return Result.ok();
    }
}
