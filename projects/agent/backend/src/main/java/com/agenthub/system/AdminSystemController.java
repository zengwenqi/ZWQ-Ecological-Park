package com.agenthub.system;

import com.agenthub.common.api.Result;
import com.agenthub.system.dto.SaveAlertChannelRequest;
import com.agenthub.system.dto.UpdateAlertSettingRequest;
import com.agenthub.system.vo.SystemAlertChannelVO;
import com.agenthub.system.vo.SystemAlertSettingVO;
import com.agenthub.system.vo.SystemCheckRecordVO;
import com.agenthub.system.vo.SystemSelfCheckVO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 * 管理端系统自检接口，契约见 05 §12.22、§12.25、§12.27。
 *
 * <p>实时检测同时写入历史，便于在不等待定时任务的情况下看到趋势。</p>
 */
@RestController
@RequestMapping("/admin/system")
public class AdminSystemController {

    private final SystemSelfCheckService selfCheckService;
    private final SystemCheckHistoryService historyService;
    private final SystemAlertSettingService alertSettingService;
    private final SystemAlertChannelService alertChannelService;

    public AdminSystemController(SystemSelfCheckService selfCheckService,
                                 SystemCheckHistoryService historyService,
                                 SystemAlertSettingService alertSettingService,
                                 SystemAlertChannelService alertChannelService) {
        this.selfCheckService = selfCheckService;
        this.historyService = historyService;
        this.alertSettingService = alertSettingService;
        this.alertChannelService = alertChannelService;
    }

    @GetMapping("/self-check")
    public Result<SystemSelfCheckVO> selfCheck() {
        return Result.ok(historyService.checkAndRecord(selfCheckService));
    }

    @GetMapping("/self-check/history")
    public Result<List<SystemCheckRecordVO>> history(@RequestParam(defaultValue = "20") int limit) {
        return Result.ok(historyService.history(limit));
    }

    /** N-3：全局开关与静默时段配置。 */
    @GetMapping("/alert-settings")
    public Result<SystemAlertSettingVO> alertSettings() {
        return Result.ok(alertSettingService.get());
    }

    @PutMapping("/alert-settings")
    public Result<SystemAlertSettingVO> updateAlertSettings(@RequestBody UpdateAlertSettingRequest request) {
        return Result.ok(alertSettingService.update(request));
    }

    /** 向全部启用通道发送测试消息，返回是否全部成功。 */
    @PostMapping("/alert-settings/test")
    public Result<Boolean> testAlertSettings() {
        return Result.ok(alertSettingService.test());
    }

    /** O-3：告警通道列表。 */
    @GetMapping("/alert-channels")
    public Result<List<SystemAlertChannelVO>> alertChannels() {
        return Result.ok(alertChannelService.list());
    }

    @PostMapping("/alert-channels")
    public ResponseEntity<Result<SystemAlertChannelVO>> createAlertChannel(
            @RequestBody SaveAlertChannelRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(alertChannelService.create(request)));
    }

    @PutMapping("/alert-channels/{id}")
    public Result<SystemAlertChannelVO> updateAlertChannel(@PathVariable("id") String id,
                                                           @RequestBody SaveAlertChannelRequest request) {
        return Result.ok(alertChannelService.update(id, request));
    }

    @DeleteMapping("/alert-channels/{id}")
    public Result<Boolean> deleteAlertChannel(@PathVariable("id") String id) {
        alertChannelService.delete(id);
        return Result.ok(true);
    }

    /** 向指定通道发送测试消息，忽略全局开关与级别过滤。 */
    @PostMapping("/alert-channels/{id}/test")
    public Result<Boolean> testAlertChannel(@PathVariable("id") String id) {
        return Result.ok(alertChannelService.test(id));
    }
}
