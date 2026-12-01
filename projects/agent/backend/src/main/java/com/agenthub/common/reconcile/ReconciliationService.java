package com.agenthub.common.reconcile;

import com.agenthub.usage.service.UsageDailyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * 一致性对账，契约见 05 §6.4。
 *
 * <p>所有修复动作幂等，失败后下一次定时任务会重复执行；输出修复条数与耗时便于告警。</p>
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);
    private static final int BATCH = 500;
    private static final int MAX_ROUNDS = 20;
    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);

    private final ReconciliationMapper mapper;
    private final UsageDailyService usageDailyService;

    public ReconciliationService(ReconciliationMapper mapper, UsageDailyService usageDailyService) {
        this.mapper = mapper;
        this.usageDailyService = usageDailyService;
    }

    /**
     * 每日 04:00：删除无对应版本的孤立引用。
     */
    public int reconcileOrphanCitations() {
        long startedAt = System.currentTimeMillis();
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            int count = mapper.deleteOrphanCitations(BATCH);
            removed += count;
            if (count < BATCH) {
                break;
            }
        }
        log.info("孤立引用对账完成 removed={} costMs={}", removed, System.currentTimeMillis() - startedAt);
        return removed;
    }

    /**
     * 每日 04:20：重算知识库文档数与切片数。
     */
    public int recalibrateKnowledgeBaseCounts() {
        long startedAt = System.currentTimeMillis();
        int updated = mapper.recalibrateKnowledgeBaseCounts();
        log.info("计数校准完成 updated={} costMs={}", updated, System.currentTimeMillis() - startedAt);
        return updated;
    }

    /**
     * 每日 05:00：Redis 日计数与 {@code usage_daily} 对账，以明细为准修正。
     */
    public int reconcileUsage() {
        LocalDate today = LocalDate.now(EAST8);
        int mismatched = usageDailyService.reconcile(today.minusDays(1));
        mismatched += usageDailyService.reconcile(today);
        log.info("用量对账完成 date={}..{} mismatchedUsers={}", today.minusDays(1), today, mismatched);
        return mismatched;
    }
}
