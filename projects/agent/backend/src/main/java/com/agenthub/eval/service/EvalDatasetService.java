package com.agenthub.eval.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.eval.dto.CaseInput;
import com.agenthub.eval.dto.CreateCasesRequest;
import com.agenthub.eval.dto.CreateDatasetRequest;
import com.agenthub.eval.dto.UpdateCaseRequest;
import com.agenthub.eval.dto.UpdateDatasetRequest;
import com.agenthub.eval.entity.EvalCase;
import com.agenthub.eval.entity.EvalDataset;
import com.agenthub.eval.entity.EvalRun;
import com.agenthub.eval.mapper.EvalCaseMapper;
import com.agenthub.eval.mapper.EvalDatasetMapper;
import com.agenthub.eval.mapper.EvalRunMapper;
import com.agenthub.eval.vo.CaseBatchResultVO;
import com.agenthub.eval.vo.CaseVO;
import com.agenthub.eval.vo.DatasetVO;
import com.agenthub.eval.vo.ImportFailureVO;
import com.agenthub.eval.vo.ImportResultVO;
import com.agenthub.tool.service.ToolAccessService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 评测数据集与用例管理，接口见 05 §12.6。
 *
 * <p>可见性：公开数据集所有登录用户可读，私有仅创建者与管理员；
 * 写操作仅管理员。批量写入与 JSONL 导入均为部分成功语义，单条失败不影响整批。</p>
 */
@Service
public class EvalDatasetService {

    private static final int PAGE_SIZE_MAX = 100;
    private static final int BATCH_MAX = 100;
    private static final int IMPORT_MAX_LINES = 1000;
    private static final int CASE_KEY_MAX = 64;
    private static final int QUESTION_MAX = 1000;

    private final EvalDatasetMapper datasetMapper;
    private final EvalCaseMapper caseMapper;
    private final EvalRunMapper runMapper;
    private final ToolAccessService accessService;
    private final ObjectMapper objectMapper;

    public EvalDatasetService(EvalDatasetMapper datasetMapper,
                              EvalCaseMapper caseMapper,
                              EvalRunMapper runMapper,
                              ToolAccessService accessService,
                              ObjectMapper objectMapper) {
        this.datasetMapper = datasetMapper;
        this.caseMapper = caseMapper;
        this.runMapper = runMapper;
        this.accessService = accessService;
        this.objectMapper = objectMapper;
    }

    public PageResult<DatasetVO> list(AuthPrincipal principal, int page, int size) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        boolean admin = accessService.isAdmin(principal.role());

