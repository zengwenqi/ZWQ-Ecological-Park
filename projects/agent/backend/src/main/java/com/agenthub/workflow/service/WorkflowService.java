package com.agenthub.workflow.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.workflow.dag.DagDefinition;
import com.agenthub.workflow.dag.DagValidator;
import com.agenthub.workflow.dag.ValidationError;
import com.agenthub.workflow.dag.ValidationResult;
import com.agenthub.workflow.dto.CreateWorkflowRequest;
import com.agenthub.workflow.dto.UpdateWorkflowRequest;
import com.agenthub.workflow.dto.ValidateWorkflowRequest;
import com.agenthub.workflow.entity.Workflow;
import com.agenthub.workflow.entity.WorkflowNode;
import com.agenthub.workflow.entity.WorkflowNodeRun;
import com.agenthub.workflow.entity.WorkflowRun;
import com.agenthub.workflow.mapper.WorkflowMapper;
import com.agenthub.workflow.mapper.WorkflowNodeMapper;
import com.agenthub.workflow.mapper.WorkflowNodeRunMapper;
import com.agenthub.workflow.mapper.WorkflowRunMapper;
import com.agenthub.workflow.vo.NodeRunVO;
import com.agenthub.workflow.vo.WorkflowRunVO;
import com.agenthub.workflow.vo.WorkflowVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作流定义、复制与运行记录查询，接口见 05 §12.7 W-01~W-07、W-09~W-11。
 *
 * <p>可见性：列表仅本人工作流；详情任意登录用户可读；保存、删除、运行仅所有者。
 * {@code dag_json} 是事实来源，保存时在同一事务内重建 {@code workflow_node} 派生索引。</p>
 */
