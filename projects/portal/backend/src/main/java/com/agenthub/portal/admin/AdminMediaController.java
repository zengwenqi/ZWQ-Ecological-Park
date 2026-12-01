package com.agenthub.portal.admin;

import com.agenthub.portal.common.api.Result;
import com.agenthub.portal.media.MediaAsset;
import com.agenthub.portal.media.MediaMetadataStore;
import com.agenthub.portal.media.MediaUsageService;
import com.agenthub.portal.media.PortalMediaService;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 后台媒体库：分页筛选、元数据编辑、替换文件、回收站与集合。
 */
@RestController
@RequestMapping("/portal/v1/admin/media")
public class AdminMediaController {

    private final PortalMediaService mediaService;

    public AdminMediaController(PortalMediaService mediaService) {
        this.mediaService = mediaService;
    }

    @GetMapping
    public Result<PortalMediaService.MediaPage> list(
            @RequestParam(value = "status", required = false, defaultValue = "active") String status,
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "collection", required = false) String collection,
            @RequestParam(value = "q", required = false) String query,
            @RequestParam(value = "page", required = false, defaultValue = "1") int page,
            @RequestParam(value = "size", required = false, defaultValue = "40") int size) {
        return Result.ok(mediaService.page(status, kind, collection, query, page, size));
    }

    @GetMapping("/collections")
    public Result<List<MediaMetadataStore.Collection>> collections() {
        return Result.ok(mediaService.collections());
    }

    @PostMapping("/collections")
    public Result<MediaMetadataStore.Collection> createCollection(@RequestBody Map<String, String> body) {
        return Result.ok(mediaService.createCollection(body.get("name")));
    }

    @PutMapping("/collections/{id}")
    public Result<MediaMetadataStore.Collection> renameCollection(@PathVariable("id") String id,
                                                                  @RequestBody Map<String, String> body) {
        return Result.ok(mediaService.renameCollection(id, body.get("name")));
    }

    @DeleteMapping("/collections/{id}")
    public Result<Boolean> deleteCollection(@PathVariable("id") String id) {
        mediaService.deleteCollection(id);
        return Result.ok(true);
    }

    @GetMapping("/{id}")
    public Result<MediaAsset> detail(@PathVariable("id") String id) {
        return Result.ok(mediaService.get(id));
    }

    @GetMapping("/{id}/usage")
    public Result<List<MediaUsageService.Usage>> usage(@PathVariable("id") String id) {
        return Result.ok(mediaService.usage(id));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<MediaAsset> upload(@RequestParam(value = "file", required = false) MultipartFile file,
                                     @RequestParam(value = "collection", required = false) String collection) {
        return Result.ok(mediaService.upload(file, collection));
    }

    /** 分片上传：初始化会话，返回分片大小与数量 */
    @PostMapping("/upload/init")
    public Result<PortalMediaService.ChunkInit> initChunkedUpload(@RequestBody ChunkInitRequest request) {
        return Result.ok(mediaService.initChunkedUpload(request.filename(), request.contentType(),
                request.size() == null ? 0 : request.size(), request.collectionId()));
    }

    @PutMapping(value = "/upload/{uploadId}/chunk", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<Boolean> uploadChunk(@PathVariable("uploadId") String uploadId,
                                       @RequestParam("index") int index,
                                       @RequestParam(value = "file", required = false) MultipartFile file) {
        mediaService.saveChunk(uploadId, index, file);
        return Result.ok(true);
    }

    @PostMapping("/upload/{uploadId}/complete")
    public Result<MediaAsset> completeChunkedUpload(@PathVariable("uploadId") String uploadId) {
        return Result.ok(mediaService.completeChunkedUpload(uploadId));
    }

    @DeleteMapping("/upload/{uploadId}")
    public Result<Boolean> abortChunkedUpload(@PathVariable("uploadId") String uploadId) {
        mediaService.abortChunkedUpload(uploadId);
        return Result.ok(true);
    }

    public record ChunkInitRequest(String filename, String contentType, Long size, String collectionId) {
    }

    @PutMapping(value = "/{id}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<MediaAsset> replace(@PathVariable("id") String id,
                                      @RequestParam(value = "file", required = false) MultipartFile file) {
        return Result.ok(mediaService.replace(id, file));
    }

    @PatchMapping("/{id}")
    public Result<MediaAsset> update(@PathVariable("id") String id,
                                     @RequestBody PortalMediaService.MetaPatch patch) {
        return Result.ok(mediaService.update(id, patch));
    }

    @DeleteMapping("/{id}")
    public Result<Boolean> trash(@PathVariable("id") String id,
                                 @RequestParam(value = "force", required = false, defaultValue = "false") boolean force) {
        mediaService.trash(id, force);
        return Result.ok(true);
    }

    @PostMapping("/{id}/restore")
    public Result<Boolean> restore(@PathVariable("id") String id) {
        mediaService.restore(id);
        return Result.ok(true);
    }

    @DeleteMapping("/{id}/purge")
    public Result<Boolean> purge(@PathVariable("id") String id) {
        mediaService.purge(id);
        return Result.ok(true);
    }

    /** 清空回收站 */
    @DeleteMapping("/trash")
    public Result<PortalMediaService.TrashCleanup> emptyTrash() {
        return Result.ok(mediaService.emptyTrash());
    }
}