        var query = Wrappers.<EvalDataset>lambdaQuery();
        if (!admin) {
            query.and(wrapper -> wrapper
                    .and(inner -> inner.eq(EvalDataset::getOwnerId, principal.userId())
                            .eq(EvalDataset::getVisibility, EvalDataset.VISIBILITY_PRIVATE))
                    .or()
                    .eq(EvalDataset::getVisibility, EvalDataset.VISIBILITY_PUBLIC));
        }
        long total = datasetMapper.selectCount(query);
        List<EvalDataset> rows = datasetMapper.selectList(query
                .orderByDesc(EvalDataset::getUpdatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(rows.stream().map(this::toVo).toList(), total, currentPage, pageSize);
    }

    public DatasetVO create(AuthPrincipal principal, CreateDatasetRequest request) {
        accessService.requireAdmin(principal);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        EvalDataset dataset = new EvalDataset();
        dataset.setId(Ulid.generate());
        dataset.setName(request.name().trim());
        dataset.setDescription(request.description() == null ? "" : request.description().trim());
        dataset.setOwnerId(principal.userId());
        dataset.setVisibility(StringUtils.hasText(request.visibility())
                ? request.visibility()
                : EvalDataset.VISIBILITY_PUBLIC);
        dataset.setCaseCount(0);
        dataset.setCreatedAt(now);
        dataset.setUpdatedAt(now);
        dataset.setDeleted(0);
        datasetMapper.insert(dataset);
        return toVo(dataset);
    }

    public DatasetVO detail(AuthPrincipal principal, String datasetId) {
        return toVo(requireVisible(principal, datasetId));
    }

    public DatasetVO update(AuthPrincipal principal, String datasetId, UpdateDatasetRequest request) {
        EvalDataset dataset = requireAdminDataset(principal, datasetId);
        requireNotRunning(datasetId);
        if (request.name() != null) {
            dataset.setName(request.name().trim());
        }
        if (request.description() != null) {
            dataset.setDescription(request.description().trim());
        }
        if (request.visibility() != null) {
            dataset.setVisibility(request.visibility());
        }
        dataset.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        datasetMapper.updateById(dataset);
        return toVo(dataset);
    }

    /**
     * 删除数据集：软删数据集本身，用例物理清理，避免残留占用 case_key。
     */
    public void delete(AuthPrincipal principal, String datasetId) {
        requireAdminDataset(principal, datasetId);
        requireNotRunning(datasetId);
        caseMapper.delete(Wrappers.<EvalCase>lambdaQuery().eq(EvalCase::getDatasetId, datasetId));
        datasetMapper.deleteById(datasetId);
    }

    public PageResult<CaseVO> listCases(AuthPrincipal principal, String datasetId, int page, int size) {
        requireVisible(principal, datasetId);
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        var query = Wrappers.<EvalCase>lambdaQuery().eq(EvalCase::getDatasetId, datasetId);
        long total = caseMapper.selectCount(query);
        List<EvalCase> rows = caseMapper.selectList(query
                .orderByAsc(EvalCase::getCaseKey)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(rows.stream().map(this::toVo).toList(), total, currentPage, pageSize);
    }

    public CaseBatchResultVO createCases(AuthPrincipal principal, String datasetId, CreateCasesRequest request) {
        requireAdminDataset(principal, datasetId);
        List<CaseInput> inputs = request == null ? null : request.cases();
        if (inputs == null || inputs.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "用例列表不能为空");
        }
        if (inputs.size() > BATCH_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "单次最多写入 " + BATCH_MAX + " 条用例");
        }
        int created = 0;
        int updated = 0;
        List<ImportFailureVO> failures = new ArrayList<>();
        Set<String> requestKeys = new HashSet<>();
        for (int index = 0; index < inputs.size(); index++) {
            int line = index + 1;
            CaseInput input = inputs.get(index);
            String error = validateInput(input);
            if (error != null) {
                failures.add(new ImportFailureVO(line, error));
                continue;
            }
            String caseKey = StringUtils.hasText(input.caseKey())
                    ? input.caseKey().trim()
                    : generateCaseKey();
            if (StringUtils.hasText(input.caseKey()) && !requestKeys.add(caseKey)) {
                failures.add(new ImportFailureVO(line, "caseKey 重复"));
                continue;
            }
            if (upsert(datasetId, caseKey, input)) {
                created++;
            } else {
                updated++;
            }
        }
        refreshCaseCount(datasetId);
        return new CaseBatchResultVO(created, updated, failures);
    }

    public CaseVO updateCase(AuthPrincipal principal, String caseId, UpdateCaseRequest request) {
        accessService.requireAdmin(principal);
        EvalCase item = caseMapper.selectById(caseId);
        if (item == null) {
            throw new BusinessException(ErrorCode.EVAL_CASE_NOT_FOUND);
        }
        if (request.caseKey() != null && StringUtils.hasText(request.caseKey())) {
            String caseKey = request.caseKey().trim();
            if (!caseKey.equals(item.getCaseKey())) {
                requireCaseKeyAvailable(item.getDatasetId(), caseKey, item.getId());
                item.setCaseKey(caseKey);
            }
        }
        if (request.question() != null) {
            item.setQuestion(requireQuestion(request.question()));
        }
        if (request.groundTruth() != null) {
            item.setGroundTruth(requireGroundTruth(request.groundTruth()));
        }
        if (request.kbIds() != null) {
            item.setKbIdsJson(List.copyOf(request.kbIds()));
        }
        if (request.relevantChunkIds() != null) {
            item.setRelevantChunkIdsJson(List.copyOf(request.relevantChunkIds()));
        }
        if (request.tags() != null) {
            item.setTagsJson(List.copyOf(request.tags()));
        }
        if (request.difficulty() != null) {
            item.setDifficulty(requireDifficulty(request.difficulty()));
        }
        item.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        caseMapper.updateById(item);
        refreshCaseCount(item.getDatasetId());
        return toVo(item);
    }

