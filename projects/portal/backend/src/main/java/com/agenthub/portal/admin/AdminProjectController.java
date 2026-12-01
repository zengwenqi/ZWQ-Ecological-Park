package com.agenthub.portal.admin;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.common.error.ApiException;
import com.agenthub.portal.project.ManifestService;
import com.agenthub.portal.project.ProjectManifest;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台项目清单：直接增删改 {@code dataDir/projects/*.json}。
 */
@RestController
@RequestMapping("/portal/v1/admin/projects")
public class AdminProjectController {

    private static final Pattern ID_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,31}$");

    private final ManifestService manifestService;

    public AdminProjectController(ManifestService manifestService) {
        this.manifestService = manifestService;
    }

    @GetMapping
    public Result<List<ProjectManifest>> list() {
        return Result.ok(manifestService.rawAll());
    }

    @GetMapping("/{id}")
    public Result<ProjectManifest> get(@PathVariable String id) {
        return Result.ok(manifestService.raw(id));
    }

    @PostMapping
    public Result<ProjectManifest> create(@RequestBody ProjectManifest manifest) {
        if (manifest == null || manifest.id() == null || !ID_PATTERN.matcher(manifest.id()).matches()) {
            throw ApiException.badRequest("项目 id 需为小写字母开头的 2–32 位字母、数字或短横线");
        }
        if (manifestService.project(manifest.id()).isPresent()) {
            throw ApiException.badRequest("项目 id 已存在：" + manifest.id());
        }
        return Result.ok(manifestService.save(manifest));
    }

    @PutMapping("/{id}")
    public Result<ProjectManifest> update(@PathVariable String id, @RequestBody ProjectManifest manifest) {
        if (manifest == null) {
            throw ApiException.badRequest("项目内容不能为空");
        }
        // 路径 id 为准，避免编辑器里的 id 与文件名不一致
        ProjectManifest next = new ProjectManifest(id, manifest.name(), manifest.tagline(),
                manifest.description(), manifest.kind(), manifest.status(), manifest.url(),
                manifest.repo(), manifest.docs(), manifest.year(), manifest.stack(), manifest.accent(),
                manifest.cover(), manifest.featured(), manifest.order(), manifest.sso(), manifest.hidden(),
                manifest.links(), manifest.gallery(), manifest.story());
        return Result.ok(manifestService.save(next));
    }

    @DeleteMapping("/{id}")
    public Result<Boolean> delete(@PathVariable String id) {
        manifestService.delete(id);
        return Result.ok(true);
    }
}
