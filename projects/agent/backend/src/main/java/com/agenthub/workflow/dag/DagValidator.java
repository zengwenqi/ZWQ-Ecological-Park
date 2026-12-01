package com.agenthub.workflow.dag;

import com.agenthub.prompt.service.PromptService;
import com.agenthub.tool.service.ToolAccessService;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DAG 校验器，规则编号见 04 §11.3。
 *
 * <p>保存与运行前都会调用；V9 依据当前用户工具授权判定，V10 要求引用的 Prompt 存在启用版本。
 * LLM 节点的 {@code promptId} 可选，缺省时运行期使用内置模板。</p>
 */
@Component
public class DagValidator {

    public static final int MAX_NODES = 20;
    private static final Set<String> CONDITION_OPS =
            Set.of("eq", "ne", "gt", "gte", "lt", "lte", "contains", "regex", "empty");
    private static final Pattern VARIABLE = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");

    private final ToolAccessService toolAccessService;
    private final PromptService promptService;

    public DagValidator(ToolAccessService toolAccessService, PromptService promptService) {
        this.toolAccessService = toolAccessService;
        this.promptService = promptService;
    }

    public ValidationResult validate(DagDefinition dag, String userId, String role) {
        if (dag == null) {
            dag = DagDefinition.empty();
        }
        List<ValidationError> errors = new ArrayList<>();
        Map<String, DagNode> nodes = nodeMap(dag.nodes(), errors);
        checkTypes(dag.nodes(), errors);
        checkNodeLimit(dag.nodes(), errors);
        checkEdges(dag, nodes.keySet(), errors);
        checkEdgeTypes(dag, nodes, errors);
        checkCycle(dag, errors);
        checkEntry(dag, errors);
        checkConditionBranches(dag, nodes, errors);
        checkRequiredConfig(nodes, errors);
        checkVariables(dag, nodes.keySet(), errors);
        checkTools(nodes, userId, role, errors);
        checkPrompts(nodes, errors);
        return errors.isEmpty() ? ValidationResult.ok() : ValidationResult.fail(errors);
    }

    private Map<String, DagNode> nodeMap(List<DagNode> nodes, List<ValidationError> errors) {
        Map<String, DagNode> map = new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        for (DagNode node : nodes) {
            if (!StringUtils.hasText(node.id())) {
                errors.add(new ValidationError("V1", null, "节点标识不能为空"));
                continue;
            }
            if (!seen.add(node.id())) {
                errors.add(new ValidationError("V1", node.id(), "节点标识重复：" + node.id()));
            }
            map.put(node.id(), node);
        }
        return map;
    }

    private void checkTypes(List<DagNode> nodes, List<ValidationError> errors) {
        for (DagNode node : nodes) {
            if (StringUtils.hasText(node.id()) && !DagNode.isSupportedType(node.type())) {
                errors.add(new ValidationError("TYPE", node.id(),
                        "节点类型不支持：" + (node.type() == null ? "空" : node.type())));
            }
        }
    }

    private void checkNodeLimit(List<DagNode> nodes, List<ValidationError> errors) {
        if (nodes.size() > MAX_NODES) {
            errors.add(new ValidationError("V4", null, "节点数量超过上限（" + MAX_NODES + " 个）"));
        }
    }

    private void checkEdges(DagDefinition dag, Set<String> nodeIds, List<ValidationError> errors) {
        for (DagEdge edge : dag.edges()) {
            if (!StringUtils.hasText(edge.source()) || !nodeIds.contains(edge.source())) {
                errors.add(new ValidationError("V2", edge.source(), "连线指向不存在的节点：" + edge.source()));
            }
            if (!StringUtils.hasText(edge.target()) || !nodeIds.contains(edge.target())) {
                errors.add(new ValidationError("V2", edge.target(), "连线指向不存在的节点：" + edge.target()));
            }
        }
    }

