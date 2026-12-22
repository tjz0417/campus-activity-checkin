# 校园活动报名与签到管理系统（Java / Spring Boot 3 初版）

本项目实现了一个单机部署、统一数据库管理的校园活动全生命周期管理系统，并针对审核意见重点设计了 **电子围栏防代签**、**高并发防超卖数据完整性**、**Web 安全性与审计日志**，以及配套的 **失败 → 修复 → 成功** 自动化实验验证体系。

## 技术栈
- **后端**：Java 21+ (兼容 JDK 25) + Spring Boot 3.5 + Spring Data JPA + BCrypt + HS256 JWT
- **数据库**：默认内置 H2（MySQL 兼容文件模式，零配置开箱即用）；同时提供 `mysql` Profile 与 `db/schema-mysql.sql` 支持一键切换本地 MySQL 8.0
- **前端**：内置单页应用（HTML5 + CSS3 + Vanilla JS + 离线校园电子围栏交互 Canvas 地图）
- **自动化验证**：`scripts/run_experiments.py`（纯 Python 标准库，零外部依赖）

## 快速启动
```powershell
cd c:\Antigravity\campus-activity-system
.\start.ps1
```
启动后访问：**http://localhost:8080**

### 切换 MySQL 8.0 数据库（可选）
```powershell
$env:MYSQL_PASSWORD="你的MySQL密码"
& "C:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.2.2\plugins\maven\lib\maven3\bin\mvn.cmd" spring-boot:run "-Dspring-boot.run.profiles=mysql"
```

## 内置演示账号
| 角色 | 用户名 | 密码 | 说明 |
| :--- | :--- | :--- | :--- |
| 系统管理员 | `admin` | `admin123` | 活动审核/下架、账号与分类管理、全校统计、安全审计日志、实验验证台 |
| 活动组织者 | `org1` / `org2` | `org123` | 创建活动与电子围栏、海报上传、名单/通知/签到码管理、活动统计 |
| 学生 | `stu1` / `stu2` | `stu123` | 浏览筛选、报名/取消、电子围栏定位签到、评分评价、个人中心 |
| 并发压测学生 | `load01` ~ `load50` | `load123` | 专用于高并发抢票防超卖对照实验 |

## 运行全套“失败 → 修复 → 成功”验证实验并生成报告
在应用运行状态下，新开一个终端执行：
```powershell
python scripts/run_experiments.py --base-url http://localhost:8080 --report EXPERIMENT_REPORT.md
```
运行后将自动生成包含实测数据、拦截结果与安全审计日志截录的 `EXPERIMENT_REPORT.md`。