    public void deleteCase(AuthPrincipal principal, String caseId) {
        accessService.requireAdmin(principal);
        EvalCase item = caseMapper.selectById(caseId);
        if (item == null) {
            throw new BusinessException(ErrorCode.EVAL_CASE_NOT_FOUND);
        }
        caseMapper.deleteById(caseId);
        refreshCaseCount(item.getDatasetId());
    }

    /**
     * 导入 JSONL：任一解析失败视为文件格式错误（60009），字段级校验失败逐行返回。
     */
    public ImportResultVO importCases(AuthPrincipal principal, String datasetId, MultipartFile file) {
        requireAdminDataset(principal, datasetId);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.EVAL_IMPORT_INVALID, "导入文件不能为空");
        }
        List<LineEntry> lines = readLines(file);
        if (lines.size() > IMPORT_MAX_LINES) {
            throw new BusinessException(ErrorCode.EVAL_IMPORT_INVALID,
                    "导入文件最多 " + IMPORT_MAX_LINES + " 行");
        }
        int total = 0;
        int created = 0;
        List<ImportFailureVO> failures = new ArrayList<>();
        Set<String> requestKeys = new HashSet<>();
        for (LineEntry entry : lines) {
            Map<String, Object> raw = parseLine(entry);
            if (raw == null) {
                continue;
            }
            total++;
            CaseInput input;
            try {
                input = toCaseInput(raw);
            } catch (IllegalArgumentException ex) {
                throw new BusinessException(ErrorCode.EVAL_IMPORT_INVALID,
                        "第 " + entry.line() + " 行字段格式错误：" + ex.getMessage());
            }
            String error = validateInput(input);
            if (error != null) {
                failures.add(new ImportFailureVO(entry.line(), error));
                continue;
            }
            String caseKey = StringUtils.hasText(input.caseKey())
                    ? input.caseKey().trim()
                    : generateCaseKey();
            if (StringUtils.hasText(input.caseKey()) && !requestKeys.add(caseKey)) {
                failures.add(new ImportFailureVO(entry.line(), "caseKey 重复"));
                continue;
            }
            upsert(datasetId, caseKey, input);
            created++;
        }
        if (total == 0) {
            throw new BusinessException(ErrorCode.EVAL_IMPORT_INVALID, "导入文件没有有效行");
        }
        refreshCaseCount(datasetId);
        return new ImportResultVO(total, created, failures);
    }

    /**
     * 导出为 JSONL，每行一个用例，字段顺序与契约一致。
     */
    public byte[] exportCases(AuthPrincipal principal, String datasetId) {
        requireVisible(principal, datasetId);
        List<EvalCase> rows = caseMapper.selectList(Wrappers.<EvalCase>lambdaQuery()
                .eq(EvalCase::getDatasetId, datasetId)
                .orderByAsc(EvalCase::getCaseKey));
        StringBuilder builder = new StringBuilder();
        for (EvalCase item : rows) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("id", item.getId());
            line.put("caseKey", item.getCaseKey());
            line.put("question", item.getQuestion());
            line.put("kbIds", item.getKbIdsJson() == null ? List.of() : item.getKbIdsJson());
            line.put("groundTruth", item.getGroundTruth());
            line.put("relevantChunkIds", item.getRelevantChunkIdsJson());
            line.put("tags", item.getTagsJson());
            line.put("difficulty", item.getDifficulty());
            try {
                builder.append(objectMapper.writeValueAsString(line)).append('\n');
            } catch (IOException ex) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "导出失败，请稍后重试");
            }
        }
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 校验数据集对当前用户可见，失败统一返回 60012 避免泄露私有数据集存在性。
     */
    public EvalDataset requireVisible(AuthPrincipal principal, String datasetId) {
        EvalDataset dataset = datasetMapper.selectById(datasetId);
        if (dataset == null) {
            throw new BusinessException(ErrorCode.EVAL_DATASET_NOT_FOUND);
        }
        if (accessService.isAdmin(principal.role())) {
            return dataset;
        }
        boolean owner = principal.userId().equals(dataset.getOwnerId());
        boolean isPublic = EvalDataset.VISIBILITY_PUBLIC.equals(dataset.getVisibility());
        if (!owner && !isPublic) {
            throw new BusinessException(ErrorCode.EVAL_DATASET_NOT_FOUND);
        }
        return dataset;
    }

    private EvalDataset requireAdminDataset(AuthPrincipal principal, String datasetId) {
        accessService.requireAdmin(principal);
        EvalDataset dataset = datasetMapper.selectById(datasetId);
        if (dataset == null) {
            throw new BusinessException(ErrorCode.EVAL_DATASET_NOT_FOUND);
        }
        return dataset;
    }

    private void requireNotRunning(String datasetId) {
        long running = runMapper.selectCount(Wrappers.<EvalRun>lambdaQuery()
                .eq(EvalRun::getDatasetId, datasetId)
                .in(EvalRun::getStatus, List.of(EvalRun.STATUS_PENDING, EvalRun.STATUS_RUNNING)));
        if (running > 0) {
            throw new BusinessException(ErrorCode.EVAL_STATE_INVALID, "数据集正在被运行，暂不可修改");
        }
    }

    private void requireCaseKeyAvailable(String datasetId, String caseKey, String excludeId) {
        Long count = caseMapper.selectCount(Wrappers.<EvalCase>lambdaQuery()
                .eq(EvalCase::getDatasetId, datasetId)
                .eq(EvalCase::getCaseKey, caseKey)
                .ne(excludeId != null, EvalCase::getId, excludeId));
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.EVAL_CASE_KEY_DUPLICATE, "caseKey 已存在");
        }
    }

    /**
     * 按 caseKey 覆盖写入，返回 true 表示新增。
     */
    private boolean upsert(String datasetId, String caseKey, CaseInput input) {
        EvalCase existing = caseMapper.selectOne(Wrappers.<EvalCase>lambdaQuery()
                .eq(EvalCase::getDatasetId, datasetId)
                .eq(EvalCase::getCaseKey, caseKey)
                .last("LIMIT 1"));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (existing == null) {
            EvalCase item = new EvalCase();
            item.setId(Ulid.generate());
            item.setDatasetId(datasetId);
            item.setCaseKey(caseKey);
            applyInput(item, input);
            item.setCreatedAt(now);
            item.setUpdatedAt(now);
            caseMapper.insert(item);
            return true;
        }
        applyInput(existing, input);
        existing.setUpdatedAt(now);
        caseMapper.updateById(existing);
        return false;
    }

    private void applyInput(EvalCase item, CaseInput input) {
        item.setQuestion(input.question().trim());
        item.setKbIdsJson(input.kbIds() == null ? List.of() : List.copyOf(input.kbIds()));
        item.setGroundTruth(input.groundTruth());
        item.setRelevantChunkIdsJson(input.relevantChunkIds() == null ? null : List.copyOf(input.relevantChunkIds()));
        item.setTagsJson(input.tags() == null ? null : List.copyOf(input.tags()));
        item.setDifficulty(StringUtils.hasText(input.difficulty())
                ? input.difficulty().trim()
                : EvalCase.DIFFICULTY_MEDIUM);
    }

    private String validateInput(CaseInput input) {
        if (input == null) {
            return "用例不能为空";
        }
        if (!StringUtils.hasText(input.question())) {
            return "question 不能为空";
        }
        if (input.question().trim().length() > QUESTION_MAX) {
            return "question 长度不能超过 " + QUESTION_MAX;
        }
        if (!StringUtils.hasText(input.groundTruth())) {
            return "groundTruth 不能为空";
        }
        if (StringUtils.hasText(input.caseKey()) && input.caseKey().trim().length() > CASE_KEY_MAX) {
            return "caseKey 长度不能超过 " + CASE_KEY_MAX;
        }
        if (StringUtils.hasText(input.difficulty()) && !isValidDifficulty(input.difficulty().trim())) {
            return "difficulty 仅支持 easy/medium/hard";
        }
        return null;
    }

    private static boolean isValidDifficulty(String difficulty) {
        return EvalCase.DIFFICULTY_EASY.equals(difficulty)
                || EvalCase.DIFFICULTY_MEDIUM.equals(difficulty)
                || EvalCase.DIFFICULTY_HARD.equals(difficulty);
    }

    private static String requireDifficulty(String difficulty) {
        String value = difficulty.trim();
        if (!isValidDifficulty(value)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "difficulty 仅支持 easy/medium/hard");
        }
        return value;
    }

    private static String requireQuestion(String question) {
        if (!StringUtils.hasText(question)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "question 不能为空");
        }
        String value = question.trim();
        if (value.length() > QUESTION_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "question 长度不能超过 " + QUESTION_MAX);
        }
        return value;
    }

    private static String requireGroundTruth(String groundTruth) {
        if (!StringUtils.hasText(groundTruth)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "groundTruth 不能为空");
        }
        return groundTruth;
    }

    /**
     * 缺省用例键：{@code case_} + 8 位大写随机串，取 ULID 尾部保证可读与唯一。
     */
    private static String generateCaseKey() {
        String ulid = Ulid.generate();
        return "case_" + ulid.substring(ulid.length() - 8);
    }

    private void refreshCaseCount(String datasetId) {
        long count = caseMapper.selectCount(Wrappers.<EvalCase>lambdaQuery()
                .eq(EvalCase::getDatasetId, datasetId));
        EvalDataset patch = new EvalDataset();
        patch.setId(datasetId);
        patch.setCaseCount((int) count);
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        datasetMapper.updateById(patch);
    }

    private List<LineEntry> readLines(MultipartFile file) {
        List<LineEntry> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int number = 0;
            while ((line = reader.readLine()) != null) {
                number++;
                if (number == 1 && line.startsWith("\uFEFF")) {
                    line = line.substring(1);
                }
                if (StringUtils.hasText(line)) {
                    lines.add(new LineEntry(number, line));
                }
            }
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.EVAL_IMPORT_INVALID, "导入文件读取失败");
        }
        return lines;
    }

    private Map<String, Object> parseLine(LineEntry entry) {
        try {
            return objectMapper.readValue(entry.content(), new TypeReference<Map<String, Object>>() {
            });
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.EVAL_IMPORT_INVALID,
                    "第 " + entry.line() + " 行不是合法的 JSON 对象");
        }
    }

    @SuppressWarnings("unchecked")
    private static CaseInput toCaseInput(Map<String, Object> raw) {
        return new CaseInput(
                stringValue(raw.get("caseKey")),
                stringValue(raw.get("question")),
                stringList(raw.get("kbIds")),
                stringValue(raw.get("groundTruth")),
                stringList(raw.get("relevantChunkIds")),
                stringList(raw.get("tags")),
                stringValue(raw.get("difficulty")));
    }

    private static String stringValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            return text;
        }
        throw new IllegalArgumentException("应为字符串");
    }

    private static List<String> stringList(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> list) {
            List<String> result = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item == null) {
                    continue;
                }
                if (!(item instanceof String text)) {
                    throw new IllegalArgumentException("应为字符串数组");
                }
                result.add(text);
            }
            return result;
        }
        throw new IllegalArgumentException("应为字符串数组");
    }

    private DatasetVO toVo(EvalDataset dataset) {
        return new DatasetVO(dataset.getId(), dataset.getName(), dataset.getDescription(),
                dataset.getOwnerId(), dataset.getVisibility(), value(dataset.getCaseCount()),
                toMillis(dataset.getCreatedAt()), toMillis(dataset.getUpdatedAt()));
    }

    private CaseVO toVo(EvalCase item) {
        return new CaseVO(item.getId(), item.getCaseKey(), item.getQuestion(),
                item.getKbIdsJson() == null ? List.of() : item.getKbIdsJson(),
                item.getGroundTruth(),
                item.getRelevantChunkIdsJson() == null ? List.of() : item.getRelevantChunkIdsJson(),
                item.getTagsJson() == null ? List.of() : item.getTagsJson(),
                item.getDifficulty());
    }

    private static int value(Integer number) {
        return number == null ? 0 : number;
    }

    private static long toMillis(LocalDateTime time) {
        return time == null ? 0L : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private record LineEntry(int line, String content) {
    }
}
