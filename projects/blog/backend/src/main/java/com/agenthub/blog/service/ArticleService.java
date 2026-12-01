package com.agenthub.blog.service;

import com.agenthub.blog.common.id.Ulid;
import com.agenthub.blog.dto.ArticleDetailView;
import com.agenthub.blog.dto.ArticlePage;
import com.agenthub.blog.dto.ArticleRequest;
import com.agenthub.blog.dto.ArticleSummaryView;
import com.agenthub.blog.entity.Article;
import com.agenthub.blog.entity.BlogUser;
import com.agenthub.blog.mapper.ArticleMapper;
import com.agenthub.blog.mapper.BlogUserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 文章体系：正文入库，登录用户投稿进入 review，站长审核后 published；
 * 构建期由快照接口导出 markdown，交给 Astro 静态生成。
 */
@Service
public class ArticleService {

    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_REVIEW = "review";
    public static final String STATUS_PUBLISHED = "published";
    public static final String STATUS_REJECTED = "rejected";

    private static final Set<String> STATUSES = Set.of(
            STATUS_DRAFT, STATUS_REVIEW, STATUS_PUBLISHED, STATUS_REJECTED);
    private static final Set<String> TYPES = Set.of("article", "note", "log");

    private static final int MAX_TITLE = 200;
    private static final int MAX_DESC = 500;
    private static final int MAX_CONTENT = 200_000;
    private static final int MAX_TAGS = 8;
    private static final int MAX_TAG_LENGTH = 20;
    private static final int MAX_PAGE_SIZE = 50;

    private final ArticleMapper articleMapper;
    private final BlogUserMapper blogUserMapper;
    private final ObjectMapper objectMapper;

    public ArticleService(ArticleMapper articleMapper,
                          BlogUserMapper blogUserMapper,
                          ObjectMapper objectMapper) {
        this.articleMapper = articleMapper;
        this.blogUserMapper = blogUserMapper;
        this.objectMapper = objectMapper;
    }

    /* ---------- 公开读取 ---------- */

