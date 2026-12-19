# PKB-172 独立复审及合并处置

基线 77efc177755d6e7edbb32535844b366dbeb65c04，远端 main 与本地一致。先审 v1.0、代码与测试，再读 #173。以下为静态判断，未接触业务库。Java 路径相对 backend/src/main/java/com/zhaokx/personalkb，SQL 位于 backend/src/main/resources/db/migration。

## 第一轮独立清单

|严重性|定位|影响及处置|验收|
|---|---|---|---|
|P0|V1:87、V14:12、document/application/DocumentProcessingService:209,374|旧唯一键不容同序号多代，整文删块会丢历史。另建候选及历史表，锁内归档再换当前，空块拒绝发布|T06、T07、T14|
|P0|V20:156–235、DocumentLifecycleService:47–104|移库也清版本，删库另走清理路径，旧对象列表不含历史。统一影响确认和清理队列，移库保留隔离记录|T11、T13|
|P0|V20:182–200|重复块 LIMIT 1 猜测，原地更新抹去来源。存原证据快照，唯一定位并复核引句，歧义阻断|T09–11|
|P0|document/infrastructure/JdbcChunkRepository:81,100,363,394，mcp/src/retrieval.ts:87，mcp/src/wiki.ts:69|现有部分路径已筛代，按 ID、列表、独立 SQL 仍须统一检查，候选不可进入当前块表|T08|
|P0|chat/infrastructure/JdbcChatCitationRepository:34–85|仅备忘删除检查，快照正文可泄露，旧引用不可推断为 V1。写读双检查并对迟到写入脱敏|T12–13|
|P0|DocumentUploadService:56–65,107–145、DocumentController:68–89|整批事务、读失败行与成功行分开收集，重放和并发可能重复入库。稳定原序、库级串行判重、逐项请求账本，提交后可补投|T01–05、T07|
|P1|DocumentApiIntegrationTest:188，frontend/src/features/document/components/UploadModal.tsx:96|旧测试要求重复生成两条，UI 只分成功和失败。保留显式副本双 READY 场景，补默认去重和移动端选择测试|T01、T03、T05|

## 第二轮合并处置

核实 DocumentController:90–93 已按原序插回读失败，第一轮关于顺序的风险限于改造时保持行为和原始位置限额。V14 只加普通索引。StorageProperties:13、S3FileStorage:32 证实 S3 兼容实现存在，不推断线上配置。以下六项来自 #173 e2282，均采纳入设计，实施状态以验收记录为准。

|意见|核对及处置|验收|
|---|---|---|
|① 幂等与独立|上传无意图参数。独立请求新键，重放同键同指纹，不复用失效权限|T01、03、07|
|② 回退缺口|原稿第六节依赖 P1。P0-B 必须能受控恢复，P1 才开放自助|T14|
|③ 历史权限|引用持久化只特殊处理备忘，补撤权屏障、流中断与历史脱敏|T12、13|
|④ 重建与回滚|V20 触发器仅知代，新增绑定和审核门禁，禁止复活旧页|T09、11、14|
|⑤ 检索判据|MCP 有独立 SQL。用来源元组验证，保留副本作阳性对照|T08|
|⑥ 混部与补偿|上传回滚回调只尽力清除。统一写入口、任务租约、对象账本与故障注入|T06、07、15|
