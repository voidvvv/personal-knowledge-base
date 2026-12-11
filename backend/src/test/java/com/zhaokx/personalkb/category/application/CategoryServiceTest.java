package com.zhaokx.personalkb.category.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhaokx.personalkb.category.domain.Category;
import com.zhaokx.personalkb.category.domain.CategoryEmbeddingRepository;
import com.zhaokx.personalkb.category.domain.CategoryRepository;
import com.zhaokx.personalkb.category.domain.CategoryUpdate;
import com.zhaokx.personalkb.category.domain.CategoryUsage;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.llm.EmbeddingBatch;
import com.zhaokx.personalkb.llm.EmbeddingGateway;
import com.zhaokx.personalkb.llm.LlmException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * CategoryService 单元测试（Mockito mock 仓储与网关）。覆盖校验（含 16.10 描述必填）、
 * 重名、乐观锁、非空删除保护与描述向量写行/删行语义。
 */
class CategoryServiceTest {

    private final CategoryRepository repository = mock(CategoryRepository.class);
    private final CategoryEmbeddingRepository embeddingRepository = mock(CategoryEmbeddingRepository.class);
    private final EmbeddingGateway gateway = mock(EmbeddingGateway.class);
    private final CategoryService service =
            new CategoryService(repository, noOpCleanupPort(), gateway, embeddingRepository);

    private static Category storedCategory(String name, String description) {
        return new Category(UUID.randomUUID(), name, description, 0, 0, 0, 0, 0,
                Instant.now(), Instant.now());
    }

    private static EmbeddingBatch stubBatch() {
        return new EmbeddingBatch(List.of(new double[] {0.1, 0.2}), "stub-model", 2);
    }