    public ArticlePage publicList(int page, int size, String type) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        LambdaQueryWrapper<Article> wrapper = new LambdaQueryWrapper<Article>()
                .eq(Article::getStatus, STATUS_PUBLISHED)
                .eq(type != null && !type.isBlank(), Article::getType, type)
                .orderByDesc(Article::getPublishedAt)
                .orderByDesc(Article::getCreatedAt);
        long total = articleMapper.selectCount(wrapper);
        List<Article> rows = articleMapper.selectList(wrapper
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize));
        return new ArticlePage(total, safePage, safeSize, summarize(rows));
    }

    public ArticleDetailView publicDetail(String slug) {
        Article article = articleMapper.selectOne(new LambdaQueryWrapper<Article>()
                .eq(Article::getSlug, slug)
                .eq(Article::getStatus, STATUS_PUBLISHED)
                .last("LIMIT 1"));
        if (article == null) {
            throw new IllegalArgumentException("文章不存在");
        }
        bumpViews(article.getId());
        // 返回值带上本次阅读，避免详情页显示滞后一位
        article.setViewCount((article.getViewCount() == null ? 0 : article.getViewCount()) + 1);
        return detail(article);
    }

    /** 阅读量 +1：尽力而为，失败不影响正文返回 */
    private void bumpViews(String id) {
        try {
            articleMapper.update(null, new LambdaUpdateWrapper<Article>()
                    .eq(Article::getId, id)
                    .setSql("view_count = view_count + 1"));
        } catch (RuntimeException ignored) {
            // 计数失败不影响阅读
        }
    }

    /** 构建期快照：全部已发布文章，按发布时间升序 */
    public List<ArticleDetailView> snapshot() {
        List<Article> rows = articleMapper.selectList(new LambdaQueryWrapper<Article>()
                .eq(Article::getStatus, STATUS_PUBLISHED)
                .orderByAsc(Article::getPublishedAt)
                .orderByAsc(Article::getCreatedAt));
        Map<Long, String> names = authorNames(rows);
        List<ArticleDetailView> result = new ArrayList<>();
        for (Article article : rows) {
            result.add(new ArticleDetailView(summary(article, names), article.getContentMd()));
        }
        return result;
    }

    /* ---------- 我的文章 ---------- */

    public List<ArticleSummaryView> mine(Long userId) {
        return summarize(articleMapper.selectList(new LambdaQueryWrapper<Article>()
                .eq(Article::getAuthorUserId, userId)
                .orderByDesc(Article::getUpdatedAt)));
    }

    public ArticleDetailView mineDetail(Long userId, String id) {
        return detail(requireOwned(userId, id));
    }

    public ArticleDetailView create(Long userId, ArticleRequest request) {
        Article article = new Article();
        LocalDateTime now = LocalDateTime.now();
        article.setId(Ulid.generate());
        article.setAuthorUserId(userId);
        article.setStatus(STATUS_REVIEW);
        article.setRejectReason("");
        article.setCreatedAt(now);
        article.setUpdatedAt(now);
        apply(article, request);
        articleMapper.insert(article);
        return detail(article);
    }

    public ArticleDetailView update(Long userId, String id, ArticleRequest request) {
        Article article = requireOwned(userId, id);
        if (STATUS_PUBLISHED.equals(article.getStatus())) {
            throw new IllegalArgumentException("已发布文章不能直接修改，请联系站长");
        }
        apply(article, request);
        article.setStatus(STATUS_REVIEW);
        article.setRejectReason("");
        article.setUpdatedAt(LocalDateTime.now());
        articleMapper.updateById(article);
        return detail(articleMapper.selectById(id));
    }

    public void deleteOwn(Long userId, String id) {
        Article article = requireOwned(userId, id);
        if (STATUS_PUBLISHED.equals(article.getStatus())) {
            throw new IllegalArgumentException("已发布文章不能删除，请联系站长");
        }
        articleMapper.deleteById(id);
    }

    /* ---------- 管理端 ---------- */

    public ArticlePage adminList(int page, int size, String status, String word) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));
        LambdaQueryWrapper<Article> wrapper = new LambdaQueryWrapper<Article>()
                .eq(status != null && !status.isBlank(), Article::getStatus, status)
                .and(word != null && !word.isBlank(), q -> q
                        .like(Article::getTitle, word.trim())
                        .or()
                        .like(Article::getSlug, word.trim()))
                .orderByDesc(Article::getUpdatedAt);
        long total = articleMapper.selectCount(wrapper);
        List<Article> rows = articleMapper.selectList(wrapper
                .last("LIMIT " + safeSize + " OFFSET " + (long) (safePage - 1) * safeSize));
        return new ArticlePage(total, safePage, safeSize, summarize(rows));
    }

    /** 管理端查看文章详情（含正文），用于审核前预览与编辑 */
    public ArticleDetailView adminDetail(String id) {
        return detail(require(id));
    }

    public void review(String id, String status, String note) {
        Article article = require(id);
        String next = status == null ? "" : status.trim();
        if (!STATUSES.contains(next)) {
            throw new IllegalArgumentException("状态只能是 draft / review / published / rejected");
        }
        String safeNote = note == null ? "" : note.trim();
        if (safeNote.length() > 255) {
            safeNote = safeNote.substring(0, 255);
        }
        LambdaUpdateWrapper<Article> update = new LambdaUpdateWrapper<Article>()
                .eq(Article::getId, id)
                .set(Article::getStatus, next)
                .set(Article::getRejectReason, STATUS_REJECTED.equals(next) ? safeNote : "")
                .set(Article::getUpdatedAt, LocalDateTime.now());
        if (STATUS_PUBLISHED.equals(next) && article.getPublishedAt() == null) {
            update.set(Article::getPublishedAt, LocalDateTime.now());
        }
        articleMapper.update(null, update);
    }

    public ArticleDetailView adminUpdate(String id, ArticleRequest request) {
        Article article = require(id);
        apply(article, request);
        if (STATUS_PUBLISHED.equals(article.getStatus()) && article.getPublishedAt() == null) {
            article.setPublishedAt(LocalDateTime.now());
        }
        article.setUpdatedAt(LocalDateTime.now());
        articleMapper.updateById(article);
        return detail(articleMapper.selectById(id));
    }

    @Transactional
    public void adminDelete(String id) {
        require(id);
        articleMapper.deleteById(id);
    }

    /* ---------- 内部 ---------- */

    /** 提取正文第一张图片地址：Markdown 图片语法优先，其次内嵌 HTML img */
    private String firstImage(String content) {
        java.util.regex.Matcher md = java.util.regex.Pattern
                .compile("!\\[[^\\]]*\\]\\(([^)\\s]+)")
                .matcher(content);
        if (md.find()) {
            return md.group(1);
        }
        java.util.regex.Matcher html = java.util.regex.Pattern
                .compile("<img[^>]+src=[\"']([^\"']+)[\"']", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(content);
        if (html.find()) {
            return html.group(1);
        }
        return "";
    }

    private void apply(Article article, ArticleRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请填写文章内容");
        }
        String title = request.title() == null ? "" : request.title().trim();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("请填写标题");
        }
        if (title.length() > MAX_TITLE) {
            throw new IllegalArgumentException("标题不能超过 " + MAX_TITLE + " 个字");
        }
        String content = request.contentMd() == null ? "" : request.contentMd();
        if (content.isBlank()) {
            throw new IllegalArgumentException("正文不能为空");
        }
        if (content.length() > MAX_CONTENT) {
            throw new IllegalArgumentException("正文过长，请拆分后再提交");
        }
        String description = request.description() == null ? "" : request.description().trim();
        if (description.length() > MAX_DESC) {
            description = description.substring(0, MAX_DESC);
        }
        if (description.isEmpty()) {
            description = plain(content, MAX_DESC);
        }
        String type = request.type() == null ? "article" : request.type().trim();
        if (!TYPES.contains(type)) {
            type = "article";
        }
        String slug = (request.slug() == null ? "" : request.slug().trim()).toLowerCase(Locale.ROOT);
        if (slug.isEmpty()) {
            slug = slugify(title);
        }
        slug = uniqueSlug(slug, article.getId());
        String tags = tagsJson(request.tags());
        String cover = request.cover() == null ? "" : request.cover().trim();
        if (cover.length() > 255) {
            cover = cover.substring(0, 255);
        }
        // 封面留空时自动取正文第一张图片，让列表页始终有图可展示
        if (cover.isEmpty()) {
            cover = firstImage(content);
        }

        article.setTitle(title);
        article.setSlug(slug);
        article.setDescription(description);
        article.setContentMd(content);
        article.setType(type);
        article.setTags(tags);
        article.setCover(cover);
        article.setNo(request.no());
    }

    private Article require(String id) {
        Article article = id == null ? null : articleMapper.selectById(id);
        if (article == null) {
            throw new IllegalArgumentException("文章不存在");
        }
        return article;
    }

    private Article requireOwned(Long userId, String id) {
        Article article = require(id);
        if (article.getAuthorUserId() == null || !userId.equals(article.getAuthorUserId())) {
            throw new IllegalArgumentException("文章不存在或无权操作");
        }
        return article;
    }

    private List<ArticleSummaryView> summarize(List<Article> rows) {
        Map<Long, String> names = authorNames(rows);
        List<ArticleSummaryView> result = new ArrayList<>();
        for (Article article : rows) {
            result.add(summary(article, names));
        }
        return result;
    }

    private ArticleDetailView detail(Article article) {
        Map<Long, String> names = authorNames(List.of(article));
        return new ArticleDetailView(summary(article, names), article.getContentMd());
    }

    private ArticleSummaryView summary(Article article, Map<Long, String> names) {
        Long authorId = article.getAuthorUserId();
        return new ArticleSummaryView(
                article.getId(),
                article.getSlug(),
                article.getTitle(),
                article.getDescription(),
                article.getType(),
                parseTags(article.getTags()),
                article.getCover(),
                article.getNo(),
                article.getViewCount() == null ? 0 : article.getViewCount(),
                article.getLikeCount() == null ? 0 : article.getLikeCount(),
                authorId,
                authorId == null ? "站长" : names.getOrDefault(authorId, "用户 " + authorId),
                article.getStatus(),
                article.getRejectReason() == null ? "" : article.getRejectReason(),
                article.getPublishedAt(),
                article.getCreatedAt(),
                article.getUpdatedAt());
    }

    private Map<Long, String> authorNames(List<Article> rows) {
        List<Long> ids = rows.stream()
                .map(Article::getAuthorUserId)
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> names = new LinkedHashMap<>();
        for (BlogUser user : blogUserMapper.selectBatchIds(ids)) {
            names.put(user.getId(), user.getNickname() == null || user.getNickname().isBlank()
                    ? user.getUsername() : user.getNickname());
        }
        return names;
    }

    private String tagsJson(List<String> raw) {
        List<String> tags = new ArrayList<>();
        if (raw != null) {
            for (String tag : raw) {
                String value = tag == null ? "" : tag.trim();
                if (value.isEmpty()) {
                    continue;
                }
                if (value.length() > MAX_TAG_LENGTH) {
                    value = value.substring(0, MAX_TAG_LENGTH);
                }
                if (!tags.contains(value)) {
                    tags.add(value);
                }
                if (tags.size() >= MAX_TAGS) {
                    break;
                }
            }
        }
        try {
            return objectMapper.writeValueAsString(tags);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private List<String> parseTags(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String uniqueSlug(String base, String excludeId) {
        String candidate = base;
        if (candidate.isEmpty() || candidate.length() > 140) {
            candidate = (candidate.isEmpty() ? Ulid.generate() : candidate.substring(0, 140)).toLowerCase(Locale.ROOT);
        }
        String current = candidate;
        for (int i = 2; i < 100; i++) {
            Article exists = articleMapper.selectOne(new LambdaQueryWrapper<Article>()
                    .eq(Article::getSlug, current)
                    .last("LIMIT 1"));
            if (exists == null || exists.getId().equals(excludeId)) {
                return current;
            }
            current = candidate + "-" + i;
        }
        return Ulid.generate().toLowerCase(Locale.ROOT);
    }

    private String slugify(String title) {
        String slug = title.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\u4e00-\\u9fa5]+", "-")
                .replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? Ulid.generate().toLowerCase(Locale.ROOT) : slug;
    }

    private String plain(String content, int max) {
        String text = content
                .replaceAll("(?m)^#{1,6}\\s*", "")
                .replaceAll("[*_`>\\[\\]()!-]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return text.length() > max ? text.substring(0, max) : text;
    }
}
