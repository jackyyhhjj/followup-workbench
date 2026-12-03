# 慢病随访工作台

一个用合成数据演示的随访管理模块。医生安排随访，患者补交记录，医生复核完成，管理员查看每一步的操作时间与人员。项目包含 Vue 页面、Java REST API、MySQL 迁移、Docker Compose 和可重复运行的验收脚本。

![管理员查看随访状态、患者反馈和操作时间线](docs/workbench.png)

## 运行

安装 Docker 和 Docker Compose 后，在仓库根目录运行。

```bash
docker compose up --build
```

在浏览器打开 `http://127.0.0.1:8088`。页面提供本地演示身份，初始密码为 `demo-local`。

| 账号 | 可以操作 |
| --- | --- |
| `doctor1` / `doctor2` | 为分配给自己的患者创建并复核随访 |
| `patient1` / `patient2` | 查看自己的任务，提交演示记录 |
| `admin` | 只读查看全部任务和操作记录 |

容器入口绑定本机回环地址，MySQL 数据保存在 Compose 命名卷中。仓库中的账号、姓名和记录均用于演示。请使用合成记录测试。

没有 Docker 时，可使用 Java 21、Maven 和 Node.js 22 启动 H2 内存演示。在两个终端分别运行以下命令。

```bash
mvn -f backend/pom.xml spring-boot:run "-Dspring-boot.run.profiles=local,demo"
```

```bash
cd frontend
npm ci
npm run dev
```

从 Vite 显示的本地地址打开页面。H2 配置适合快速演练，重启后重新生成演示数据。

## 演示顺序

1. 切到医生，选择已分配的患者，填写主题和计划日期。
2. 切到该患者，打开新任务并提交记录。状态变为「待复核」。
3. 切回医生，打开同一条记录，写入复核意见并确认。状态变为「已完成」。
4. 切到管理员，查看关联患者、医生和三条时间线事件。

运行 `python scripts/verify_workflow.py --base-url http://127.0.0.1:8088` 可复现上述流程，并验证跨账号访问限制、非法状态跳转、并发提交和审计一致性。后端的集成测试可用 `mvn -f backend/pom.xml verify` 单独运行。完整 MySQL、Spring Boot、Nginx 请求链走 [GitHub Actions](https://github.com/jackyyhhjj/followup-workbench/actions/workflows/verify.yml)。

## 工程设计

- 服务端根据登录身份和数据库分配关系决定可读取的记录。管理员只读，医生与患者各自推动允许的状态。
- 写操作同时检查当前状态和版本号。并发提交只接受一次，旧版本返回 HTTP 409。业务变更与操作日志在同一事务中提交。
- Flyway 管理数据库迁移。医生和患者的任务查询分别按所属 ID、计划日期和任务 ID 建索引。
- Nginx 提供 Vue 静态页面，并把同源 `/api/` 转发给 Spring Boot。

[接口、故障复现和面试练习](docs/workflow.md)

初始实现与文档为 AI 协作作品。项目用合成记录演示软件工作流。