@Service
public class WorkflowService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowService.class);
    private static final int PAGE_SIZE_MAX = 100;
    private static final int NAME_MAX = 100;
    private static final int DESCRIPTION_MAX = 500;

    private final WorkflowMapper workflowMapper;
    private final WorkflowNodeMapper nodeMapper;
    private final WorkflowRunMapper runMapper;
    private final WorkflowNodeRunMapper nodeRunMapper;
    private final DagValidator dagValidator;
    private final ObjectMapper objectMapper;

    public WorkflowService(WorkflowMapper workflowMapper,
                           WorkflowNodeMapper nodeMapper,
                           WorkflowRunMapper runMapper,
                           WorkflowNodeRunMapper nodeRunMapper,
                           DagValidator dagValidator,
                           ObjectMapper objectMapper) {
        this.workflowMapper = workflowMapper;
        this.nodeMapper = nodeMapper;
        this.runMapper = runMapper;
        this.nodeRunMapper = nodeRunMapper;
        this.dagValidator = dagValidator;
        this.objectMapper = objectMapper;
    }

    public PageResult<WorkflowVO> list(AuthPrincipal principal, int page, int size, String name) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        var query = Wrappers.<Workflow>lambdaQuery().eq(Workflow::getOwnerId, principal.userId());
        if (StringUtils.hasText(name)) {
            query.like(Workflow::getName, name.trim());
        }
        long total = workflowMapper.selectCount(query);
        List<Workflow> rows = workflowMapper.selectList(query
                .orderByDesc(Workflow::getUpdatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(rows.stream().map(row -> toVo(row, false)).toList(), total, currentPage, pageSize);
    }

    /**
     * 当前用户已发布的工作流，供对话页选择执行。
     *
     * <p>只返回摘要（不含 dag），草稿态不会出现在对话的可执行列表中。</p>
     */
    public List<WorkflowVO> listPublished(AuthPrincipal principal) {
        List<Workflow> rows = workflowMapper.selectList(Wrappers.<Workflow>lambdaQuery()
                .eq(Workflow::getOwnerId, principal.userId())
                .eq(Workflow::getStatus, Workflow.STATUS_PUBLISHED)
                .orderByDesc(Workflow::getPublishedAt)
                .last("LIMIT 100"));
        return rows.stream().map(row -> toVo(row, false)).toList();
    }

    public WorkflowVO create(AuthPrincipal principal, CreateWorkflowRequest request) {
        DagDefinition dag = isAbsent(request.dag()) ? DagDefinition.empty() : readDag(request.dag());
        if (!isAbsent(request.dag())) {
            raiseIfInvalid(principal, dag);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Workflow workflow = new Workflow();
        workflow.setId(Ulid.generate());
        workflow.setOwnerId(principal.userId());
        workflow.setName(request.name().trim());
        workflow.setDescription(request.description() == null ? "" : request.description().trim());
        workflow.setDagJson(toDagMap(dag));
        workflow.setVersion(0);
        workflow.setStatus(Workflow.STATUS_DRAFT);
        workflow.setCreatedAt(now);
        workflow.setUpdatedAt(now);
        workflow.setDeleted(0);
        workflowMapper.insert(workflow);
        syncNodes(workflow.getId(), dag);
        log.info("工作流创建 owner={} workflowId={} name={}", principal.userId(), workflow.getId(), workflow.getName());
        return toVo(workflow, true);
    }

    public WorkflowVO detail(AuthPrincipal principal, String workflowId) {
        return toVo(requireReadable(workflowId), true);
    }

    @Transactional
    public WorkflowVO update(AuthPrincipal principal, String workflowId, UpdateWorkflowRequest request) {
        Workflow workflow = requireOwned(principal, workflowId);
        if (request.version() == null || !request.version().equals(workflow.getVersion())) {
            throw new BusinessException(ErrorCode.WORKFLOW_VERSION_CONFLICT);
        }
        if (isAbsent(request.dag())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "dag 不能为空");
        }
        DagDefinition dag = readDag(request.dag());
        raiseIfInvalid(principal, dag);

        int nextVersion = workflow.getVersion() + 1;
        DagDefinition versioned = new DagDefinition(nextVersion, dag.variables(), dag.nodes(), dag.edges());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        // 已发布工作流一旦保存新内容即回退草稿，避免线上版本与实际运行内容不一致
        boolean wasPublished = Workflow.STATUS_PUBLISHED.equals(workflow.getStatus());
        var updateWrapper = Wrappers.<Workflow>update()
                .eq("id", workflowId)
                .eq("version", workflow.getVersion())
                .set("dag_json", writeJson(versioned))
                .set("version", nextVersion)
                .set("updated_at", now);
        if (wasPublished) {
            updateWrapper.set("status", Workflow.STATUS_DRAFT).set("published_at", null);
        }
        int rows = workflowMapper.update(null, updateWrapper);
        if (rows == 0) {
            throw new BusinessException(ErrorCode.WORKFLOW_VERSION_CONFLICT);
        }
        syncNodes(workflowId, versioned);
        workflow.setDagJson(toDagMap(versioned));
        workflow.setVersion(nextVersion);
        workflow.setUpdatedAt(now);
        if (wasPublished) {
            workflow.setStatus(Workflow.STATUS_DRAFT);
            workflow.setPublishedAt(null);
        }
        log.info("工作流保存 owner={} workflowId={} version={} nodes={} backToDraft={}",
                principal.userId(), workflowId, nextVersion, versioned.nodes().size(), wasPublished);
        return toVo(workflow, true);
    }

    /**
     * 发布工作流：要求当前已保存的 DAG 校验通过且至少包含一个节点。
     * 版本号不自增，发布只改变状态，运行记录仍以 {@code workflow_version} 追溯。
     */
    @Transactional
    public WorkflowVO publish(AuthPrincipal principal, String workflowId) {
        Workflow workflow = requireOwned(principal, workflowId);
        DagDefinition dag = parseDag(workflow.getDagJson());
        if (dag.nodes().isEmpty()) {
            throw new BusinessException(ErrorCode.WORKFLOW_DAG_INVALID, "工作流至少需要一个节点才能发布");
        }
        ValidationResult result = dagValidator.validate(dag, principal.userId(), principal.role());
        if (!result.valid()) {
            throw new BusinessException(ErrorCode.WORKFLOW_DAG_INVALID, "DAG 校验失败：" + result.summary());
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        workflowMapper.update(null, Wrappers.<Workflow>update()
                .eq("id", workflowId)
                .set("status", Workflow.STATUS_PUBLISHED)
                .set("published_at", now));
        workflow.setStatus(Workflow.STATUS_PUBLISHED);
        workflow.setPublishedAt(now);
        log.info("工作流发布 owner={} workflowId={} version={}", principal.userId(), workflowId, workflow.getVersion());
        return toVo(workflow, true);
    }

    /** 下线工作流：回到草稿态，保留运行记录与版本号，可随时再次发布 */
    @Transactional
    public WorkflowVO unpublish(AuthPrincipal principal, String workflowId) {
        Workflow workflow = requireOwned(principal, workflowId);
        workflowMapper.update(null, Wrappers.<Workflow>update()
                .eq("id", workflowId)
                .set("status", Workflow.STATUS_DRAFT)
                .set("published_at", null));
        workflow.setStatus(Workflow.STATUS_DRAFT);
        workflow.setPublishedAt(null);
        log.info("工作流下线 owner={} workflowId={}", principal.userId(), workflowId);
        return toVo(workflow, true);
    }

    @Transactional
    public void delete(AuthPrincipal principal, String workflowId) {
        Workflow workflow = requireOwned(principal, workflowId);
        nodeMapper.delete(Wrappers.<WorkflowNode>lambdaQuery().eq(WorkflowNode::getWorkflowId, workflowId));
        workflowMapper.deleteById(workflow.getId());
        log.info("工作流删除 owner={} workflowId={}", principal.userId(), workflowId);
    }

    @Transactional
    public WorkflowVO copy(AuthPrincipal principal, String workflowId) {
        Workflow source = requireReadable(workflowId);
        DagDefinition dag = parseDag(source.getDagJson());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Workflow copy = new Workflow();
        copy.setId(Ulid.generate());
        copy.setOwnerId(principal.userId());
        copy.setName(truncate(source.getName() + "副本", NAME_MAX));
        copy.setDescription(source.getDescription() == null ? "" : source.getDescription());
        copy.setDagJson(toDagMap(dag));
        copy.setVersion(0);
        copy.setStatus(Workflow.STATUS_DRAFT);
        copy.setCreatedAt(now);
        copy.setUpdatedAt(now);
        copy.setDeleted(0);
        workflowMapper.insert(copy);
        syncNodes(copy.getId(), dag);
        log.info("工作流复制 owner={} source={} copy={}", principal.userId(), workflowId, copy.getId());
        return toVo(copy, true);
    }

    public ValidationResult validate(AuthPrincipal principal, String workflowId, ValidateWorkflowRequest request) {
        Workflow workflow = requireReadable(workflowId);
        DagDefinition dag = request != null && !isAbsent(request.dag())
                ? readDag(request.dag())
                : parseDag(workflow.getDagJson());
        return dagValidator.validate(dag, principal.userId(), principal.role());
    }

    public PageResult<WorkflowRunVO> listRuns(AuthPrincipal principal, String workflowId, int page, int size) {
        requireOwned(principal, workflowId);
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        var query = Wrappers.<WorkflowRun>lambdaQuery().eq(WorkflowRun::getWorkflowId, workflowId);
        long total = runMapper.selectCount(query);
        List<WorkflowRun> rows = runMapper.selectList(query
                .orderByDesc(WorkflowRun::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(rows.stream().map(WorkflowService::toRunVo).toList(), total, currentPage, pageSize);
    }

    public WorkflowRunVO runDetail(AuthPrincipal principal, String runId) {
        return toRunVo(requireOwnedRun(principal, runId));
    }

    public List<NodeRunVO> nodeRuns(AuthPrincipal principal, String runId) {
        requireOwnedRun(principal, runId);
        List<WorkflowNodeRun> rows = nodeRunMapper.selectList(Wrappers.<WorkflowNodeRun>lambdaQuery()
                .eq(WorkflowNodeRun::getRunId, runId)
                .orderByAsc(WorkflowNodeRun::getStartedAt)
                .orderByAsc(WorkflowNodeRun::getId));
        List<NodeRunVO> items = new ArrayList<>(rows.size());
        for (WorkflowNodeRun row : rows) {
            items.add(new NodeRunVO(row.getNodeKey(), value(row.getAttempt()), row.getStatus(),
                    nullToEmpty(row.getInputDigest()), nullToEmpty(row.getOutputDigest()),
                    nullToEmpty(row.getInputJson()), nullToEmpty(row.getOutputJson()),
                    value(row.getTokensIn()), value(row.getTokensOut()), value(row.getDurationMs()),
                    row.getErrorCode(), row.getErrorMessage(),
                    toMillis(row.getStartedAt()), toMillis(row.getFinishedAt())));
        }
        return items;
    }

    public Workflow requireOwned(AuthPrincipal principal, String workflowId) {
        Workflow workflow = requireReadable(workflowId);
        if (!workflow.getOwnerId().equals(principal.userId())) {
            throw new BusinessException(ErrorCode.WORKFLOW_NOT_FOUND);
        }
        return workflow;
    }

    public Workflow requireReadable(String workflowId) {
        Workflow workflow = workflowMapper.selectById(workflowId);
        if (workflow == null) {
            throw new BusinessException(ErrorCode.WORKFLOW_NOT_FOUND);
        }
        return workflow;
    }

    public WorkflowRun requireOwnedRun(AuthPrincipal principal, String runId) {
        WorkflowRun run = runMapper.selectById(runId);
        if (run == null || !run.getUserId().equals(principal.userId())) {
            throw new BusinessException(ErrorCode.WORKFLOW_RUN_NOT_FOUND);
        }
        return run;
    }

    public DagDefinition parseDag(Map<String, Object> dagJson) {
        if (dagJson == null || dagJson.isEmpty()) {
            return DagDefinition.empty();
        }
        return objectMapper.convertValue(dagJson, DagDefinition.class);
    }

    public Map<String, Object> toDagMap(DagDefinition dag) {
        return objectMapper.convertValue(dag, new TypeReference<LinkedHashMap<String, Object>>() {
        });
    }

    public String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "DAG 序列化失败");
        }
    }

    private static boolean isAbsent(JsonNode node) {
        return node == null || node.isNull();
    }

    private DagDefinition readDag(JsonNode node) {
        try {
            return objectMapper.treeToValue(node, DagDefinition.class);
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "DAG 结构不正确");
        }
    }

    private void raiseIfInvalid(AuthPrincipal principal, DagDefinition dag) {
        ValidationResult result = dagValidator.validate(dag, principal.userId(), principal.role());
        if (result.valid()) {
            return;
        }
        List<ValidationError> errors = result.errors();
        if (errors.stream().anyMatch(error -> "V4".equals(error.rule()))) {
            throw new BusinessException(ErrorCode.WORKFLOW_NODE_LIMIT);
        }
        if (errors.stream().anyMatch(error -> "TYPE".equals(error.rule()))) {
            throw new BusinessException(ErrorCode.WORKFLOW_NODE_TYPE_UNSUPPORTED, errors.get(0).message());
        }
        throw new BusinessException(ErrorCode.WORKFLOW_DAG_INVALID, "DAG 校验失败：" + result.summary());
    }

    /**
     * 派生索引整体重建：先物理删除再插入，与 DAG 保持同一事务。
     */
    private void syncNodes(String workflowId, DagDefinition dag) {
        nodeMapper.delete(Wrappers.<WorkflowNode>lambdaQuery().eq(WorkflowNode::getWorkflowId, workflowId));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int seq = 0;
        for (var node : dag.nodes()) {
            WorkflowNode entity = new WorkflowNode();
            entity.setId(Ulid.generate());
            entity.setWorkflowId(workflowId);
            entity.setNodeKey(node.id());
            entity.setType(node.type());
            entity.setName(truncate(node.name(), 64));
            entity.setConfigJson(node.config());
            entity.setPositionX(node.position().x());
            entity.setPositionY(node.position().y());
            entity.setSeq(seq++);
            entity.setCreatedAt(now);
            nodeMapper.insert(entity);
        }
    }

    private WorkflowVO toVo(Workflow workflow, boolean includeDag) {
        long nodeCount = nodeMapper.selectCount(Wrappers.<WorkflowNode>lambdaQuery()
                .eq(WorkflowNode::getWorkflowId, workflow.getId()));
        return new WorkflowVO(
                workflow.getId(),
                workflow.getName(),
                nullToEmpty(workflow.getDescription()),
                includeDag ? workflow.getDagJson() : null,
                value(workflow.getVersion()),
                workflow.getStatus(),
                nodeCount,
                toMillis(workflow.getPublishedAt()),
                toMillis(workflow.getCreatedAt()),
                toMillis(workflow.getUpdatedAt()));
    }

    static WorkflowRunVO toRunVo(WorkflowRun run) {
        return new WorkflowRunVO(
                run.getId(),
                run.getWorkflowId(),
                value(run.getWorkflowVersion()),
                run.getStatus(),
                run.getInputsJson(),
                run.getOutputsJson(),
                run.getErrorCode(),
                run.getErrorMessage(),
                value(run.getDurationMs()),
                toMillis(run.getStartedAt()),
                toMillis(run.getFinishedAt()),
                toMillis(run.getCreatedAt()));
    }

    private static Long toMillis(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static int value(Integer number) {
        return number == null ? 0 : number;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
