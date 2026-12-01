package com.agenthub.common.reconcile;

import com.agenthub.usage.service.UsageDailyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReconciliationServiceTest {

    @Mock
    private ReconciliationMapper mapper;
    @Mock
    private UsageDailyService usageDailyService;

    private ReconciliationService service;

    @BeforeEach
    void setUp() {
        service = new ReconciliationService(mapper, usageDailyService);
    }

    @Test
    void orphanCitationsAreDeletedInBatches() {
        when(mapper.deleteOrphanCitations(500)).thenReturn(500).thenReturn(12).thenReturn(0);

        assertThat(service.reconcileOrphanCitations()).isEqualTo(512);
    }

    @Test
    void usageReconcileCoversTodayAndYesterday() {
        when(usageDailyService.reconcile(any())).thenReturn(1);

        assertThat(service.reconcileUsage()).isEqualTo(2);
    }

    @Test
    void knowledgeBaseCountsAreRecalibrated() {
        when(mapper.recalibrateKnowledgeBaseCounts()).thenReturn(4);

        assertThat(service.recalibrateKnowledgeBaseCounts()).isEqualTo(4);
    }
}
