package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.dto.WallpaperView;
import com.agenthub.blog.service.WallpaperService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 站内背景公开接口：按场景取当前生效的一套。
 * 不传 scene 等价于 global；场景未单独配置时自动回退全站默认。
 */
@RestController
@RequestMapping("/blog/v1")
public class WallpaperController {

    private final WallpaperService wallpaperService;

    public WallpaperController(WallpaperService wallpaperService) {
        this.wallpaperService = wallpaperService;
    }

    @GetMapping("/wallpaper/current")
    public Result<WallpaperView> current(
            @RequestParam(value = "scene", required = false) String scene) {
        return Result.ok(wallpaperService.current(scene));
    }
}