    @Test
    void create_blankName_throwsValidationFailed() {
        assertThatThrownBy(() -> service.create("   ", "描述"))
                .isInstanceOf(ApiException.class)
                .hasMessage("请求参数不合法")
                .extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void create_nameTooLong_throwsValidationFailed() {
        assertThatThrownBy(() -> service.create("名".repeat(51), "描述"))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    /** 16.10: description required; blank fails with field=description in details. */
    @Test
    void create_blankDescription_throwsValidationFailedWithField() {
        var exception = catchThrowableOfType(ApiException.class, () -> service.create("合法名", "   "));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(exception.getDetails()).hasSize(1);
        assertThat(exception.getDetails().get(0).field()).isEqualTo("description");
    }

    @Test
    void update_blankDescription_throwsValidationFailedWithField() {
        var existing = storedCategory("现名", "旧描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        var exception = catchThrowableOfType(ApiException.class,
                () -> service.update(existing.id(), "新名", "  ", 0));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(exception.getDetails()).hasSize(1);
        assertThat(exception.getDetails().get(0).field()).isEqualTo("description");
    }

    @Test
    void create_descriptionTooLong_throwsValidationFailedWithField() {
        var exception = catchThrowableOfType(ApiException.class, () -> service.create("合法名", "描".repeat(201)));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(exception.getDetails()).hasSize(1);
        assertThat(exception.getDetails().get(0).field()).isEqualTo("description");
    }

    @Test
    void create_duplicateName_throwsNameDuplicate_andNoEmbed() {
        when(repository.existsByName("已占用")).thenReturn(true);
        assertThatThrownBy(() -> service.create("已占用", "描述"))
                .isInstanceOf(ApiException.class)
                .hasMessage("知识库名称“已占用”已存在")
                .extracting("errorCode").isEqualTo(ErrorCode.CATEGORY_NAME_DUPLICATE);
        verify(gateway, never()).embed(any());
        verify(embeddingRepository, never()).upsert(any(), any(), anyString());
    }

    /** 16.10 + M1 评审 B：名称与描述都裁剪首尾空白；入库与向量化都用裁剪后的文本。 */
    @Test
    void create_trimsNameAndDescription_storesAndEmbedsTrimmed() {
        when(repository.existsByName("名称")).thenReturn(false);
        when(gateway.embed(List.of("描述"))).thenReturn(stubBatch());
        when(repository.findById(any(UUID.class))).thenReturn(Optional.of(storedCategory("名称", "描述")));
        var captor = ArgumentCaptor.forClass(Category.class);
        service.create("  名称  ", "  描述  ");
        verify(repository).insert(captor.capture());
        assertThat(captor.getValue().name()).isEqualTo("名称");
        assertThat(captor.getValue().description()).isEqualTo("描述");
        verify(gateway).embed(List.of("描述"));
    }

    /** M1 评审 B：长度上限按裁剪后长度计——裁剪后 200 字的描述通过校验，入库与向量化用裁剪后文本。 */
    @Test
    void create_paddedDescription_200AfterTrim_passesAndStoresTrimmed() {
        var trimmed = "描".repeat(200);
        when(repository.existsByName("名称")).thenReturn(false);
        when(gateway.embed(List.of(trimmed))).thenReturn(stubBatch());
        when(repository.findById(any(UUID.class))).thenReturn(Optional.of(storedCategory("名称", trimmed)));
        var captor = ArgumentCaptor.forClass(Category.class);
        service.create("名称", "  " + trimmed + "  ");
        verify(repository).insert(captor.capture());
        assertThat(captor.getValue().description()).isEqualTo(trimmed);
        verify(gateway).embed(List.of(trimmed));
    }

    /** 16.10: after create, description embedding row is written via the gateway output. */
    @Test
    void create_success_upsertsDescriptionEmbedding() {
        when(repository.existsByName("名称")).thenReturn(false);
        when(gateway.embed(List.of("描述"))).thenReturn(stubBatch());
        when(repository.findById(any(UUID.class))).thenReturn(Optional.of(storedCategory("名称", "描述")));
        var captor = ArgumentCaptor.forClass(Category.class);
        service.create("名称", "描述");
        verify(repository).insert(captor.capture());
        verify(gateway).embed(List.of("描述"));
        verify(embeddingRepository).upsert(captor.getValue().id(), new double[] {0.1, 0.2}, "stub-model");
    }

    /** 16.10: embed failure on create does not roll back creation, only warns. */
    @Test
    void create_embedFails_categoryStillCreated_noRowWrite() {
        when(repository.existsByName("名称")).thenReturn(false);
        when(gateway.embed(any())).thenThrow(new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, "模拟失败"));
        when(repository.findById(any(UUID.class))).thenReturn(Optional.of(storedCategory("名称", "描述")));
        service.create("名称", "描述");
        verify(repository).insert(any(Category.class));
        verify(embeddingRepository, never()).upsert(any(), any(), anyString());
        verify(embeddingRepository, never()).deleteByCategoryId(any());
    }

    /** 16.10: embed failure on update deletes the stale vector row (invariant kept). */
    @Test
    void update_embedFails_deletesOldVectorRow() {
        var existing = storedCategory("现名", "旧描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.update(any(CategoryUpdate.class))).thenReturn(true);
        when(gateway.embed(any())).thenThrow(new LlmException(ErrorCode.EMBEDDING_UPSTREAM_ERROR, "模拟失败"));
        service.update(existing.id(), "现名", "新描述", 0);
        verify(repository).update(any(CategoryUpdate.class));
        verify(embeddingRepository).deleteByCategoryId(existing.id());
        verify(embeddingRepository, never()).upsert(any(), any(), anyString());
    }

    /** 16.10: update writes the new description vector after the optimistic-lock update. */
    @Test
    void update_success_upsertsNewVector() {
        var existing = storedCategory("现名", "旧描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.update(any(CategoryUpdate.class))).thenReturn(true);
        when(gateway.embed(List.of("新描述"))).thenReturn(stubBatch());
        service.update(existing.id(), "现名", "新描述", 0);
        verify(gateway).embed(List.of("新描述"));
        verify(embeddingRepository).upsert(existing.id(), new double[] {0.1, 0.2}, "stub-model");
    }

    @Test
    void update_versionMismatch_throwsVersionConflict() {
        var existing = storedCategory("现名", "旧描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.update(existing.id(), "新名", "新描述", 5))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CATEGORY_VERSION_CONFLICT);
    }

    @Test
    void update_renameToExistingName_throwsNameDuplicate() {
        var existing = storedCategory("现名", "旧描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.existsByName("他名")).thenReturn(true);
        assertThatThrownBy(() -> service.update(existing.id(), "他名", "新描述", null))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CATEGORY_NAME_DUPLICATE);
    }

    @Test
    void update_sameName_skipsDuplicateCheck() {
        var existing = storedCategory("现名", "旧描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.update(any(CategoryUpdate.class))).thenReturn(true);
        when(gateway.embed(List.of("新描述"))).thenReturn(stubBatch());
        service.update(existing.id(), "现名", "新描述", 0);
        verify(repository, never()).existsByName(anyString());
        verify(repository).update(any(CategoryUpdate.class));
    }

    /** A2: repository UPDATE affected 0 rows (concurrent modification) -> service maps to 409. */
    @Test
    void update_repositoryReportsConflict_throwsVersionConflict() {
        var existing = storedCategory("现名", "旧描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.update(any(CategoryUpdate.class))).thenReturn(false);
        assertThatThrownBy(() -> service.update(existing.id(), "新名", "新描述", 0))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CATEGORY_VERSION_CONFLICT);
    }

    @Test
    void delete_nonEmptyWithoutForce_throwsNotEmptyWithCounts() {
        var existing = storedCategory("非空库", "描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.usageOf(existing.id())).thenReturn(new CategoryUsage(2, 3, 1));
        var exception = catchThrowableOfType(ApiException.class, () -> service.delete(existing.id(), false));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CATEGORY_NOT_EMPTY);
        assertThat(exception.getMessage()).contains("2 个文档").contains("3 条备忘").contains("1 个会话");
    }

    @Test
    void delete_nonEmptyWithForce_deletes() {
        var existing = storedCategory("非空库", "描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.usageOf(existing.id())).thenReturn(new CategoryUsage(2, 0, 1));
        service.delete(existing.id(), true);
        verify(repository).deleteById(existing.id());
    }

    @Test
    void delete_empty_deletesDirectly() {
        var existing = storedCategory("空库", "描述");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.usageOf(existing.id())).thenReturn(new CategoryUsage(0, 0, 0));
        service.delete(existing.id(), false);
        verify(repository).deleteById(existing.id());
    }

    @Test
    void list_escapesKeywordIntoWildcardPattern() {
        var captor = ArgumentCaptor.forClass(String.class);
        when(repository.findPage(captor.capture(), anyInt(), anyInt())).thenReturn(List.of());
        when(repository.countBySearchPattern(captor.capture())).thenReturn(0L);
        service.list(1, 20, "50%");
        var values = captor.getAllValues();
        var bs = String.valueOf((char) 92);
        assertThat(values.get(0)).isEqualTo("%50" + bs + "%%");
        assertThat(values.get(1)).isEqualTo("%50" + bs + "%%");
    }

    @Test
    void list_blankKeyword_passesNullPattern() {
        when(repository.findPage(null, 0, 20)).thenReturn(List.of());
        when(repository.countBySearchPattern(null)).thenReturn(0L);
        service.list(1, 20, "   ");
        verify(repository).findPage(null, 0, 20);
    }

    /** 单测里的空清理端口：不应被调用（force 分支有专门用例时会显式 verify）。 */
    private static com.zhaokx.personalkb.document.application.CategoryDocumentCleanupPort noOpCleanupPort() {
        return new com.zhaokx.personalkb.document.application.CategoryDocumentCleanupPort() {
            @Override
            public void lockCategory(java.util.UUID categoryId) {
            }

            @Override
            public java.util.List<String> prepareCategoryDeletion(java.util.UUID categoryId) {
                return java.util.List.of();
            }

            @Override
            public void deleteFiles(java.util.List<String> storageKeys) {
                // no-op
            }
        };
    }
}
