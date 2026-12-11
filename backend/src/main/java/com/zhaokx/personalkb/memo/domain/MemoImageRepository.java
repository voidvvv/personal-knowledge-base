package com.zhaokx.personalkb.memo.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 备忘图片仓储（20.5 kb_memo_image）。实现放 infrastructure（JdbcClient），
 * 事务由 application 层持有（12.2）。按备忘编号的作用域读写：路径里给一个
 * 不属于这条备忘的图片编号，查不到就 404。
 */
public interface MemoImageRepository {

    void insert(MemoImage image);

    /** 一条备忘的全部图片，按 seq 升序（20.5：seq 从 1 起）。 */
    List<MemoImage> findByDocumentId(UUID documentId);

    /** 多条备忘的图片（列表页批量装配，按 document_id、seq 排序）。 */
    List<MemoImage> findByDocumentIds(Collection<UUID> documentIds);

    /** 作用域查找：图片编号必须属于这条备忘，否则 empty（接口层转 404）。 */
    Optional<MemoImage> findByImageId(UUID documentId, UUID imageId);

    /** 一条备忘当前的图片张数（追加时按"已有 + 这次"一起算上限，20.5）。 */
    int countByDocumentId(UUID documentId);

    /** 删除一行（连文件一起删的文件删除由应用层在提交后尽力而为）。返回 false 表示行不存在。 */
    boolean deleteById(UUID documentId, UUID imageId);
}
