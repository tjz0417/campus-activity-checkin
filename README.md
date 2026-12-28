# 校园活动报名与签到管理系统 v2.0（Java / Spring Boot 3）

本项目实现了一个**单机部署、统一数据库管理**的校园活动全生命周期管理系统，并围绕审核意见重点打造了 **双模电子围栏（圆形 + 多边形）**、**30s 动态 TOTP 防截图代签**、**高并发三级演进（V1 → V2 → V3）**、**全链路安全防护与审计**、**满员候补自动递补**以及 **7 组自动化实验验证与图表报告体系**。

## 核心亮点（v2.0）
1. **双模电子围栏防代签**：同时支持 **圆形围栏（Haversine 球面距离）** 与 **自定义多边形围栏（Ray-Casting 射线法）**，前端提供交互式校园地图绘制与定位模拟。
2. **动态滚动签到与多维风控**：支持 **30 秒滚动 HMAC-TOTP 动态签到码与现场签到大屏**、**Timestamp + Nonce 防重放攻击**、**同设备指纹防代签风控**、**防撞库登录锁定（423）**、**防爆破限流（429）**、**海报上传文件头魔数校验**。
3. **高并发三级演进对比**：
   - `V1` 无锁 Check-Then-Act（基线复现超卖）
   - `V2` 数据库原子条件更新 + 复合唯一索引（强一致零超卖）
   - `V3` 内存无锁 CAS 原子预扣 + DB 事务落库与失败补偿（零超卖 + 更高吞吐与更低 P95 延迟）
4. **完整业务闭环与可视化**：三角色统一登录、活动编辑重提审核、满员候补 FIFO 自动递补与站内通知、报名名单 & 安全审计台账 UTF-8 BOM CSV 导出、管理员可视化统计图表。
5. **报告与文档素材**：内置 [docs/ARCHITECTURE_AND_DESIGN.md](docs/ARCHITECTURE_AND_DESIGN.md)（系统架构图、数据库 ER 图、核心时序图）及自动生成的 [EXPERIMENT_REPORT.md](EXPERIMENT_REPORT.md)（含 SVG 对比图表）。

## 快速启动
### 方式 A：默认零配置一键启动（内置 H2 MySQL 兼容文件数据库）
- 双击 `start.bat`，或终端执行 `.\start.ps1`
- 访问：**http://localhost:8080**

### 方式 B：接入本地 MySQL 8.0 数据库
```powershell
.\scripts\start-mysql-local.ps1 -MysqlPassword "你的MySQL密码"
```
参考建表脚本见 `db/schema-mysql.sql`。

## 内置演示账号
| 角色 | 用户名 | 密码 | 说明 |
| :--- | :--- | :--- | :--- |
| 系统管理员 | `admin` | `admin123` | 审核/下架、账号与分类、可视化大屏、安全审计 CSV、三级实验验证台 |
| 活动组织者 | `org1` / `org2` | `org123` | 创建/编辑重提、圆形/多边形围栏、30s 动态 TOTP 大屏、名单 CSV、统计 |
| 学生 | `stu1` / `stu2` / `stu3` | `stu123` | 浏览筛选、报名/取消、满员候补、双模围栏签到、评分评价 |
| 并发压测学生 | `load01` ~ `load120` | `load123` | 专用于 V1/V2/V3 梯度并发压测实验 |

## 运行全套 7 组自动化实验并生成报告 + SVG 图表
```powershell
python scripts/run_experiments.py --base-url http://localhost:8080 --report EXPERIMENT_REPORT.md
```
