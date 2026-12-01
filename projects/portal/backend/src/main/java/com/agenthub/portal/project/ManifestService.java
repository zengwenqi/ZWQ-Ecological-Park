package com.agenthub.portal.project;

import com.agenthub.portal.common.error.ApiException;
import com.agenthub.portal.config.PortalProperties;
import com.agenthub.portal.content.MediaRef;
import com.agenthub.portal.content.StoryBlock;
import com.agenthub.portal.content.StoryValidation;
import com.agenthub.portal.storage.MinioContentStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * 项目清单：MinIO 的 {@code meta/projects/*.json} 即事实来源，后台写入后立即重载。
 *
 * <p>本地数据目录只做迁移来源与灾备镜像；MinIO 不可用时回退本地镜像或 classpath 种子并保持只读，
 * 避免写入落到非主存储。坏文件只跳过自己。</p>
 */
@Service
public class ManifestService {

    private static final Logger log = LoggerFactory.getLogger(ManifestService.class);
    private static final Pattern ID_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,31}$");
    private static final Pattern ACCENT_PATTERN = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    private static final Set<String> STATUSES = Set.of("active", "wip", "archived", "planned");
    private static final Set<String> KINDS = Set.of("work", "infra");
    private static final int MAX_GALLERY = 12;
    private static final String OBJECT_PREFIX = "meta/projects/";
    private static final String SEED_MARKER = "meta/.projects-initialized";
    private static final String CONTENT_TYPE = "application/json; charset=utf-8";
    private static final Comparator<ProjectView> ORDER = Comparator
            .comparing((ProjectView p) -> p.featured()).reversed()
            .thenComparingInt(ProjectView::order)
            .thenComparing(Comparator.comparingInt(ProjectView::year).reversed())
            .thenComparing(ProjectView::name);
    private static final Comparator<ProjectManifest> MANIFEST_ORDER = Comparator
            .comparing((ProjectManifest m) -> Boolean.TRUE.equals(m.featured())).reversed()
            .thenComparingInt(m -> m.order() == null ? 100 : m.order())
            .thenComparing(m -> m.name() == null ? "" : m.name());

    private final ObjectMapper mapper;
    private final PortalProperties properties;
    private final MinioContentStore store;
    private final PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

    private volatile Snapshot snapshot = new Snapshot(List.of(), List.of(), Map.of());
    private volatile long lastCheck = 0L;

    public ManifestService(ObjectMapper mapper, PortalProperties properties, MinioContentStore store) {
        this.mapper = mapper;
        this.properties = properties;
        this.store = store;
    }

    @PostConstruct
    public void init() {
        bootstrap();
        reload();
    }

    public List<ProjectView> projects() {
        maybeReload();
        return snapshot.projects();
    }

    public Optional<ProjectView> project(String id) {
        maybeReload();
        return snapshot.projects().stream()
                .filter(project -> project.id().equals(id))
                .findFirst();
    }

    public List<String> warnings() {
        maybeReload();
        return snapshot.warnings();
    }

    /** 后台读取原始清单（包含 hidden 字段） */
    public ProjectManifest raw(String id) {
        maybeReload();
        ProjectManifest manifest = snapshot.raw().get(id);
        if (manifest == null) {
            throw new ApiException(40400, HttpStatus.NOT_FOUND, "项目不存在");
        }
        return manifest;
    }

    /** 后台列表：全部项目，含隐藏项 */
    public List<ProjectManifest> rawAll() {
        maybeReload();
        return snapshot.raw().values().stream().sorted(MANIFEST_ORDER).toList();
    }

    /** 新增或覆盖项目对象，校验不通过时拒绝写入 */
    public ProjectManifest save(ProjectManifest manifest) {
        if (manifest == null) {
            throw ApiException.badRequest("项目内容不能为空");
        }
        List<String> issues = validate(manifest);
        if (!issues.isEmpty()) {
            throw ApiException.badRequest("项目信息不合法：" + String.join("；", issues));
        }
        String json;
        try {
            json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(manifest);
        } catch (IOException ex) {
            log.error("项目清单序列化失败：{}", manifest.id(), ex);
            throw new ApiException(50002, HttpStatus.INTERNAL_SERVER_ERROR, "保存失败，请稍后重试");
        }
        store.writeText(keyOf(manifest.id()), json, CONTENT_TYPE);
        mirror(manifest.id(), json);
        reload();
        return manifest;
    }

    public void delete(String id) {
        if (!store.delete(keyOf(id))) {
            throw new ApiException(40400, HttpStatus.NOT_FOUND, "项目不存在");
        }
        deleteMirror(id);
        reload();
    }

    /** 主存储位置，供后台展示 */
    public String storageLocation() {
        String location = store.location(OBJECT_PREFIX);
        return location.endsWith("/") ? location.substring(0, location.length() - 1) : location;
    }

    /** 本地灾备镜像目录，供后台展示 */
    public Path mirrorDirectory() {
        String configured = properties.manifests().dir();
        return configured.isBlank()
                ? Path.of(properties.dataDir(), "projects")
                : Path.of(configured);
    }

    private void maybeReload() {
        long now = System.currentTimeMillis();
        long interval = properties.manifests().refreshSeconds() * 1000L;
        if (now - lastCheck < interval) {
            return;
        }
        synchronized (this) {
            if (now - lastCheck < interval) {
                return;
            }
            reload();
        }
    }

    private synchronized void reload() {
        lastCheck = System.currentTimeMillis();
        List<String> warnings = new ArrayList<>();
        List<ProjectManifest> manifests;
        try {
            manifests = loadFromStore(warnings);
        } catch (RuntimeException ex) {
            warnings.add("MinIO 不可用，项目清单使用只读回退数据");
            log.warn("MinIO 不可用，项目清单回退到本地/资源种子：{}", ex.getMessage());
            manifests = loadFallback(warnings);
        }
        List<ProjectView> views = new ArrayList<>();
        Map<String, ProjectManifest> raw = new LinkedHashMap<>();
        Set<String> usedIds = new HashSet<>();
        for (ProjectManifest manifest : manifests) {
            String file = manifestName(manifest);
            List<String> issues = validate(manifest);
            if (!issues.isEmpty()) {
                String warning = file + " 已跳过：" + String.join("；", issues);
                warnings.add(warning);
                log.warn("{}", warning);
                continue;
            }
            if (!usedIds.add(manifest.id())) {
                String warning = file + " 已跳过：id 重复（" + manifest.id() + "）";
                warnings.add(warning);
                log.warn("{}", warning);
                continue;
            }
            views.add(normalize(manifest));
            raw.put(manifest.id(), manifest);
        }
        views.sort(ORDER);
        snapshot = new Snapshot(List.copyOf(views), List.copyOf(warnings), Map.copyOf(raw));
        log.info("项目清单已加载：{} 个，存储={}，告警={}", views.size(), storageLocation(), warnings.size());
    }

    /** 首次启用 MinIO 时，把本地已有清单或 classpath 种子灌入对象存储 */
    private void bootstrap() {
        try {
            if (store.readText(SEED_MARKER).isPresent()) {
                return;
            }
            if (!store.list(OBJECT_PREFIX).isEmpty()) {
                markSeeded();
                return;
            }
            List<Seed> seeds = collectSeeds();
            for (Seed seed : seeds) {
                store.writeText(OBJECT_PREFIX + seed.name(), seed.text(), CONTENT_TYPE);
            }
            markSeeded();
            log.info("项目清单已初始化到 MinIO：{} 个 → {}", seeds.size(), storageLocation());
        } catch (RuntimeException ex) {
            log.warn("MinIO 内容存储不可用，项目清单暂时使用只读回退：{}", ex.getMessage());
        }
    }

    /** 标记已初始化，避免用户删空项目后重启又被种子填回来 */
    private void markSeeded() {
        try {
            store.writeText(SEED_MARKER, "initialized", "text/plain; charset=utf-8");
        } catch (RuntimeException ex) {
            log.warn("项目清单初始化标记写入失败：{}", ex.getMessage());
        }
    }

    private List<Seed> collectSeeds() {
        List<Seed> seeds = new ArrayList<>();
        Path dir = mirrorDirectory();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .toList()) {
                    try {
                        seeds.add(new Seed(file.getFileName().toString(),
                                Files.readString(file, StandardCharsets.UTF_8)));
                    } catch (IOException ex) {
                        log.warn("本地项目清单读取失败，跳过：{}", file, ex);
                    }
                }
            } catch (IOException ex) {
                log.warn("无法读取本地清单目录，改用 classpath 种子：{}", dir, ex);
            }
        }
        if (!seeds.isEmpty()) {
            return seeds;
        }
        try {
            Resource[] resources = resolver.getResources("classpath*:manifests/*.json");
            for (Resource resource : resources) {
                String name = resource.getFilename();
                if (name == null || name.isBlank()) {
                    continue;
                }
                try (InputStream in = resource.getInputStream()) {
                    seeds.add(new Seed(name, new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("无法读取项目清单种子", ex);
        }
        return seeds;
    }

    private List<ProjectManifest> loadFromStore(List<String> warnings) {
        List<ProjectManifest> result = new ArrayList<>();
        for (MinioContentStore.StoredObject object : store.list(OBJECT_PREFIX)) {
            String name = object.key().substring(OBJECT_PREFIX.length());
            if (!name.endsWith(".json") || name.contains("/")) {
                continue;
            }
            Optional<String> text = store.readText(object.key());
            if (text.isEmpty()) {
                continue;
            }
            try {
                result.add(mapper.readValue(text.get(), ProjectManifest.class));
            } catch (IOException ex) {
                String warning = name + " 已跳过：无法解析 JSON";
                warnings.add(warning);
                log.warn("{}（{}）", warning, ex.getMessage());
            }
        }
        return result;
    }

    private List<ProjectManifest> loadFallback(List<String> warnings) {
        List<ProjectManifest> result = new ArrayList<>();
        Path dir = mirrorDirectory();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .toList()) {
                    try {
                        result.add(mapper.readValue(file.toFile(), ProjectManifest.class));
                    } catch (IOException ex) {
                        warnings.add(file.getFileName() + " 已跳过：无法解析 JSON");
                    }
                }
            } catch (IOException ex) {
                warnings.add("无法读取本地清单镜像：" + ex.getMessage());
            }
        }
        if (!result.isEmpty()) {
            return result;
        }
        try {
            Resource[] resources = resolver.getResources("classpath*:manifests/*.json");
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    result.add(mapper.readValue(in, ProjectManifest.class));
                } catch (IOException ex) {
                    warnings.add((resource.getFilename() == null ? "种子" : resource.getFilename())
                            + " 已跳过：无法解析 JSON");
                }
            }
        } catch (IOException ex) {
            warnings.add("无法读取 classpath 项目种子");
        }
        return result;
    }

    private String keyOf(String id) {
        return OBJECT_PREFIX + id + ".json";
    }

    /** 本地灾备镜像：失败只告警，不影响 MinIO 主存储 */
    private void mirror(String id, String json) {
        Path dir = mirrorDirectory();
        Path file = dir.resolve(id + ".json");
        Path temp = null;
        try {
            Files.createDirectories(dir);
            temp = Files.createTempFile(dir, id, ".json.tmp");
            try (OutputStream out = Files.newOutputStream(temp)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            log.warn("本地项目清单镜像写入失败，不影响 MinIO 主存储：{}", file, ex);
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

    private void deleteMirror(String id) {
        try {
            Files.deleteIfExists(mirrorDirectory().resolve(id + ".json"));
        } catch (IOException ex) {
            log.warn("本地项目清单镜像删除失败：{}", id, ex);
        }
    }

    private List<String> validate(ProjectManifest m) {
        List<String> issues = new ArrayList<>();
        if (m.id() == null || !ID_PATTERN.matcher(m.id()).matches()) {
            issues.add("id 需为小写字母开头的 2–32 位字母、数字或短横线");
        }
        if (blank(m.name()) || m.name().length() > 40) {
            issues.add("name 缺失或超过 40 字符");
        }
        if (blank(m.tagline()) || m.tagline().length() > 60) {
            issues.add("tagline 缺失或超过 60 字符");
        }
        if (m.description() != null && m.description().length() > 240) {
            issues.add("description 超过 240 字符");
        }
        if (m.kind() != null && !KINDS.contains(m.kind())) {
            issues.add("kind 只能是 work 或 infra");
        }
        if (m.status() == null || !STATUSES.contains(m.status())) {
            issues.add("status 只能是 active / wip / archived / planned");
        }
        if (!httpUrl(m.url())) {
            issues.add("url 缺失或不是 http(s) 地址");
        }
        if (m.repo() != null && !m.repo().isBlank() && !httpUrl(m.repo())) {
            issues.add("repo 不是 http(s) 地址");
        }
        if (m.docs() != null && !m.docs().isBlank() && !httpUrl(m.docs())) {
            issues.add("docs 不是 http(s) 地址");
        }
        if (m.year() == null || m.year() < 2000 || m.year() > 2100) {
            issues.add("year 缺失或超出 2000–2100");
        }
        if (m.accent() == null || !ACCENT_PATTERN.matcher(m.accent()).matches()) {
            issues.add("accent 必须是 #RRGGBB");
        }
        if (m.cover() != null && !m.cover().isEmpty() && !StoryValidation.validRef(m.cover())) {
            issues.add("cover 需选择媒体素材，或填写 http(s) / 站内媒体地址");
        }
        List<String> stack = m.stack();
        if (stack != null) {
            if (stack.size() > 8) {
                issues.add("stack 最多 8 项");
            }
            for (String item : stack) {
                if (blank(item) || item.length() > 20) {
                    issues.add("stack 每项需为 1–20 字符");
                    break;
                }
            }
        }
        List<ProjectManifest.Link> links = m.links();
        if (links != null) {
            if (links.size() > 4) {
                issues.add("links 最多 4 项");
            }
            for (ProjectManifest.Link link : links) {
                if (link == null || blank(link.label()) || !httpUrl(link.url())) {
                    issues.add("links 每项需包含 label 与 http(s) url");
                    break;
                }
            }
        }
        List<GalleryItem> gallery = m.gallery();
        if (gallery != null) {
            if (gallery.size() > MAX_GALLERY) {
                issues.add("gallery 最多 " + MAX_GALLERY + " 项");
            }
            for (GalleryItem item : gallery) {
                if (item == null || !StoryValidation.validRef(item.media())) {
                    issues.add("图库每项需要选择媒体素材");
                    break;
                }
                if (item.caption() != null && item.caption().length() > 80) {
                    issues.add("图库说明最多 80 字符");
                    break;
                }
            }
        }
        issues.addAll(StoryValidation.validate(m.story()));
        return issues;
    }

    private ProjectView normalize(ProjectManifest m) {
        List<String> stack = m.stack() == null ? List.of() : List.copyOf(m.stack());
        List<ProjectManifest.Link> links = m.links() == null ? List.of() : List.copyOf(m.links());
        List<GalleryItem> gallery = m.gallery() == null ? List.of()
                : m.gallery().stream().filter(Objects::nonNull).toList();
        List<StoryBlock> story = m.story() == null ? List.of() : List.copyOf(m.story());
        MediaRef cover = m.cover() == null || m.cover().isEmpty() ? null : m.cover();
        return new ProjectView(
                m.id(),
                m.name(),
                m.tagline(),
                blank(m.description()) ? null : m.description(),
                blank(m.kind()) ? "work" : m.kind(),
                m.status(),
                m.url(),
                blank(m.repo()) ? null : m.repo(),
                blank(m.docs()) ? null : m.docs(),
                m.year(),
                stack,
                m.accent(),
                cover,
                Boolean.TRUE.equals(m.featured()),
                m.order() == null ? 100 : m.order(),
                Boolean.TRUE.equals(m.sso()),
                links,
                gallery,
                story,
                Boolean.TRUE.equals(m.hidden()));
    }

    private String manifestName(ProjectManifest m) {
        return m.id() == null || m.id().isBlank() ? "未命名清单" : m.id() + ".json";
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean httpUrl(String value) {
        return value != null && (value.startsWith("http://") || value.startsWith("https://"));
    }

    /** 封面与图库允许外链，也允许走站内媒体代理 */
    private static boolean mediaUrl(String value) {
        if (blank(value) || value.length() > 400) {
            return false;
        }
        return httpUrl(value)
                || value.startsWith("/portal/v1/media/")
                || value.startsWith("/media/");
    }

    private record Seed(String name, String text) {
    }

    private record Snapshot(List<ProjectView> projects,
                            List<String> warnings,
                            Map<String, ProjectManifest> raw) {
    }
}
