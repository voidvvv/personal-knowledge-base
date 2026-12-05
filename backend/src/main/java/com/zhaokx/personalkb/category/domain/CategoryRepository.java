package com.zhaokx.personalkb.category.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 知识库类型仓储。实现放 infrastructure（JdbcClient），事务由 application 层持有。
 * searchPattern 为 null 表示不过滤。
 */
public interface CategoryRepository {

    void insert(Category category);

    Optional<Category> findById(UUID id);

    boolean existsByName(String name);

    List<Category> findPage(String searchPattern, int offset, int limit);

    long countBySearchPattern(String searchPattern);

    /**
     * A2 乐观锁更新：UPDATE 带 WHERE version = :expectedVersion，影响行数为 0
     * 表示已被并发修改或不存在，返回 false（服务层映射为 409）。
     */
    boolean update(CategoryUpdate update);

    void deleteById(UUID id);

    CategoryUsage usageOf(UUID id);
}
