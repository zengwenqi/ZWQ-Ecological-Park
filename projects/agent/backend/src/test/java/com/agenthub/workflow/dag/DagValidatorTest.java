package com.agenthub.workflow.dag;

import com.agenthub.prompt.service.PromptService;
import com.agenthub.tool.service.ToolAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DAG 校验规则 V1~V10 的单元测试，规则定义见 04 §11.3。
 */
class DagValidatorTest {

    private ToolAccessService toolAccessService;
    private PromptService promptService;
    private DagValidator validator;

    @BeforeEach
    void setUp() {
        toolAccessService = mock(ToolAccessService.class);
        promptService = mock(PromptService.class);
        when(toolAccessService.isAuthorized(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(true);
        when(promptService.isAvailable(anyString())).thenReturn(true);
        validator = new DagValidator(toolAccessService, promptService);
    }

    @Test
    void acceptsLinearGraph() {
        DagDefinition dag = dag(
                List.of(llm("a", Map.of("prompt", "{{vars.question}}")), llm("b", Map.of())),
                List.of(edge("e1", "a", "b", null)));
        dag = new DagDefinition(1, Map.of("question", "你好"), dag.nodes(), dag.edges());

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void reportsDuplicateNodeId() {
        DagDefinition dag = dag(List.of(llm("a", Map.of()), llm("a", Map.of())), List.of());

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V1");
    }

    @Test
    void reportsUnsupportedNodeType() {
        DagDefinition dag = dag(List.of(node("a", "agent", Map.of())), List.of());

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("TYPE");
    }

    @Test
    void reportsMissingEdgeEndpoint() {
        DagDefinition dag = dag(List.of(llm("a", Map.of())), List.of(edge("e1", "a", "missing", null)));

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V2");
    }

    @Test
    void reportsCycle() {
        DagDefinition dag = dag(
                List.of(llm("a", Map.of()), llm("b", Map.of())),
                List.of(edge("e1", "a", "b", null), edge("e2", "b", "a", null)));

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V3", "V5");
    }

    @Test
    void reportsNodeLimit() {
        List<DagNode> nodes = new ArrayList<>();
        for (int index = 0; index <= DagValidator.MAX_NODES; index++) {
            nodes.add(llm("n" + index, Map.of()));
        }

        ValidationResult result = validator.validate(dag(nodes, List.of()), "u1", "user");

        assertThat(ruleCodes(result)).contains("V4");
    }

    @Test
    void requiresSingleEntry() {
        DagDefinition dag = dag(List.of(llm("a", Map.of()), llm("b", Map.of())), List.of());

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V5");
    }

    @Test
    void requiresCompleteConditionBranches() {
        DagDefinition dag = dag(
                List.of(
                        condition("c", Map.of("left", "{{inputs.flag}}", "op", "eq", "right", "1")),
                        llm("yes", Map.of()),
                        llm("no", Map.of())),
                List.of(edge("e1", "c", "yes", "true"), edge("e2", "c", "no", null)));

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V6");
    }

    @Test
    void acceptsConditionWithBothBranches() {
        DagDefinition dag = dag(
                List.of(
                        condition("c", Map.of("left", "{{inputs.flag}}", "op", "eq", "right", "1")),
                        llm("yes", Map.of()),
                        llm("no", Map.of())),
                List.of(edge("e1", "c", "yes", "true"), edge("e2", "c", "no", "false")));

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(result.valid()).isTrue();
    }

    @Test
    void reportsUndefinedVariable() {
        DagDefinition dag = dag(List.of(llm("a", Map.of("prompt", "{{vars.missing}}"))), List.of());

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V7");
        assertThat(result.errors().get(0).message()).contains("missing");
    }

    @Test
    void allowsInputsAndUpstreamReferences() {
        DagDefinition dag = dag(
                List.of(
                        llm("a", Map.of("prompt", "{{inputs.question}}")),
                        llm("b", Map.of("prompt", "{{a.text}}"))),
                List.of(edge("e1", "a", "b", null)));

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(result.valid()).isTrue();
    }

    @Test
    void reportsIncompleteToolConfig() {
        DagDefinition dag = dag(List.of(node("t", DagNode.TYPE_TOOL, Map.of("server", "filesystem"))), List.of());

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V8");
    }

    @Test
    void reportsUnauthorizedTool() {
        when(toolAccessService.isAuthorized(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(false);
        DagDefinition dag = dag(
                List.of(node("t", DagNode.TYPE_TOOL, Map.of("server", "filesystem", "tool", "read_file"))),
                List.of());

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V9");
    }

    @Test
    void reportsUnavailablePrompt() {
        when(promptService.isAvailable(anyString())).thenReturn(false);
        DagDefinition dag = dag(List.of(llm("a", Map.of("promptId", "workflow.llm.default"))), List.of());

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V10");
    }

    @Test
    void reportsEmptyDag() {
        ValidationResult result = validator.validate(DagDefinition.empty(), "u1", "user");

        assertThat(result.valid()).isFalse();
        assertThat(ruleCodes(result)).contains("V5");
    }

    @Test
    void toleratesNullDag() {
        ValidationResult result = validator.validate(null, "u1", "user");

        assertThat(result.valid()).isFalse();
        assertThat(ruleCodes(result)).contains("V5");
    }

    @Test
    void reportsConditionEdgeWithoutBranch() {
        DagDefinition dag = dag(
                List.of(
                        condition("c", Map.of("left", "{{inputs.flag}}", "op", "eq", "right", "1")),
                        llm("yes", Map.of()),
                        llm("no", Map.of())),
                List.of(edge("e1", "c", "yes", "true"), edge("e2", "c", "no", null)));

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V11");
    }

    @Test
    void reportsDuplicateConditionBranch() {
        DagDefinition dag = dag(
                List.of(
                        condition("c", Map.of("left", "{{inputs.flag}}", "op", "eq", "right", "1")),
                        llm("yes", Map.of()),
                        llm("no", Map.of())),
                List.of(edge("e1", "c", "yes", "true"), edge("e2", "c", "no", "true")));

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V11");
    }

    @Test
    void rejectsBranchOnNonConditionEdge() {
        DagDefinition dag = dag(
                List.of(llm("a", Map.of()), llm("b", Map.of())),
                List.of(edge("e1", "a", "b", "true")));

        ValidationResult result = validator.validate(dag, "u1", "user");

        assertThat(ruleCodes(result)).contains("V11");
    }

    private static List<String> ruleCodes(ValidationResult result) {
        return result.errors().stream().map(ValidationError::rule).toList();
    }

    private static DagDefinition dag(List<DagNode> nodes, List<DagEdge> edges) {
        return new DagDefinition(1, Map.of(), nodes, edges);
    }

    private static DagNode llm(String id, Map<String, Object> config) {
        return node(id, DagNode.TYPE_LLM, config);
    }

    private static DagNode condition(String id, Map<String, Object> config) {
        return node(id, DagNode.TYPE_CONDITION, config);
    }

    private static DagNode node(String id, String type, Map<String, Object> config) {
        return new DagNode(id, type, id, new LinkedHashMap<>(config), new DagNode.Position(0, 0));
    }

    private static DagEdge edge(String id, String source, String target, String when) {
        return new DagEdge(id, source, target, when);
    }
}
