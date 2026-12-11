package com.zhaokx.personalkb.memo.api;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ApiResponse;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.web.RequestIdFilter;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 20.5 备忘图片的三个接口：追加（一次可多张）、删除（连文件尽力删）、读取（字节与 Content-Type）。
 * 路径里的图片编号就是 kb_memo_image 的主键；给一个不属于这条备忘的图片编号返回 404。
 * 这组接口落在默认限流桶（17.4 通用约定，RateLimitBucket.classify 的 DEFAULT）。
 */
@RestController
@RequestMapping("/api/v1/memos/{id}/images")
public class MemoImageController {

    private final MemoImageService memoImageService;
    private final MemoResponseAssembler responseAssembler;

    public MemoImageController(MemoImageService memoImageService, MemoResponseAssembler responseAssembler) {
        this.memoImageService = memoImageService;
        this.responseAssembler = responseAssembler;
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
                .contentType(image.mimeType() == null ? MediaType.APPLICATION_OCTET_STREAM
                        : MediaType.parseMediaType(image.mimeType()))
                .body(image.content());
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
