package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.config.AdminGuard;
import com.agenthub.blog.config.BlogJwtVerifier;
import com.agenthub.blog.dto.AdminBarrageRow;
import com.agenthub.blog.dto.AdminChartsView;
import com.agenthub.blog.dto.AdminCheckinRow;
import com.agenthub.blog.dto.AdminCommentRow;
import com.agenthub.blog.dto.AdminFoodRow;
import com.agenthub.blog.dto.AdminMomentRow;
import com.agenthub.blog.dto.AdminPage;
import com.agenthub.blog.dto.AdminPlaylistRow;
import com.agenthub.blog.dto.AdminSessionView;
import com.agenthub.blog.dto.AdminStatsView;
import com.agenthub.blog.dto.AdminTokenPair;
import com.agenthub.blog.dto.AdminTokenRequest;
import com.agenthub.blog.dto.ArticleDetailView;
import com.agenthub.blog.dto.ArticlePage;
import com.agenthub.blog.dto.ArticleRequest;
import com.agenthub.blog.dto.ArticleReviewRequest;
import com.agenthub.blog.dto.MetricsRequest;
import com.agenthub.blog.dto.MusicTrackView;
import com.agenthub.blog.dto.PlaylistRequest;
import com.agenthub.blog.dto.PlaylistView;
import com.agenthub.blog.dto.StatusRequest;
import com.agenthub.blog.dto.TrackRequest;
import com.agenthub.blog.dto.WallpaperEditionView;
import com.agenthub.blog.dto.WallpaperView;
import com.agenthub.blog.service.AdminAuthService;
import com.agenthub.blog.service.AdminService;
import com.agenthub.blog.service.ArticleService;
import com.agenthub.blog.service.MusicService;
import com.agenthub.blog.service.PlaylistService;
import com.agenthub.blog.service.WallpaperService;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 站长审核入口：使用 Agent 登录态（Authorization: Bearer），要求 role=admin。
 *
 * <p>access token 过期时前端调用 /refresh，由本服务转发 Agent 完成续期，
 * 全程不接触账号密码。</p>
 */
@RestController
@RequestMapping("/blog/v1/admin")
public class AdminController {

    private final AdminGuard adminGuard;
    private final BlogJwtVerifier jwtVerifier;
    private final AdminAuthService adminAuthService;
    private final AdminService adminService;
    private final MusicService musicService;
    private final PlaylistService playlistService;
    private final ArticleService articleService;
    private final WallpaperService wallpaperService;

    public AdminController(AdminGuard adminGuard,
                           BlogJwtVerifier jwtVerifier,
                           AdminAuthService adminAuthService,
                           AdminService adminService,
                           MusicService musicService,
                           PlaylistService playlistService,
                           ArticleService articleService,
                           WallpaperService wallpaperService) {
        this.adminGuard = adminGuard;
        this.jwtVerifier = jwtVerifier;
        this.adminAuthService = adminAuthService;
        this.adminService = adminService;
        this.musicService = musicService;
        this.playlistService = playlistService;
        this.articleService = articleService;
        this.wallpaperService = wallpaperService;
    }

    @PostMapping("/session")
    public Result<AdminSessionView> session(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (adminGuard.devBypass()) {
            return Result.ok(new AdminSessionView(
                    "开发模式", "admin", Instant.now().plus(365, ChronoUnit.DAYS)));
        }
        BlogJwtVerifier.AdminPrincipal principal = jwtVerifier.verifyAccess(authorization);
        return Result.ok(new AdminSessionView(principal.username(), principal.role(), principal.expiresAt()));
    }

    @PostMapping("/refresh")
    public Result<AdminTokenPair> refresh(@Valid @RequestBody AdminTokenRequest request) {
        return Result.ok(adminAuthService.refresh(request.refreshToken()));
    }

    @GetMapping("/stats")
    public Result<AdminStatsView> stats(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(adminService.stats());
    }

    /** 概览可视化：近 7 日趋势 + 热门榜单 + 内容构成 */
    @GetMapping("/stats/charts")
    public Result<AdminChartsView> charts(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(adminService.charts());
    }

    @GetMapping("/checkins")
    public Result<AdminPage<AdminCheckinRow>> checkins(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(adminService.checkins(page, size, keyword));
    }

    @GetMapping("/comments")
    public Result<AdminPage<AdminCommentRow>> comments(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(adminService.comments(page, size, keyword, status));
    }

    @PostMapping("/comments/{id}/status")
    public Result<Void> updateCommentStatus(@PathVariable String id,
                                            @Valid @RequestBody StatusRequest request,
                                            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.updateCommentStatus(id, request.status());
        return Result.ok();
    }

