package com.agenthub.portal.project;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.common.error.ApiException;
import com.agenthub.portal.config.PortalProperties;
import com.agenthub.portal.media.MediaReferenceResolver;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 项目矩阵：默认只返回 kind=work 且未 hidden 的项目。
 */
@RestController
@RequestMapping("/portal/v1")
public class ProjectController {

    private static final Set<String> STATUSES = Set.of("active", "wip", "archived", "planned");

    private final ManifestService manifestService;
    private final MediaReferenceResolver mediaResolver;
    private final PortalProperties.Links links;

    public ProjectController(ManifestService manifestService, MediaReferenceResolver mediaResolver,
                             PortalProperties properties) {
        this.manifestService = manifestService;
        this.mediaResolver = mediaResolver;
        this.links = properties.links();
    }

    /**
     * 项目清单里的 url 是种子数据（localhost），线上要换成运行时配置的公网地址。
     * 未配置时保留空串，前端会隐藏入口而不是跳到访客本机的 localhost。
     */
    private ProjectView withPublicUrl(ProjectView view) {
        if (view == null) {
            return null;
        }
        String publicUrl = switch (view.id()) {
            case "agent" -> links.agentUrl();
            case "blog" -> links.blogUrl();
            case "sso" -> links.ssoUrl();
            default -> null;
        };
        if (publicUrl == null || publicUrl.isBlank()) {
            return new ProjectView(view.id(), view.name(), view.tagline(), view.description(),
                    view.kind(), view.status(), "", view.repo(), view.docs(), view.year(), view.stack(),
                    view.accent(), view.cover(), view.featured(), view.order(), view.sso(), view.links(),
                    view.gallery(), view.story(), view.hidden());
        }
        return new ProjectView(view.id(), view.name(), view.tagline(), view.description(),
                view.kind(), view.status(), publicUrl, view.repo(), view.docs(), view.year(), view.stack(),
                view.accent(), view.cover(), view.featured(), view.order(), view.sso(), view.links(),
                view.gallery(), view.story(), view.hidden());
    }

    @GetMapping("/projects")
    public Result<ProjectsPage> list(@RequestParam(required = false) String status,
                                     @RequestParam(required = false) Integer year,
                                     @RequestParam(defaultValue = "false") boolean includeInfra) {
        if (status != null && !status.isBlank() && !STATUSES.contains(status)) {
            throw ApiException.badRequest("status 只能是 active / wip / archived / planned");
        }
        List<ProjectView> items = manifestService.projects().stream()
                .filter(p -> !p.hidden())
                .filter(p -> includeInfra || "work".equals(p.kind()))
                .filter(p -> status == null || status.isBlank() || status.equals(p.status()))
                .filter(p -> year == null || p.year() == year)
                .map(mediaResolver::resolveProject)
                .map(this::withPublicUrl)
                .toList();
        return Result.ok(new ProjectsPage(items.size(), items));
    }

    @GetMapping("/projects/{id}")
    public Result<ProjectView> detail(@PathVariable String id) {
        return manifestService.project(id)
                .filter(project -> !project.hidden())
                .map(mediaResolver::resolveProject)
                .map(this::withPublicUrl)
                .map(Result::ok)
                .orElseThrow(() -> new ApiException(40400, HttpStatus.NOT_FOUND, "项目不存在"));
    }

    public record ProjectsPage(int total, List<ProjectView> items) {
    }
}
