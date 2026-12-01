package com.agenthub.chat.routing;

import com.agenthub.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ModelRouterTest {

    private static final AppProperties.Agent.ModelRouting ENABLED =
            new AppProperties.Agent.ModelRouting(true, "deepseek-chat", "deepseek-reasoner", 60, 200, false);

    @Test
    void routing_disabled_keeps_configured_default_model() {
        ModelRouter router = router(
                new AppProperties.Agent.ModelRouting(false, "deepseek-chat", "deepseek-reasoner", 60, 200, false));

        ModelRouter.ModelDecision decision = router.decide("deep", "manual", "长".repeat(300),
                List.of("kb-1"), 1, List.of("weather.get_weather"));

        assertThat(decision.model()).isEqualTo("deepseek-chat");
        assertThat(decision.tier()).isEqualTo("default");
        assertThat(decision.reason()).isEqualTo("routing_disabled");
        assertThat(decision.complexity()).isEqualTo(95);
    }

    @Test
    void fast_route_uses_economy_model() {
        ModelRouter router = router(ENABLED);

        ModelRouter.ModelDecision decision = router.decide("fast", "manual", "你好", List.of(), 0, List.of());

        assertThat(decision.model()).isEqualTo("deepseek-chat");
        assertThat(decision.tier()).isEqualTo("economy");
        assertThat(decision.reason()).isEqualTo("fast_route");
        assertThat(decision.complexity()).isEqualTo(10);
    }

    @Test
    void complex_deep_request_uses_quality_model() {
        ModelRouter router = router(ENABLED);

        ModelRouter.ModelDecision decision = router.decide("deep", "manual", "长".repeat(220),
                List.of("kb-1"), 0, List.of());

        assertThat(decision.model()).isEqualTo("deepseek-reasoner");
        assertThat(decision.tier()).isEqualTo("quality");
        assertThat(decision.reason()).isEqualTo("high_complexity");
        assertThat(decision.complexity()).isEqualTo(75);
    }

    @Test
    void simple_deep_request_stays_economy() {
        ModelRouter router = router(ENABLED);

        ModelRouter.ModelDecision decision = router.decide("deep", "manual", "你好", List.of(), 0, List.of());

        assertThat(decision.model()).isEqualTo("deepseek-chat");
        assertThat(decision.tier()).isEqualTo("economy");
        assertThat(decision.reason()).isEqualTo("below_threshold");
        assertThat(decision.complexity()).isEqualTo(40);
    }

    @Test
    void tools_force_economy_when_quality_model_lacks_tool_support() {
        ModelRouter router = router(ENABLED);

        ModelRouter.ModelDecision decision = router.decide("deep", "manual", "长".repeat(220),
                List.of(), 0, List.of("weather.get_weather"));

        assertThat(decision.complexity()).isEqualTo(70);
        assertThat(decision.model()).isEqualTo("deepseek-chat");
        assertThat(decision.tier()).isEqualTo("economy");
        assertThat(decision.reason()).isEqualTo("tool_capability");
    }

    @Test
    void tools_can_use_quality_when_supported() {
        ModelRouter router = router(
                new AppProperties.Agent.ModelRouting(true, "deepseek-chat", "deepseek-reasoner", 60, 200, true));

        ModelRouter.ModelDecision decision = router.decide("deep", "manual", "长".repeat(220),
                List.of(), 0, List.of("weather.get_weather"));

        assertThat(decision.model()).isEqualTo("deepseek-reasoner");
        assertThat(decision.tier()).isEqualTo("quality");
        assertThat(decision.reason()).isEqualTo("high_complexity");
    }

    @Test
    void degraded_route_uses_economy_even_for_complex_request() {
        ModelRouter router = router(ENABLED);

        ModelRouter.ModelDecision decision = router.decide("deep", "degraded", "长".repeat(220),
                List.of("kb-1"), 0, List.of());

        assertThat(decision.model()).isEqualTo("deepseek-chat");
        assertThat(decision.tier()).isEqualTo("economy");
        assertThat(decision.reason()).isEqualTo("fast_route");
    }

    private ModelRouter router(AppProperties.Agent.ModelRouting routing) {
        AppProperties properties = mock(AppProperties.class);
        AppProperties.Agent agent = mock(AppProperties.Agent.class);
        when(properties.agent()).thenReturn(agent);
        when(agent.model()).thenReturn("deepseek-chat");
        when(agent.modelRouting()).thenReturn(routing);
        return new ModelRouter(properties);
    }
}
