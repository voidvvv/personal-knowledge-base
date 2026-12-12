package com.zhaokx.personalkb.document.infrastructure;

import com.zhaokx.personalkb.common.config.StorageProperties;
import com.zhaokx.personalkb.document.domain.DocumentParserRegistry;
import com.zhaokx.personalkb.document.domain.FileStorage;
import com.zhaokx.personalkb.document.infrastructure.parser.TypedDocumentParserRegistry;
import com.zhaokx.personalkb.document.infrastructure.storage.LocalFileStorage;
import com.zhaokx.personalkb.document.infrastructure.storage.S3FileStorage;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * document 模块的 Bean 装配：文件存储、解析器注册表、巡检调度开关。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class DocumentModuleConfiguration {

    @Bean
    public FileStorage fileStorage(StorageProperties storage) {
        if (storage.isS3()) {
            return new S3FileStorage(storage.s3());
        }
        return new LocalFileStorage(Path.of(storage.localDir()).toAbsolutePath().normalize());
    }

    @Bean
    public DocumentParserRegistry documentParserRegistry() {
        return new TypedDocumentParserRegistry();
    }

    @Bean
    public com.zhaokx.personalkb.document.application.DocumentProcessingService.ProcessingSettings
            processingSettings(com.zhaokx.personalkb.common.config.ChunkProperties chunk,
                    com.zhaokx.personalkb.common.config.IngestProperties ingest,
                    com.zhaokx.personalkb.common.config.ZhipuProperties zhipu) {
        return new com.zhaokx.personalkb.document.application.DocumentProcessingService.ProcessingSettings(
                chunk, ingest, zhipu);
    }

    @Bean
    public com.zhaokx.personalkb.document.application.DocumentProcessingService.ProcessingEvents processingEvents(
            org.springframework.transaction.support.TransactionTemplate transactionTemplate,
            org.springframework.context.ApplicationEventPublisher eventPublisher) {
        return new com.zhaokx.personalkb.document.application.DocumentProcessingService.ProcessingEvents(
                transactionTemplate, eventPublisher);
    }

    @Bean
    public com.zhaokx.personalkb.document.application.DocumentProcessingService.ContentStores contentStores(
            com.zhaokx.personalkb.document.domain.WebPageContentStore webPageContentStore,
            com.zhaokx.personalkb.document.domain.MemoContentReader memoContentReader) {
        return new com.zhaokx.personalkb.document.application.DocumentProcessingService.ContentStores(
                webPageContentStore, memoContentReader);
    }
}