    @DeleteMapping("/comments/{id}")
    public Result<Void> deleteComment(@PathVariable String id,
                                      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.deleteComment(id);
        return Result.ok();
    }

    @GetMapping("/barrage")
    public Result<AdminPage<AdminBarrageRow>> barrage(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(adminService.barrage(page, size, keyword, status));
    }

    @PostMapping("/barrage/{id}/status")
    public Result<Void> updateBarrageStatus(@PathVariable String id,
                                            @Valid @RequestBody StatusRequest request,
                                            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.updateBarrageStatus(id, request.status());
        return Result.ok();
    }

    @DeleteMapping("/barrage/{id}")
    public Result<Void> deleteBarrage(@PathVariable String id,
                                      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.deleteBarrage(id);
        return Result.ok();
    }

    @GetMapping("/moments")
    public Result<AdminPage<AdminMomentRow>> moments(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(adminService.moments(page, size, keyword, status));
    }

    @PostMapping("/moments/{id}/status")
    public Result<Void> updateMomentStatus(@PathVariable String id,
                                           @Valid @RequestBody StatusRequest request,
                                           @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.updateMomentStatus(id, request.status());
        return Result.ok();
    }

    @DeleteMapping("/moments/{id}")
    public Result<Void> deleteMoment(@PathVariable String id,
                                     @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.deleteMoment(id);
        return Result.ok();
    }

    @GetMapping("/music")
    public Result<java.util.List<MusicTrackView>> music(
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String category,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(musicService.list(status, category));
    }

