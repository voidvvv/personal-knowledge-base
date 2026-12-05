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
import com.zhaokx.personalkb.category.domain.CategoryRepository;
import com.zhaokx.personalkb.category.domain.CategoryUpdate;
import com.zhaokx.personalkb.category.domain.CategoryUsage;
import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.api.ErrorCode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * CategoryService 单元测试（Mockito mock 仓储）。覆盖校验、重名、乐观锁与非空删除保护。
 */
class CategoryServiceTest {

    private final CategoryRepository repository = mock(CategoryRepository.class);
    private final CategoryService service = new CategoryService(repository, noOpCleanupPort());

    private static Category storedCategory(String name) {
        return new Category(UUID.randomUUID(), name, null, 0, 0, 0, 0, null, null);
    }

    @Test
    void create_blankName_throwsValidationFailed() {
        assertThatThrownBy(() -> service.create("   ", null))
                .isInstanceOf(ApiException.class)
                .hasMessage("请求参数不合法")
                .extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void create_nameTooLong_throwsValidationFailed() {
        assertThatThrownBy(() -> service.create("名".repeat(51), null))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    void create_descriptionTooLong_throwsValidationFailedWithField() {
        var exception = catchThrowableOfType(ApiException.class, () -> service.create("合法名", "描".repeat(201)));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(exception.getDetails()).hasSize(1);
        assertThat(exception.getDetails().get(0).field()).isEqualTo("description");
    } 

    @Test
    void create_duplicateName_throwsNameDuplicate() {
        when(repository.existsByName("已占用")).thenReturn(true);
        assertThatThrownBy(() -> service.create("已占用", null))
                .isInstanceOf(ApiException.class)
                .hasMessage("知识库名称“已占用”已存在")
                .extracting("errorCode").isEqualTo(ErrorCode.CATEGORY_NAME_DUPLICATE);
    }

    @Test
    void create_trimsNameAndNormalizesBlankDescription() {
        when(repository.existsByName("名称")).thenReturn(false);
        var captor = ArgumentCaptor.forClass(Category.class);
        when(repository.findById(any(UUID.class))).thenReturn(Optional.of(storedCategory("名称")));
        service.create("  名称  ", "   ");
        verify(repository).insert(captor.capture());
        assertThat(captor.getValue().name()).isEqualTo("名称");
        assertThat(captor.getValue().description()).isNull();
    }

    @Test
    void update_versionMismatch_throwsVersionConflict() {
        var existing = storedCategory("现名");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        assertThatThrownBy(() -> service.update(existing.id(), "新名", null, 5))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CATEGORY_VERSION_CONFLICT);
    }

    @Test
    void update_renameToExistingName_throwsNameDuplicate() {
        var existing = storedCategory("现名");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.existsByName("他名")).thenReturn(true);
        assertThatThrownBy(() -> service.update(existing.id(), "他名", null, null))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CATEGORY_NAME_DUPLICATE);
    }

    @Test
    void update_sameName_skipsDuplicateCheck() {
        var existing = storedCategory("现名");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.update(any(CategoryUpdate.class))).thenReturn(true);
        service.update(existing.id(), "现名", "新描述", 0);
        verify(repository, never()).existsByName(anyString());
        verify(repository).update(any(CategoryUpdate.class));
    }

    /** A2：仓储层 UPDATE 条件不满足（并发修改）时服务层映射为 409。 */
    @Test
    void update_repositoryReportsConflict_throwsVersionConflict() {
        var existing = storedCategory("现名");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.update(any(CategoryUpdate.class))).thenReturn(false);
        assertThatThrownBy(() -> service.update(existing.id(), "新名", null, 0))
                .isInstanceOf(ApiException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CATEGORY_VERSION_CONFLICT);
    }

    @Test
    void delete_nonEmptyWithoutForce_throwsNotEmptyWithCounts() {
        var existing = storedCategory("非空库");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.usageOf(existing.id())).thenReturn(new CategoryUsage(2, 1));
        var exception = catchThrowableOfType(ApiException.class, () -> service.delete(existing.id(), false));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CATEGORY_NOT_EMPTY);
        assertThat(exception.getMessage()).contains("2 个文档").contains("1 个会话");
    }

    @Test
    void delete_nonEmptyWithForce_deletes() {
        var existing = storedCategory("非空库");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.usageOf(existing.id())).thenReturn(new CategoryUsage(2, 1));
        service.delete(existing.id(), true);
        verify(repository).deleteById(existing.id());
    }

    @Test
    void delete_empty_deletesDirectly() {
        var existing = storedCategory("空库");
        when(repository.findById(existing.id())).thenReturn(Optional.of(existing));
        when(repository.usageOf(existing.id())).thenReturn(new CategoryUsage(0, 0));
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
            public java.util.List<String> findStorageKeys(java.util.UUID categoryId) {
                return java.util.List.of();
            }

            @Override
            public void deleteFiles(java.util.List<String> storageKeys) {
                // no-op
            }
        };
    }
}
