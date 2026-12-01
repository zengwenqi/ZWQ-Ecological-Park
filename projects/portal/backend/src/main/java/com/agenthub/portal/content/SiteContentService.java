package com.agenthub.portal.content;

import com.agenthub.portal.common.error.ApiException;
import com.agenthub.portal.config.PortalProperties;
import com.agenthub.portal.storage.MinioContentStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * 站点叙事内容：以 MinIO 的 {@code meta/site.yml} 为事实来源，保存后立即热生效。
 *
 * <p>本地数据目录只作为迁移来源与灾备镜像；MinIO 不可用时回退读取本地镜像或 classpath 种子（只读），
 * 写入会明确失败，避免数据悄悄落到别的存储。</p>
 */
@Service
public class SiteContentService {

    private static final Logger log = LoggerFactory.getLogger(SiteContentService.class);
    private static final String DEFAULT_CLASSPATH = "classpath:content/site.yml";
    private static final String OBJECT_KEY = "meta/site.yml";
    private static final String CONTENT_TYPE = "application/yaml; charset=utf-8";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());
    private final MinioContentStore store;
    private final Path mirror;
    private final String classpathSeed;
    private volatile SiteContent content;
    private volatile String location;

    public SiteContentService(PortalProperties properties, MinioContentStore store) {
        this.store = store;
        String configured = properties.content().file();
        if (configured.startsWith("classpath:")) {
            this.classpathSeed = configured;
            this.mirror = Path.of(properties.dataDir(), "site.yml");
        } else {
            this.classpathSeed = DEFAULT_CLASSPATH;
            this.mirror = configured.isBlank()
                    ? Path.of(properties.dataDir(), "site.yml")
                    : Path.of(configured);
        }
        load();
    }

    public SiteContent get() {
        return content;
    }

    public SiteContent save(SiteContent next) {
        if (next == null || next.site() == null || next.hero() == null) {
            throw ApiException.badRequest("站点信息与首屏文案不能为空");
        }
        if (blank(next.site().name()) || blank(next.hero().title())) {
            throw ApiException.badRequest("站点名称与首屏标题不能为空");
        }
        List<String> issues = new ArrayList<>();
        if (next.hero().image() != null && !next.hero().image().isEmpty()
                && !StoryValidation.validRef(next.hero().image())) {
            issues.add("首屏主视觉需选择素材或填写有效地址");
        }
        if (next.hero().portrait() != null && !next.hero().portrait().isEmpty()
                && !StoryValidation.validRef(next.hero().portrait())) {
            issues.add("人物照需选择素材或填写有效地址");
        }
        if (next.hero().imageLayout() != null && !next.hero().imageLayout().isBlank()
                && !List.of("split", "backdrop", "none").contains(next.hero().imageLayout())) {
            issues.add("首屏主视觉布局只能是 split / backdrop / none");
        }
        issues.addAll(StoryValidation.validate(next.story()));
        if (!issues.isEmpty()) {
            throw ApiException.badRequest("站点内容不合法：" + String.join("；", issues));
        }
        String text;
        try {
            text = yaml.writeValueAsString(next);
        } catch (IOException ex) {
            log.error("站点内容序列化失败", ex);
            throw new ApiException(50001, HttpStatus.INTERNAL_SERVER_ERROR, "内容保存失败，请稍后重试");
        }
        store.writeText(OBJECT_KEY, text, CONTENT_TYPE);
        mirror(text);
        this.content = next;
        this.location = store.location(OBJECT_KEY);
        log.info("站点内容已写入 MinIO：{}", location);
        return next;
    }

    /** 内容对象位置，供后台展示 */
    public String location() {
        return location;
    }

    private void load() {
        Optional<String> remote;
        try {
            remote = store.readText(OBJECT_KEY);
        } catch (RuntimeException ex) {
            fallback(ex);
            return;
        }
        if (remote.isPresent()) {
            this.content = parse(remote.get(), store.location(OBJECT_KEY));
            this.location = store.location(OBJECT_KEY);
            mirror(remote.get());
            return;
        }

        String seed = readSeed();
        try {
            store.writeText(OBJECT_KEY, seed, CONTENT_TYPE);
        } catch (RuntimeException ex) {
            fallback(ex);
            return;
        }
        this.content = parse(seed, "种子 " + classpathSeed);
        this.location = store.location(OBJECT_KEY);
        mirror(seed);
        log.info("站点内容已初始化到 MinIO：{}", location);
    }

    private void fallback(RuntimeException cause) {
        String source = Files.exists(mirror) ? mirror.toAbsolutePath().toString() : classpathSeed;
        this.content = parse(readFallback(source), source);
        this.location = source + "（MinIO 不可用，只读回退）";
        log.warn("MinIO 不可用，站点内容回退到只读数据：{}（{}）", source, cause.getMessage());
    }

    private String readSeed() {
        if (Files.exists(mirror)) {
            try {
                return Files.readString(mirror, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new IllegalStateException("无法读取本地站点内容：" + mirror, ex);
            }
        }
        try {
            Resource seed = new ClassPathResource(classpathSeed.substring("classpath:".length()));
            try (InputStream in = seed.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("无法读取站点内容种子：" + classpathSeed, ex);
        }
    }

    private String readFallback(String source) {
        if (!source.startsWith("classpath:")) {
            try {
                return Files.readString(Path.of(source), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                log.warn("本地站点内容读取失败，改用 classpath 种子：{}", source, ex);
            }
        }
        try {
            Resource seed = new ClassPathResource(classpathSeed.substring("classpath:".length()));
            try (InputStream in = seed.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("站点内容不可用：MinIO 与本地种子均读取失败", ex);
        }
    }

    private SiteContent parse(String text, String source) {
        try {
            SiteContent loaded = yaml.readValue(text, SiteContent.class);
            if (loaded == null || loaded.site() == null || loaded.hero() == null) {
                throw new IllegalStateException("站点内容缺少 site 或 hero：" + source);
            }
            return loaded;
        } catch (IOException ex) {
            throw new IllegalStateException("无法解析站点内容：" + source, ex);
        }
    }

    /** 本地灾备镜像：失败只告警，不影响 MinIO 主存储 */
    private void mirror(String text) {
        Path temp = null;
        try {
            Files.createDirectories(mirror.getParent());
            temp = Files.createTempFile(mirror.getParent(), "site", ".yml.tmp");
            try (OutputStream out = Files.newOutputStream(temp)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            try {
                Files.move(temp, mirror, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, mirror, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            log.warn("本地站点内容镜像写入失败，不影响 MinIO 主存储：{}", mirror, ex);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响结果
                }
            }
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
