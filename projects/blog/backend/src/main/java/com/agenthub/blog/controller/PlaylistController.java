package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.config.RequireLogin;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.PlaylistDetailView;
import com.agenthub.blog.dto.PlaylistRequest;
import com.agenthub.blog.dto.PlaylistView;
import com.agenthub.blog.dto.TrackRequest;
import com.agenthub.blog.service.PlaylistService;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 歌单：公开默认歌单访客可读；喜欢与自建歌单要求登录。
 */
@RestController
@RequestMapping("/blog/v1")
public class PlaylistController {

    private final PlaylistService playlistService;

    public PlaylistController(PlaylistService playlistService) {
        this.playlistService = playlistService;
    }

    /** 访客可见的公开歌单（系统默认歌单） */
    @GetMapping("/playlists")
    public Result<List<PlaylistView>> publicPlaylists() {
        return Result.ok(playlistService.publicPlaylists());
    }

    /** 歌单详情：登录用户可读自己的私有歌单 */
    @GetMapping("/playlists/{id}")
    public Result<PlaylistDetailView> detail(
            @PathVariable String id,
            @RequestAttribute(value = UserContext.ATTRIBUTE, required = false) UserContext context) {
        return Result.ok(playlistService.detail(id, context == null ? null : context.userId()));
    }

    @GetMapping("/me/playlists")
    @RequireLogin
    public Result<List<PlaylistView>> mine(
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(playlistService.mine(context.userId()));
    }

    @PostMapping("/me/playlists")
    @RequireLogin
    public Result<PlaylistView> create(
            @RequestBody(required = false) PlaylistRequest request,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(playlistService.create(context.userId(), request));
    }

    @PatchMapping("/me/playlists/{id}")
    @RequireLogin
    public Result<PlaylistView> update(
            @PathVariable String id,
            @RequestBody(required = false) PlaylistRequest request,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(playlistService.update(context.userId(), id, request));
    }

    @DeleteMapping("/me/playlists/{id}")
    @RequireLogin
    public Result<Void> delete(
            @PathVariable String id,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        playlistService.delete(context.userId(), id);
        return Result.ok();
    }

    @PostMapping("/me/playlists/{id}/tracks")
    @RequireLogin
    public Result<PlaylistView> addTrack(
            @PathVariable String id,
            @RequestBody TrackRequest request,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(playlistService.addTrack(context.userId(), id, request.trackId()));
    }

    @DeleteMapping("/me/playlists/{id}/tracks/{trackId}")
    @RequireLogin
    public Result<PlaylistView> removeTrack(
            @PathVariable String id,
            @PathVariable String trackId,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(playlistService.removeTrack(context.userId(), id, trackId));
    }

    /** 已喜欢的曲目 ID 集合 */
    @GetMapping("/me/likes")
    @RequireLogin
    public Result<List<String>> likes(
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(List.copyOf(playlistService.likedIds(context.userId())));
    }

    @PutMapping("/me/likes/{trackId}")
    @RequireLogin
    public Result<Void> like(
            @PathVariable String trackId,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        playlistService.like(context.userId(), trackId);
        return Result.ok();
    }

    @DeleteMapping("/me/likes/{trackId}")
    @RequireLogin
    public Result<Void> unlike(
            @PathVariable String trackId,
            @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        playlistService.unlike(context.userId(), trackId);
        return Result.ok();
    }
}
