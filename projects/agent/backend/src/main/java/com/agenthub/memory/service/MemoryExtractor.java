package com.agenthub.memory.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 长期记忆抽取的本地规则实现，对应内部接口 I-09 的占位。
 *
 * <p>接入 Python 智能面后由模型抽取替代；本类保持纯函数，便于单测与离线演示。
 * 只在用户开启长期记忆时由对话链路调用，抽取失败不影响对话。</p>
 */
public final class MemoryExtractor {

    /** 单条记忆内容上限，与 {@code memory_item.value} 长度保持一致 */
    private static final int VALUE_MAX = 200;
    /** 单轮最多抽取条数，避免把长文拆成噪声记忆 */
    private static final int MAX_ITEMS = 3;

    private static final Pattern SPLIT = Pattern.compile("[。！？!?；;\n]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final Pattern FACT = Pattern.compile(
            "(我的(名字|昵称|职业|公司|职位|生日|邮箱|城市|时区)(是|为)|我叫)");
    /** 项目/技术背景属于稳定事实，单独归类，避免和姓名等个人信息互相覆盖 */
    private static final Pattern PROJECT = Pattern.compile(
            "(我在(用|使用|开发|做)|我的项目|我们(项目|团队|公司)|技术栈)");
    /**
     * 只识别长期约束：带时间副词的规则、明确禁止项，或「不要用/别再」这类持续指令。
     * 裸「必须」多为一次性要求，不再抽取。
     */
    private static final Pattern CONSTRAINT = Pattern.compile(
            "(禁止|(以后|今后|每次|始终|一直|永远).{0,8}(不要|别|必须|一定要)"
                    + "|(不要|别).{0,6}(再|用|发|给|提|加|写|输出|出现|包含|带|显示))");
    /** 不再匹配裸「请用」，避免把「请用一句话说明…」这类一次性提问误存为偏好 */
    private static final Pattern PREFERENCE = Pattern.compile(
            "(我喜欢|我偏好|我更(喜欢|希望|习惯)|以后(请)?(用|按|都|尽量)"
                    + "|以后.{0,8}(回答|回复|输出|写|先给|直接)"
                    + "|回答(时)?(请)?(简洁|详细|中文|英文|用中文|用英文)"
                    + "|回复(时)?(请)?(简洁|详细|中文|英文)"
                    + "|请(以后)?(尽量)?(用中文|用英文|简洁|详细|分点|列表)回答)");
    /** 一次性/临时信息不入库（保留强时态词，避免把「目前/现在」这类正常陈述误杀） */
    private static final Pattern TEMPORARY = Pattern.compile(
            "(今天|今晚|明天|昨天|这次|本次|刚刚|刚才|稍后|待会|等会|这周|本周|这月|本月|临时|暂时)");
    /** 敏感信息不入库，与 Python 侧 rules.py 保持一致 */
    private static final Pattern[] SENSITIVE = {
            Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)"),
            Pattern.compile("(?<!\\d)\\d{17}[\\dXx](?!\\d)"),
            Pattern.compile("(?<!\\d)\\d{16,19}(?!\\d)"),
            Pattern.compile(
                    "(密码|口令|密钥|私钥|secret|api[_-]?key|access[_-]?token|refresh[_-]?token)"
                            + "\\s*(是|为|[:：=])\\s*\\S+",
                    Pattern.CASE_INSENSITIVE)};

    private MemoryExtractor() {
    }

    /**
     * 从用户提问中抽取记忆候选，按分句匹配事实、约束与偏好。
     */
    public static List<Extracted> extract(String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        List<Extracted> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : SPLIT.split(content)) {
            String clause = WHITESPACE.matcher(raw).replaceAll(" ").trim();
            if (clause.length() < 3) {
                continue;
            }
            String value = clause.length() > VALUE_MAX ? clause.substring(0, VALUE_MAX) : clause;
            if (isTemporary(value) || isSensitive(value)) {
                continue;
            }
            Extracted item = classify(value);
            if (item == null || !seen.add(item.key() + "|" + item.value())) {
                continue;
            }
            results.add(item);
            if (results.size() >= MAX_ITEMS) {
                break;
            }
        }
        return results;
    }

    private static Extracted classify(String value) {
        if (FACT.matcher(value).find()) {
            return new Extracted("fact", factKey(value), value, 0.90);
        }
        if (PROJECT.matcher(value).find()) {
            return new Extracted("fact", "项目背景", value, 0.85);
        }
        if (CONSTRAINT.matcher(value).find()) {
            return new Extracted("constraint", "交流约束", value, 0.80);
        }
        if (PREFERENCE.matcher(value).find()) {
            return new Extracted("preference", preferenceKey(value), value, 0.85);
        }
        return null;
    }

    /** 事实拆成具体键，避免「我的名字」和「我的城市」互相覆盖 */
    private static String factKey(String value) {
        if (value.contains("名字") || value.contains("昵称") || value.contains("我叫")) {
            return "姓名";
        }
        if (value.contains("职业") || value.contains("职位")) {
            return "职业";
        }
        if (value.contains("公司")) {
            return "公司";
        }
        if (value.contains("城市") || value.contains("时区")) {
            return "所在城市";
        }
        if (value.contains("生日")) {
            return "生日";
        }
        if (value.contains("邮箱")) {
            return "邮箱";
        }
        return "个人信息";
    }

    private static boolean isTemporary(String value) {
        return TEMPORARY.matcher(value).find();
    }

    private static boolean isSensitive(String value) {
        for (Pattern pattern : SENSITIVE) {
            if (pattern.matcher(value).find()) {
                return true;
            }
        }
        return false;
    }

    private static String preferenceKey(String value) {
        if (value.contains("回答") || value.contains("回复") || value.contains("风格")
                || value.contains("简洁") || value.contains("详细")) {
            return "回答风格";
        }
        if (value.contains("格式") || value.toLowerCase().contains("markdown")
                || value.contains("表格") || value.contains("列表")) {
            return "回答格式";
        }
        if (value.contains("中文") || value.contains("英文") || value.contains("语言")) {
            return "回答语言";
        }
        return "个人偏好";
    }

    /**
     * 抽取结果，{@code type} 取值 preference/fact/constraint。
     */
    public record Extracted(String type, String key, String value, double confidence) {
    }
}
