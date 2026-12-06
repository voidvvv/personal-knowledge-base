package com.zhaokx.personalkb.category.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 16.10 描述向量仓储：向量行的写、删与回填目标查询。
 * 实现放 infrastructure（JdbcClient + PGvector），事务由 application 层持有。
 */
public interface CategoryEmbeddingRepository {

    /** upsert 语义：存在则更新向量/模型/updated_at，不存在则插入。 */
    void upsert(UUID categoryId, double[] embedding, String model);

    /** 删该库的向量行（16.10：修改描述但 embed 失败时删旧行，保持不变式）。 */
    void deleteByCategoryId(UUID categoryId);

    /** 16.10 回填查询：描述非空且（无行 或 行的 updated_at 早于 kb_category.updated_at）。 */
    List<CategoryEmbeddingBackfillTarget> findBackfillTargets();

    /** 读该库的向量行（回填条件自查与测试用）。 */
    Optional<CategoryEmbedding> findByCategoryId(UUID categoryId);
}