    @PostMapping(value = "/music", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<MusicTrackView> uploadMusic(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "cover", required = false) MultipartFile cover,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "artist", required = false) String artist,
            @RequestParam(value = "category", required = false) String category,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(musicService.add(file, cover, title, artist, category));
    }

    @PostMapping("/music/{id}/review")
    public Result<Void> reviewMusic(@PathVariable String id,
                                    @Valid @RequestBody StatusRequest request,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        musicService.review(id, request.status(), null);
        return Result.ok();
    }

    /** 曲目数值维护：播放量/点赞量直接改列 */
    @PatchMapping("/music/{id}/metrics")
    public Result<Void> updateMusicMetrics(@PathVariable String id,
                                           @RequestBody(required = false) MetricsRequest request,
                                           @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.updateMusicMetrics(id, request);
        return Result.ok();
    }

    @DeleteMapping("/music/{id}")
    public Result<Void> deleteMusic(@PathVariable String id,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        musicService.delete(id);
        return Result.ok();
    }

    /* ---------- 歌单管理：公开歌单与用户歌单统一查看、编辑 ---------- */

    @GetMapping("/playlists")
    public Result<java.util.List<AdminPlaylistRow>> playlists(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(playlistService.adminList());
    }

    @GetMapping("/playlists/{id}")
    public Result<com.agenthub.blog.dto.PlaylistDetailView> playlistDetail(
            @PathVariable String id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(playlistService.adminDetail(id));
    }

    @PostMapping("/playlists")
    public Result<PlaylistView> createPlaylist(
            @RequestBody(required = false) PlaylistRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(playlistService.adminCreate(request));
    }

    @PatchMapping("/playlists/{id}")
    public Result<PlaylistView> updatePlaylist(
            @PathVariable String id,
            @RequestBody(required = false) PlaylistRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(playlistService.adminUpdate(id, request));
    }

    @DeleteMapping("/playlists/{id}")
    public Result<Void> deletePlaylist(
            @PathVariable String id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        playlistService.adminDelete(id);
        return Result.ok();
    }

    @PostMapping("/playlists/{id}/tracks")
    public Result<PlaylistView> addPlaylistTrack(
            @PathVariable String id,
            @RequestBody TrackRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(playlistService.adminAddTrack(id, request.trackId()));
    }

    @DeleteMapping("/playlists/{id}/tracks/{trackId}")
    public Result<PlaylistView> removePlaylistTrack(
            @PathVariable String id,
            @PathVariable String trackId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(playlistService.adminRemoveTrack(id, trackId));
    }

    /* ---------- 文章管理：全量查看、审核、编辑与删除 ---------- */

    @GetMapping("/articles")
    public Result<ArticlePage> articles(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String word,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(articleService.adminList(page, size, status, word));
    }

    @GetMapping("/articles/{id}")
    public Result<ArticleDetailView> articleDetail(
            @PathVariable String id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(articleService.adminDetail(id));
    }

    @PostMapping("/articles/{id}/review")
    public Result<Void> reviewArticle(
            @PathVariable String id,
            @RequestBody(required = false) ArticleReviewRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        articleService.review(id, request == null ? null : request.status(),
                request == null ? null : request.note());
        return Result.ok();
    }

    @PatchMapping("/articles/{id}")
    public Result<ArticleDetailView> updateArticle(
            @PathVariable String id,
            @RequestBody(required = false) ArticleRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(articleService.adminUpdate(id, request));
    }

    /** 文章数值维护：阅读量/点赞量直接改列 */
    @PatchMapping("/articles/{id}/metrics")
    public Result<Void> updateArticleMetrics(@PathVariable String id,
                                             @RequestBody(required = false) MetricsRequest request,
                                             @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.updateArticleMetrics(id, request);
        return Result.ok();
    }

    /* ---------- 食记管理：打卡列表、数值维护与删除 ---------- */

    @GetMapping("/food")
    public Result<AdminPage<AdminFoodRow>> food(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String visibility,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(adminService.food(page, size, keyword, visibility));
    }

    /** 食记数值维护：阅读量/点赞量直接改列 */
    @PatchMapping("/food/{id}/metrics")
    public Result<Void> updateFoodMetrics(@PathVariable String id,
                                          @RequestBody(required = false) MetricsRequest request,
                                          @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.updateFoodMetrics(id, request);
        return Result.ok();
    }

    @DeleteMapping("/food/{id}")
    public Result<Void> deleteFood(@PathVariable String id,
                                   @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        adminService.deleteFood(id);
        return Result.ok();
    }

    @DeleteMapping("/articles/{id}")
    public Result<Void> deleteArticle(
            @PathVariable String id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        articleService.adminDelete(id);
        return Result.ok();
    }

    /* ---------- 站内背景：图片/视频按场景独立生效，未配置回退全站默认 ---------- */

    @GetMapping("/wallpapers")
    public Result<java.util.List<WallpaperView>> wallpapers(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(wallpaperService.list());
    }

    @PostMapping(value = "/wallpapers", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<WallpaperView> uploadWallpaper(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "cover", required = false) MultipartFile cover,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "scene", required = false) String scene,
            @RequestParam(value = "tone", required = false) String tone,
            @RequestParam(value = "edition", required = false) String edition,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(wallpaperService.upload(file, name, cover, scene, tone, edition));
    }

    @PostMapping("/wallpapers/{id}/activate")
    public Result<Void> activateWallpaper(
            @PathVariable String id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        wallpaperService.activate(id);
        return Result.ok();
    }

    /** 清空某场景的独立背景，让页面回退到全站默认 */
    @PostMapping("/wallpapers/scenes/{scene}/reset")
    public Result<Void> resetWallpaperScene(
            @PathVariable String scene,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        wallpaperService.resetScene(scene);
        return Result.ok();
    }

    @PatchMapping("/wallpapers/{id}")
    public Result<Void> renameWallpaper(
            @PathVariable String id,
            @RequestParam(value = "name", required = false) String name,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        wallpaperService.rename(id, name);
        return Result.ok();
    }

    @DeleteMapping("/wallpapers/{id}")
    public Result<Void> deleteWallpaper(
            @PathVariable String id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        wallpaperService.delete(id);
        return Result.ok();
    }

    /* ---------- 背景期数：批量分组、一键应用整期、一键回到原始版本 ---------- */

    /** 期数概览列表 */
    @GetMapping("/wallpapers/editions")
    public Result<java.util.List<WallpaperEditionView>> wallpaperEditions(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(wallpaperService.editions());
    }

    /** 一键应用整期：各场景同时切到该期最新的一套背景 */
    @PostMapping("/wallpapers/editions/{edition}/apply")
    public Result<Integer> applyWallpaperEdition(
            @PathVariable String edition,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        return Result.ok(wallpaperService.applyEdition(edition));
    }

    /** 重命名一期栏目 */
    @PatchMapping("/wallpapers/editions/{edition}")
    public Result<Void> renameWallpaperEdition(
            @PathVariable String edition,
            @RequestParam(value = "name") String name,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        wallpaperService.renameEdition(edition, name);
        return Result.ok();
    }

    /** 删除一期：连同该期所有背景文件一起清理 */
    @DeleteMapping("/wallpapers/editions/{edition}")
    public Result<Void> deleteWallpaperEdition(
            @PathVariable String edition,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        wallpaperService.deleteEdition(edition);
        return Result.ok();
    }

    /** 一键回到原始版本：清空所有生效背景，回退站点内置壁纸 */
    @PostMapping("/wallpapers/reset-all")
    public Result<Void> resetAllWallpapers(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminGuard.verify(authorization);
        wallpaperService.resetAll();
        return Result.ok();
    }
}
