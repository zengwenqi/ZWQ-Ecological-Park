package com.agenthub.blog.controller;

import com.agenthub.blog.common.api.Result;
import com.agenthub.blog.common.web.ClientIp;
import com.agenthub.blog.config.RequireLogin;
import com.agenthub.blog.config.UserContext;
import com.agenthub.blog.dto.FoodAlbumPage;
import com.agenthub.blog.dto.FoodCheckinRequest;
import com.agenthub.blog.dto.FoodCheckinView;
import com.agenthub.blog.dto.FoodCityView;
import com.agenthub.blog.dto.FoodLikeState;
import com.agenthub.blog.dto.FoodPage;
import com.agenthub.blog.dto.FoodSpotSummary;
import com.agenthub.blog.dto.FoodStatsView;
import com.agenthub.blog.dto.FoodWantRequest;
import com.agenthub.blog.dto.FoodWantView;
import com.agenthub.blog.dto.UploadView;
import com.agenthub.blog.service.FoodService;
import com.agenthub.blog.service.MediaService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 食记：公共广场（推荐 / 踩雷）+ 我的空间（打卡与待打卡）。
 *
 * <p>浏览公开、写入登录；私有打卡只有本人可见。</p>
 */
@RestController
@RequestMapping("/blog/v1")
public class FoodController {

    private final FoodService foodService;
    private final MediaService mediaService;

    public FoodController(FoodService foodService, MediaService mediaService) {
        this.foodService = foodService;
        this.mediaService = mediaService;
    }

    /* ---------- 公共广场 ---------- */

    @GetMapping("/food/feed")
    public Result<FoodPage> feed(@RequestParam(required = false) String verdict,
                                 @RequestParam(required = false) String city,
                                 @RequestParam(defaultValue = "1") int page,
                                 @RequestParam(defaultValue = "12") int size,
                                 @RequestParam(required = false) String sort,
                                 @RequestAttribute(value = UserContext.ATTRIBUTE, required = false) UserContext context) {
        return Result.ok(foodService.feed(verdict, city, page, size, sort, context == null ? null : context.userId()));
    }

    /** 广场顶部的城市筛选：公开打卡涉及的城市与数量。 */
    @GetMapping("/food/cities")
    public Result<List<FoodCityView>> cities() {
        return Result.ok(foodService.cities());
    }

    /** 店铺总览：地图与店铺榜共用，只统计公开打卡。 */
    @GetMapping("/food/spots")
    public Result<List<FoodSpotSummary>> spots(@RequestParam(required = false) String city,
                                               @RequestParam(required = false) String keyword) {
        return Result.ok(foodService.spotOverview(city, keyword));
    }

    /** 某家店的公开打卡流。 */
    @GetMapping("/food/spots/{id}/checkins")
    public Result<List<FoodCheckinView>> spotCheckins(
            @PathVariable String id,
            @RequestAttribute(value = UserContext.ATTRIBUTE, required = false) UserContext context) {
        return Result.ok(foodService.spotCheckins(id, context == null ? null : context.userId()));
    }

    @GetMapping("/food/stats")
    public Result<FoodStatsView> stats(
            @RequestAttribute(value = UserContext.ATTRIBUTE, required = false) UserContext context) {
        return Result.ok(foodService.stats(context == null ? null : context.userId()));
    }

    @GetMapping("/food/checkins/{id}")
    public Result<FoodCheckinView> detail(
            @PathVariable String id,
            @RequestAttribute(value = UserContext.ATTRIBUTE, required = false) UserContext context) {
        return Result.ok(foodService.detail(id, context == null ? null : context.userId()));
    }

    /* ---------- 打卡写入 ---------- */

    @PostMapping("/food/checkins")
    @RequireLogin
    public Result<FoodCheckinView> create(@RequestBody(required = false) FoodCheckinRequest request,
                                          @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(foodService.create(request, context.userId()));
    }

    @PatchMapping("/food/checkins/{id}")
    @RequireLogin
    public Result<FoodCheckinView> update(@PathVariable String id,
                                          @RequestBody(required = false) FoodCheckinRequest request,
                                          @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(foodService.update(id, request, context.userId()));
    }

    @DeleteMapping("/food/checkins/{id}")
    @RequireLogin
    public Result<Void> delete(@PathVariable String id,
                               @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        foodService.delete(id, context.userId());
        return Result.ok();
    }

    @PostMapping("/food/checkins/{id}/like")
    @RequireLogin
    public Result<FoodLikeState> like(@PathVariable String id,
                                      @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(foodService.like(id, context.userId()));
    }

    @DeleteMapping("/food/checkins/{id}/like")
    @RequireLogin
    public Result<FoodLikeState> unlike(@PathVariable String id,
                                        @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(foodService.unlike(id, context.userId()));
    }

    /* ---------- 我的空间 ---------- */

    @GetMapping("/me/food/checkins")
    @RequireLogin
    public Result<FoodPage> mine(@RequestParam(required = false) String verdict,
                                 @RequestParam(defaultValue = "1") int page,
                                 @RequestParam(defaultValue = "12") int size,
                                 @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(foodService.mine(context.userId(), verdict, page, size));
    }

    @GetMapping("/me/food/wants")
    @RequireLogin
    public Result<List<FoodWantView>> wants(@RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(foodService.wants(context.userId()));
    }

    /** 我的打卡相册：把所有图片/视频摊平成一条时间线。 */
    @GetMapping("/me/food/album")
    @RequireLogin
    public Result<FoodAlbumPage> album(@RequestParam(required = false) String type,
                                       @RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "60") int size,
                                       @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        return Result.ok(foodService.album(context.userId(), type, page, size));
    }

    @PostMapping("/me/food/wants")
    @RequireLogin
    public Result<FoodWantView> want(@RequestBody(required = false) FoodWantRequest request,
                                     @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        if (request == null) {
            throw new IllegalArgumentException("请选择要加入的店铺");
        }
        return Result.ok(foodService.want(request.checkinId(), request.spotId(), request.note(), context.userId()));
    }

    @DeleteMapping("/me/food/wants/{id}")
    @RequireLogin
    public Result<Void> removeWant(@PathVariable String id,
                                   @RequestAttribute(UserContext.ATTRIBUTE) UserContext context) {
        foodService.removeWant(id, context.userId());
        return Result.ok();
    }

    /* ---------- 媒体上传 ---------- */

    @PostMapping(value = "/food/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequireLogin
    public Result<UploadView> upload(@RequestParam(value = "file", required = false) MultipartFile file,
                                     @RequestAttribute(UserContext.ATTRIBUTE) UserContext context,
                                     HttpServletRequest servletRequest) {
        String url = mediaService.uploadFoodMedia(file, String.valueOf(context.userId()), ClientIp.of(servletRequest));
        return Result.ok(new UploadView(url));
    }
}