    /**
     * V11：连线类型必须匹配。条件节点出边只能带 {@code when=true/false} 且不可重复，
     * 其它节点的出边不允许携带分支标记。
     */
    private void checkEdgeTypes(DagDefinition dag, Map<String, DagNode> nodes, List<ValidationError> errors) {
        Map<String, Set<String>> branches = new LinkedHashMap<>();
        for (DagEdge edge : dag.edges()) {
            DagNode source = nodes.get(edge.source());
            if (source == null) {
                continue;
            }
            String when = StringUtils.hasText(edge.when()) ? edge.when().trim() : null;
            if (!DagNode.TYPE_CONDITION.equals(source.type())) {
                if (when != null) {
                    errors.add(new ValidationError("V11", edge.source(),
                            "非条件节点不支持分支标记：" + edge.id()));
                }
                continue;
            }
            if (!"true".equals(when) && !"false".equals(when)) {
                errors.add(new ValidationError("V11", edge.source(),
                        "条件节点出边必须指定 true 或 false 分支：" + edge.id()));
                continue;
            }
            Set<String> used = branches.computeIfAbsent(edge.source(), key -> new LinkedHashSet<>());
            if (!used.add(when)) {
                errors.add(new ValidationError("V11", edge.source(), "条件分支重复：" + when));
            }
        }
    }

    /**
     * Kahn 拓扑排序，剩余节点即环上节点。
     */
    private void checkCycle(DagDefinition dag, List<ValidationError> errors) {
        Map<String, Integer> degree = new HashMap<>();
        Map<String, List<String>> outgoing = new HashMap<>();
        for (DagNode node : dag.nodes()) {
            if (StringUtils.hasText(node.id())) {
                degree.putIfAbsent(node.id(), 0);
            }
        }
        for (DagEdge edge : dag.edges()) {
            if (degree.containsKey(edge.source()) && degree.containsKey(edge.target())) {
                degree.merge(edge.target(), 1, Integer::sum);
                outgoing.computeIfAbsent(edge.source(), key -> new ArrayList<>()).add(edge.target());
            }
        }
        Deque<String> queue = new ArrayDeque<>();
        degree.forEach((id, value) -> {
            if (value == 0) {
                queue.add(id);
            }
        });
        int visited = 0;
        while (!queue.isEmpty()) {
            String current = queue.poll();
            visited++;
            for (String next : outgoing.getOrDefault(current, List.of())) {
                if (degree.merge(next, -1, Integer::sum) == 0) {
                    queue.add(next);
                }
            }
        }
        if (visited < degree.size()) {
            List<String> remaining = degree.entrySet().stream()
                    .filter(entry -> entry.getValue() > 0)
                    .map(Map.Entry::getKey)
                    .toList();
            errors.add(new ValidationError("V3", null, "工作流存在环：" + String.join(" → ", remaining)));
        }
    }

    private void checkEntry(DagDefinition dag, List<ValidationError> errors) {
        if (dag.nodes().isEmpty()) {
            errors.add(new ValidationError("V5", null, "必须且只能有一个开始节点"));
            return;
        }
        Set<String> withIncoming = new LinkedHashSet<>();
        for (DagEdge edge : dag.edges()) {
            withIncoming.add(edge.target());
        }
        List<String> entries = dag.nodes().stream()
                .map(DagNode::id)
                .filter(StringUtils::hasText)
                .filter(id -> !withIncoming.contains(id))
                .toList();
        if (entries.size() != 1) {
            errors.add(new ValidationError("V5", null,
                    "必须且只能有一个开始节点，当前为 " + entries.size() + " 个"));
        }
    }

    private void checkConditionBranches(DagDefinition dag, Map<String, DagNode> nodes, List<ValidationError> errors) {
        for (DagNode node : nodes.values()) {
            if (!DagNode.TYPE_CONDITION.equals(node.type())) {
                continue;
            }
            Set<String> branches = new LinkedHashSet<>();
            for (DagEdge edge : dag.edges()) {
                if (node.id().equals(edge.source()) && StringUtils.hasText(edge.when())) {
                    branches.add(edge.when().trim());
                }
            }
            if (!branches.contains("true") || !branches.contains("false")) {
                errors.add(new ValidationError("V6", node.id(), "条件分支不完整：需要 true 与 false 两条出边"));
            }
        }
    }

