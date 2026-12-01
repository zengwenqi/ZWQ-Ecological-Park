package com.agenthub.search;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * 全局搜索：会话标题、消息正文、知识库文档名三类命中，只返回本人数据。
 */
@Service
public class SearchService {

    private static final int MAX_LIMIT = 50;
    private static final int SNIPPET_LENGTH = 120;
    private static final String SCOPE_CONVERSATION = "conversation";
    private static final String SCOPE_MESSAGE = "message";
    private static final String SCOPE_DOCUMENT = "document";

    private final SearchMapper searchMapper;

    public SearchService(SearchMapper searchMapper) {
        this.searchMapper = searchMapper;
    }

    public SearchVO search(String userId, String keyword, String type, int limit) {
        String query = keyword == null ? "" : keyword.trim();
        if (!StringUtils.hasText(query)) {
            return new SearchVO(List.of());
        }
        int size = Math.min(Math.max(1, limit), MAX_LIMIT);
        String scope = normalizeType(type);

        List<SearchVO.Item> items = new ArrayList<>();
        if (scope == null || SCOPE_CONVERSATION.equals(scope)) {
            searchMapper.searchConversations(userId, query, size).forEach(row -> items.add(toItem(row, false)));
        }
        if (scope == null || SCOPE_MESSAGE.equals(scope)) {
            searchMapper.searchMessages(userId, query, size).forEach(row -> items.add(toItem(row, true)));
        }
        if (scope == null || SCOPE_DOCUMENT.equals(scope)) {
            searchMapper.searchDocuments(userId, query, size).forEach(row -> items.add(toItem(row, false)));
        }
        return new SearchVO(items);
    }

    private String normalizeType(String type) {
        if (!StringUtils.hasText(type) || "all".equalsIgnoreCase(type.trim())) {
            return null;
        }
        String value = type.trim().toLowerCase(java.util.Locale.ROOT);
        if (!SCOPE_CONVERSATION.equals(value) && !SCOPE_MESSAGE.equals(value) && !SCOPE_DOCUMENT.equals(value)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "type 仅支持 conversation、message、document");
        }
        return value;
    }

    private SearchVO.Item toItem(SearchRow row, boolean truncateSnippet) {
        String snippet = row.getSnippet() == null ? "" : row.getSnippet().replaceAll("\\s+", " ").trim();
        if (truncateSnippet && snippet.length() > SNIPPET_LENGTH) {
            snippet = snippet.substring(0, SNIPPET_LENGTH) + "…";
        }
        long updatedAt = row.getUpdatedAt() == null ? 0L
                : row.getUpdatedAt().toInstant(ZoneOffset.UTC).toEpochMilli();
        return new SearchVO.Item(row.getType(), row.getId(),
                row.getTitle() == null ? "" : row.getTitle(), snippet,
                row.getConversationId(), row.getKbId(), updatedAt);
    }
}
