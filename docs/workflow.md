# 随访设计与复现

## 状态和数据

```mermaid
stateDiagram-v2
    [*] --> SCHEDULED: 医生创建
    SCHEDULED --> SUBMITTED: 患者提交
    SUBMITTED --> COMPLETED: 医生复核
```

- `workbench_user` 保存演示身份，`care_assignment` 保存医生与患者的分配。复合外键让每项随访关联一个真实存在的分配关系。
- `follow_up` 保存计划日期、状态、两条操作记录以及版本号。`follow_up_audit` 保存每次状态变化的动作、操作者和时间。
- 主事务会更新状态和当前版本，再追加事件。数据库检查状态和记录字段是否一致，日志的唯一约束阻止同一步生成两条事件。
- 医生和患者列表各有一条以所属 ID 开头的复合索引。管理员的全量查看用于小规模演示。

## HTTP 接口

本地演示用 HTTP Basic 身份验证。应用页面将身份附在请求头中。使用浏览器切换演示角色即可复现所有接口。

| 方法和路径 | 调用者 | 用途 |
| --- | --- | --- |
| `GET /api/me` | 所有已登录角色 | 确认当前账户、姓名和角色 |
| `GET /api/patients` | 医生 | 查看分配到自己的患者 |
| `GET /api/follow-ups` | 所有已登录角色 | 按身份获取任务 |
| `GET /api/follow-ups/{id}` | 可访问任务的角色 | 打开详情和操作时间线 |
| `POST /api/follow-ups` | 医生 | 提交 `patientId`、`topic`、`dueDate` |
| `POST /api/follow-ups/{id}/submit` | 该任务的患者 | 提交 `note` 和客户端看到的 `version` |
| `POST /api/follow-ups/{id}/complete` | 该任务的医生 | 提交复核 `note` 和 `version` |

输入失败、角色不允许、记录不可访问和写入冲突分别通过 HTTP 400、403、404 和 409 返回。每次写入都会核对旧状态与版本号。

## 排查一次重复提交

1. 用医生账号新建随访。从患者账号的详情响应读出 `id` 与 `version`。
2. 用同一个旧版本在患者账号下提交两次。第一次改变状态，第二次收到 409。
3. 刷新同一条任务，检查状态为待复核、版本只加 1、时间线只多一次提交。
4. 切到另一个患者重开原任务，验证该患者读不到不属于自己的记录。切到管理员，验证能查看事件而无法改变状态。
5. 用命令 `docker compose logs api` 查看服务日志，再运行仓库的 HTTP 验证脚本一次。核对状态、版本与事件三项结果。

如果操作时间与实际时间相差八小时，检查 JDBC 的 `connectionTimeZone` 和 `forceConnectionTimeZoneToSession`。本项目让驱动和 MySQL 会话都使用 UTC，浏览器按本地时区显示。验证脚本会将每条事件与当前 UTC 时间比较。

## 查看查询计划

用 `docker compose exec db mysql -u followup -p followup` 连接本地演示数据库，按提示输入 `followup-local-db`。选取一个实际医生 ID 后，查看查询计划。

```sql
SELECT id, username FROM workbench_user WHERE role = 'DOCTOR';

EXPLAIN
SELECT id, due_date, topic, status
FROM follow_up
WHERE doctor_id = 3
ORDER BY due_date, id;
```

把示例中的 `3` 换成第一条查询返回的医生 ID。依次看 `possible_keys`、`key` 和估算行数。演示表的行数很少，优化器可以选择扫描整表。增大测试数据量后再比较计划，记录执行计划和数据量。

## 自己动手练习

| 练习 | 做到什么算完成 |
| --- | --- |
| 顺着请求读代码 | 从 Vue 的按钮讲到 Spring 控制器、事务方法和 SQL，并通过 Network 找到一次实际请求。 |
| 自己重现 409 | 用相同版本做两次提交，能解释为什么冲突与同一人的网络重试都会发生，以及页面为什么要刷新。 |
| 对照 MySQL 索引 | 用 `EXPLAIN` 检查按医生查任务的 SQL。比较排序和索引列顺序，记录优化前提，区分演示行数与生产数据。 |
| 加一个可验收功能 | 在本地分支为医生列表加一个「计划日期区间」筛选，包含反向区间的 400 测试，并写一次自己的提交说明。 |

相关文档。[Vue 快速开始](https://vuejs.org/guide/quick-start.html) · [Spring Boot 参考文档](https://docs.spring.io/spring-boot/) · [MySQL InnoDB 事务](https://dev.mysql.com/doc/refman/8.4/en/innodb-transaction-model.html)
