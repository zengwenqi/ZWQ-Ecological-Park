package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.config.RequireLogin;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.MusicTrackView;
import com.agenthub.blog.service.MusicService;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 曲库：公开列表供全站播放器读取（仅已发布，支持分类筛选），
 * 登录用户可上传自己的曲目（待审核）、编辑已上传曲目的元信息，
 * 个人中心可查看上传状态。
 */
@RestController
@RequestMapping("/blog/v1")
public class MusicController {

    private final MusicService musicService;

    public MusicController(MusicService musicService) {
        this.musicService = musicService;
    }

    /** 公开曲库：category 为空返回全部 */
    @GetMapping("/music")
    public Result<List<MusicTrackView>> list(@RequestParam(value = "category", required = false) String category) {
        return Result.ok(musicService.list(category));
    }

    /** 播放上报：前端起播时调用，播放量 +1（前端按会话去重） */
    @PostMapping("/music/{id}/play")
    public Result<Void> play(@PathVariable String id) {
        musicService.reportPlay(id);
        return Result.ok();
    }

    /** 登录用户上传曲目：封面必填，进入待审核状态 */
    @PostMapping(value = "/music", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequireLogin
    public Result<MusicTrackView> upload(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "cover", required = false) MultipartFile cover,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "artist", required = false) String artist,
            @RequestParam(value = "category", required = false) String category,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(musicService.add(file, cover, title, artist, category,
                context.userId(), MusicService.STATUS_PENDING));
    }

    /** 我的上传：含待审、已发布与已下架 */
    @GetMapping("/me/music")
    @RequireLogin
    public Result<List<MusicTrackView>> mine(
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(musicService.listByOwner(context.userId()));
    }

    /** 编辑自己上传的曲目：曲名/艺人/分类/封面，编辑后回到待审核 */
    @PatchMapping(value = "/me/music/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequireLogin
    public Result<MusicTrackView> edit(
            @PathVariable String id,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "artist", required = false) String artist,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "cover", required = false) MultipartFile cover,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(musicService.editMine(id, context.userId(), title, artist, category, cover));
    }
}
