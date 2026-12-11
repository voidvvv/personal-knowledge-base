package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
import com.zhaokx.personalkb.memo.application.MemoImageRecognitionService;
import com.zhaokx.personalkb.memo.application.MemoImageService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 20.5 / 17.9 备忘图片接口：追加（一次可多张）、删除（连文件尽力删）、读取（字节与 Content-Type）、
 * 修改一张图的识别文字、引用缩略图。路径里的图片编号就是 kb_memo_image 的主键；
 * 给一个不属于这条备忘的图片编号返回 404（缩略图同口径，删后不泄露）。
 * 这组接口落在默认限流桶（17.4 通用约定，RateLimitBucket.classify 的 DEFAULT）。
 */
@RestController
@RequestMapping("/api/v1/memos/{id}/images")
public class MemoImageController {

    /** 图片响应允许手机端短缓存（20.5）；正文与列表仍由 SecurityHeaderFilter 统一 no-store。 */
    private static final String IMAGE_CACHE_CONTROL = "private, max-age=3600";

    private final MemoImageService memoImageService;
    private final MemoImageRecognitionService recognitionService;
    private final MemoResponseAssembler responseAssembler;

    public MemoImageController(MemoImageService memoImageService,
            MemoImageRecognitionService recognitionService,
            MemoResponseAssembler responseAssembler) {
        this.memoImageService = memoImageService;
        this.recognitionService = recognitionService;
        this.responseAssembler = responseAssembler;
    }

    /**
     * 引用缩略图的最小发现接口：只列现存备忘的图片编号/顺序/类型/字节数，
     * 不返回存储键或字节；备忘已删/不存在返回 404。前端只对 citation 里
     * documentExists != false 的 MEMO id 懒加载。
     */
    @GetMapping
    public ApiResponse<List<MemoImageSummaryResponse>> list(@PathVariable UUID id,
            HttpServletRequest request) {
        List<MemoImageSummaryResponse> images = memoImageService.listImages(id).stream()
                .map(MemoImageSummaryResponse::from)
                .toList();
        return ApiResponse.ok(images, requestId(request));
    }

    /** 20.5 追加图片：multipart/form-data，可重复的文件部件 images，一次可追加多张；返回追加后的备忘对象。 */
    @PostMapping
    public ResponseEntity<ApiResponse<MemoResponse>> append(
            @PathVariable UUID id,
            @RequestParam(name = "images") List<MultipartFile> images,
            HttpServletRequest request) {
        List<MemoImageService.NewMemoImage> parts = toNewImages(images);
        var view = memoImageService.appendImages(id, parts);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(responseAssembler.toResponse(view), requestId(request)));
    }

    /** 20.5 删除一张图片：连文件一起删（尽力删除）；返回删除后的备忘对象。 */
    @DeleteMapping("/{imageId}")
    public ApiResponse<MemoResponse> remove(@PathVariable UUID id, @PathVariable UUID imageId,
            HttpServletRequest request) {
        var view = memoImageService.removeImage(id, imageId);
        return ApiResponse.ok(responseAssembler.toResponse(view), requestId(request));
    }

    /** 20.5 读取图片：返回字节与 Content-Type（按库里存的 mime_type）。 */
    @GetMapping("/{imageId}")
    public ResponseEntity<byte[]> read(@PathVariable UUID id, @PathVariable UUID imageId) {
        MemoImageService.ReadImage image = memoImageService.readImage(id, imageId);
        return ResponseEntity.ok()
                .header("X-Content-Type-Options", "nosniff")
                .header("Cache-Control", IMAGE_CACHE_CONTROL)
                .contentType(contentType(image))
                .body(image.content());
    }

    /**
     * FR-N6 引用缩略图：最小权限——只认「属于这条备忘、行还在、文件可读」的图片。
     * 已删除/不可读统一 404，短缓存私有，不把原始字节或存储键暴露给引用面板。
     */
    @GetMapping("/{imageId}/thumbnail")
    public ResponseEntity<byte[]> thumbnail(@PathVariable UUID id, @PathVariable UUID imageId) {
        MemoImageService.ReadImage image = memoImageService.readThumbnail(id, imageId);
        return ResponseEntity.ok()
                .header("X-Content-Type-Options", "nosniff")
                .header("Cache-Control", IMAGE_CACHE_CONTROL)
                .contentType(contentType(image))
                .body(image.content());
    }

    /** 17.9.3 改一张图的识别文字：标已识改、清失败原因、整条重新向量化（不动 version）。 */
    @PutMapping("/{imageId}/text")
    public ApiResponse<MemoResponse> updateText(@PathVariable UUID id, @PathVariable UUID imageId,
            @RequestBody MemoImageTextRequest body, HttpServletRequest request) {
        var view = recognitionService.updateText(id, imageId, body.text());
        return ApiResponse.ok(responseAssembler.toResponse(view), requestId(request));
    }

    private static MediaType contentType(MemoImageService.ReadImage image) {
        return image.mimeType() == null ? MediaType.APPLICATION_OCTET_STREAM
                : MediaType.parseMediaType(image.mimeType());
    }

    /** 20.5：multipart 的 images 部件 → 字节；部件读取失败按请求格式错误（400）返回。 */
    private static List<MemoImageService.NewMemoImage> toNewImages(List<MultipartFile> images) {
        return images.stream()
                .map(file -> {
                    try {
                        return new MemoImageService.NewMemoImage(file.getBytes());
                    } catch (IOException ex) {
                        throw new ApiException(ErrorCode.BAD_REQUEST, "图片文件读取失败，请重试");
                    }
                })
                .toList();
    }

    private static String requestId(HttpServletRequest request) {
        return String.valueOf(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE));
    }
}