    private void checkRequiredConfig(Map<String, DagNode> nodes, List<ValidationError> errors) {
        for (DagNode node : nodes.values()) {
            Map<String, Object> config = node.config();
            switch (node.type() == null ? "" : node.type()) {
                case DagNode.TYPE_TOOL -> {
                    if (!hasText(config.get("server")) || !hasText(config.get("tool"))) {
                        errors.add(new ValidationError("V8", node.id(), "节点配置不完整：缺少 server 或 tool"));
                    }
                }
                case DagNode.TYPE_RETRIEVER -> {
                    Object kbIds = config.get("kbIds");
                    if (!(kbIds instanceof List<?> list) || list.isEmpty()) {
                        errors.add(new ValidationError("V8", node.id(), "节点配置不完整：缺少 kbIds"));
                    }
                    Object topK = config.get("topK");
                    if (topK != null && (!(topK instanceof Number number)
                            || number.intValue() < 1 || number.intValue() > 20)) {
                        errors.add(new ValidationError("V8", node.id(), "topK 需为 1-20"));
                    }
                }
                case DagNode.TYPE_CONDITION -> {
                    if (!hasText(config.get("left"))) {
                        errors.add(new ValidationError("V8", node.id(), "节点配置不完整：缺少 left"));
                    }
                    if (!hasText(config.get("op")) || !CONDITION_OPS.contains(String.valueOf(config.get("op")))) {
                        errors.add(new ValidationError("V8", node.id(), "条件运算符不支持"));
                    }
                    if (config.get("right") == null) {
                        errors.add(new ValidationError("V8", node.id(), "节点配置不完整：缺少 right"));
                    }
                }
                default -> {
                    // LLM 节点配置均可选，缺省使用内置模板
                }
            }
        }
    }

    /**
     * V7：{@code {{vars.x}}}、{@code {{x}}} 必须在 variables 中声明；{@code {{nodeId.key}}} 的节点必须存在。
     */
    private void checkVariables(DagDefinition dag, Set<String> nodeIds, List<ValidationError> errors) {
        Set<String> reported = new LinkedHashSet<>();
        for (DagNode node : dag.nodes()) {
            checkReferences(node.id(), node.config(), dag.variables(), nodeIds, reported, errors);
        }
    }

    private void checkReferences(String nodeId,
                                 Object value,
                                 Map<String, Object> variables,
                                 Set<String> nodeIds,
                                 Set<String> reported,
                                 List<ValidationError> errors) {
        if (value instanceof Map<?, ?> map) {
            map.values().forEach(item -> checkReferences(nodeId, item, variables, nodeIds, reported, errors));
            return;
        }
        if (value instanceof List<?> list) {
            list.forEach(item -> checkReferences(nodeId, item, variables, nodeIds, reported, errors));
            return;
        }
        if (!(value instanceof String text)) {
            return;
        }
        Matcher matcher = VARIABLE.matcher(text);
        while (matcher.find()) {
            String expression = matcher.group(1).trim();
            if (expression.isEmpty()) {
                continue;
            }
            boolean resolvable;
            int dot = expression.indexOf('.');
            if (dot < 0) {
                resolvable = variables.containsKey(expression) || nodeIds.contains(expression);
            } else {
                String prefix = expression.substring(0, dot);
                String rest = expression.substring(dot + 1);
                resolvable = "inputs".equals(prefix)
                        || ("vars".equals(prefix) && variables.containsKey(rest))
                        || nodeIds.contains(prefix);
            }
            if (!resolvable && reported.add(expression)) {
                errors.add(new ValidationError("V7", nodeId, "存在未定义的变量：" + expression));
            }
        }
    }

    private void checkTools(Map<String, DagNode> nodes, String userId, String role, List<ValidationError> errors) {
        for (DagNode node : nodes.values()) {
            if (!DagNode.TYPE_TOOL.equals(node.type())) {
                continue;
            }
            Object server = node.config().get("server");
            Object tool = node.config().get("tool");
            if (!hasText(server) || !hasText(tool)) {
                continue;
            }
            if (!toolAccessService.isAuthorized(userId, role, String.valueOf(server), String.valueOf(tool))) {
                errors.add(new ValidationError("V9", node.id(),
                        "工具不可用或未授权：" + server + "." + tool));
            }
        }
    }

    private void checkPrompts(Map<String, DagNode> nodes, List<ValidationError> errors) {
        for (DagNode node : nodes.values()) {
            if (!DagNode.TYPE_LLM.equals(node.type())) {
                continue;
            }
            Object promptId = node.config().get("promptId");
            if (hasText(promptId) && !promptService.isAvailable(String.valueOf(promptId))) {
                errors.add(new ValidationError("V10", node.id(), "提示模板不存在或未启用：" + promptId));
            }
        }
    }

    private static boolean hasText(Object value) {
        return value != null && StringUtils.hasText(String.valueOf(value));
    }
}
