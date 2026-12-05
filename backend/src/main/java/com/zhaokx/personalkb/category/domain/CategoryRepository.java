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

    void update(CategoryUpdate update);

    void deleteById(UUID id);

    CategoryUsage usageOf(UUID id);
}
