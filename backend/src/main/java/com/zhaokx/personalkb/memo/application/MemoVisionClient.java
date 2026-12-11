package com.zhaokx.personalkb.memo.application;

import com.zhaokx.personalkb.llm.LlmException;
import com.zhaokx.personalkb.llm.VisionGateway;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/**
 * 17.9.3 单张图片的一次视觉调用：受 MEMO_VISION_TIMEOUT_SECONDS 限制，
 * 超时取消这一次调用并抛异常，由识别服务按「失败重试一次」处理。
 * 适配器自身的 RestClient 读超时是第一道限制，这里是第二道看门狗。
 */
@Component
public class MemoVisionClient {

    private final VisionGateway visionGateway;
    private final ExecutorService callExecutor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("memo-vision-call-", 0).factory());

    public MemoVisionClient(VisionGateway visionGateway) {
        this.visionGateway = visionGateway;
    }

    /** 识别一张图；失败/超时抛 RuntimeException（消息可读、不含图片与密钥）。 */
    public String describe(byte[] image, String mimeType, int timeoutSeconds) {
        Future<String> future = callExecutor.submit(() -> visionGateway.describeImage(image, mimeType));
        try {
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            throw new IllegalStateException("图片识别调用超时（" + timeoutSeconds + " 秒）", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("图片识别调用被中断", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("图片识别调用失败", cause);
        }
    }

    /** 仅用于日志：不落上游原始响应，也不含图片与密钥。 */
    static String describeError(Throwable error) {
        if (error == null) {
            return "unknown";
        }
        String message = error.getMessage();
        if (message == null) {
            return error.getClass().getSimpleName();
        }
        return message.length() <= 200 ? message : message.substring(0, 200);
    }

    /** 是否属于鉴权/配置类错误（这类失败不自动再重试，直接记失败原因）。 */
    static boolean isConfigError(Throwable error) {
        return error instanceof LlmException llm && llm.getErrorCode() == com.zhaokx.personalkb.common.api.ErrorCode.LLM_CONFIG_ERROR;
    }

    @PreDestroy
    void shutdown() {
        callExecutor.shutdownNow();
    }
}
