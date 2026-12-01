package com.agenthub.portal.admin;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.config.PortalProperties;
import com.agenthub.portal.content.SiteContentService;
import com.agenthub.portal.project.ManifestService;
import com.agenthub.portal.project.ProjectManifest;
import com.agenthub.portal.storage.MinioContentStore;
import java.nio.file.Path;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台概览：告诉维护者数据实际落在哪个对象存储与哪个本地镜像里。
 */
@RestController
@RequestMapping("/portal/v1/admin/overview")
public class AdminOverviewController {

    private final PortalProperties properties;
    private final SiteContentService siteContentService;
    private final ManifestService manifestService;
    private final MinioContentStore store;

    public AdminOverviewController(PortalProperties properties,
                                   SiteContentService siteContentService,
                                   ManifestService manifestService,
                                   MinioContentStore store) {
        this.properties = properties;
        this.siteContentService = siteContentService;
        this.manifestService = manifestService;
        this.store = store;
    }

    public record Overview(String storage, String dataDir, String siteFile, String projectsDir,
                           int projectCount, int hiddenCount, int galleryCount,
                           List<String> warnings) {
    }

    @GetMapping
    public Result<Overview> overview() {
        List<ProjectManifest> projects = manifestService.rawAll();
        int hidden = 0;
        int gallery = 0;
        for (ProjectManifest project : projects) {
            if (Boolean.TRUE.equals(project.hidden())) {
                hidden++;
            }
            if (project.gallery() != null) {
                gallery += project.gallery().size();
            }
        }
        String dataDir = Path.of(properties.dataDir()).toAbsolutePath().normalize().toString();
        return Result.ok(new Overview(
                store.storageLocation(),
                dataDir,
                siteContentService.location(),
                manifestService.storageLocation(),
                projects.size(),
                hidden,
                gallery,
                manifestService.warnings()));
    }
}
