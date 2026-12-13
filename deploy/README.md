# deploy：云端部署（MariaDB + 后端 + 前端）

一条命令拉起可直接演示的整套服务：数据库首次初始化时自动灌入虚拟演示数据，数仓真实回流后整体替换。

## 目录

| 路径 | 作用 |
| --- | --- |
| `docker-compose.yml` | 项目名 `jobcompass`：`mariadb`（10.11）、`backend`（`app/backend/Dockerfile`）、`web`（`web.Dockerfile`） |
| `up.sh` / `down.sh` | 一键启动；停止（`--purge` 连数据卷一起删） |
| `.env.example` | `deploy/.env` 的字段说明；实际 `.env` 由 `up.sh` 生成，已被 `.gitignore` 排除 |
| `mariadb/00_users.sh`、`mariadb/50_grants.sh` | 初始化时建账号、按最小权限授权 |
| `mariadb/demo/50_ji_demo.sql.gz` | 演示数据（`dev/demodata/gen_demo.py` 生成） |
| `nginx/default.conf`、`web.Dockerfile` | 前端静态资源与 `/api` 反代；`web.Dockerfile` 确保 `.mjs` 映射为 `application/javascript`，供纯浏览器端 PDF 解析 Worker（`pdf.worker.min.mjs`）正常加载 |

构建上下文是仓库根目录，排除项见根目录 `.dockerignore`。

## 启动与停止

```bash
bash deploy/up.sh            # 首次运行生成 deploy/.env（随机口令，权限 600，已存在不覆盖），构建并等待全部健康
bash deploy/down.sh          # 停止并删除容器，保留数据
bash deploy/down.sh --purge  # 连数据卷一起删除；下次启动重新初始化并灌演示数据
```

- 需要 Docker Compose v2.24 及以上（用到 `env_file.required` 与 `up --wait`）。
- 访问 `http://<服务器地址>:8088/`（端口 `JI_WEB_PORT`）。管理员账号 `admin`，口令是 `deploy/.env` 里的 `JI_ADMIN_PASSWORD`；`JI_DEMO_LOGIN=true` 时登录页可一键进入共享演示账号。
- 大模型接入（可选）：在仓库外的密钥目录放 `backend_llm.env`（`LLM_BASE_URL`、`LLM_API_KEY`、`LLM_MODEL`、`LLM_RPM`），在 `.env` 写 `JI_SECRET_DIR=<该目录>`。
- `.env` 删除后重新生成的口令与已初始化的数据库不一致，需要 `down.sh --purge` 重建。

## 数据库初始化

只在数据卷为空的首次启动时执行，按文件名顺序，全部只读挂载仓库原件：

| 顺序 | 来源 | 内容 |
| --- | --- | --- |
| 00 | `mariadb/00_users.sh` | 建 `ji_reader`（最多 5 个连接）、`ji_loader` |
| 10 | `sql/mariadb/ji_ads_mirror.sql` | `ji_ads` 库：29 张回流表及 `__stg`、`ads_sync_batch`、`pipeline_run_log` |
| 20 / 21 | `sql/mariadb/ji_app.sql`、`review_pull_contract.sql` | `ji_app` 业务库与三张回流契约表 |
| 30 | `mariadb/demo/50_ji_demo.sql.gz` | 演示数据，只写 `ji_ads` |
| 40 | `sql/mariadb/semantic_views.sql` | 4 个语义视图 `v_q_*` |
| 50 | `mariadb/50_grants.sh` | `ji_app`：`ji_app.*` 增删改查、`ji_ads.*` 只读；`ji_reader`：只读 4 个视图；`ji_loader`：`ji_ads.*` 读写与建表换表 |

改了首次初始化脚本后，需 `down.sh --purge` 重建才会重新执行；针对 v0.4.0 新增表可按下方步骤平滑升级，无需清库。

### v0.4.0 存量库平滑升级

- **全新部署**：首次初始化执行 `sql/mariadb/ji_app.sql` 时会自动创建意向岗位备选池表 `student_job_bookmark`，无需额外操作。
- **v0.3 存量数据卷**：无需 `down.sh --purge` 重建，使用数据库 `root` 账号一次性执行幂等增量脚本即可（`IF NOT EXISTS`，可安全重复执行；`ji_app` 已拥有 `ji_app.*` 读写权限，无需额外授权）：
  ```bash
  mysql -u root -p < sql/mariadb/migrate_v04_bookmarks.sql
  ```
- **迁移前降级保护**：在完成迁移之前，`/api/career/bookmarks` 接口会优雅降级并返回 `tableReady: false`，不影响其余页面正常使用。

## 演示数据

- 全部为程序随机生成：约 2 万条虚拟岗位（`source='demo'`，`job_id` 形如 `demo:000001`，公司名为音节随机组合的虚构名称），以及按数仓 ADS 口径由这些岗位算出的全部回流表；评测表的系统名为 `demo-*`。不含真实招聘信息与个人信息。
- 重新生成（固定随机种子，输出逐字节相同）：`python dev/demodata/gen_demo.py --jobs 20000 --out deploy/mariadb/demo/50_ji_demo.sql.gz`，用 `pipeline` 的 Python 环境（需要 networkx、pyyaml）。
- 调度日志与同步批次的时间相对初始化时刻生成（最近 3 天），岗位发布日期固定为 2025-07 ～ 2026-06。
- 最新同步批次 `export_mode='demo'` 时后端 `dataMode` 为 `demo`，前端显示演示标识。

## 真实回流替换演示数据

1. 数仓经 SSH 隧道连云端本机端口：`bin/tunnel_up.sh` 固定转发到云端 `127.0.0.1:3306`（数据库）与 `127.0.0.1:8080`（后端），`up.sh` 生成的 `.env` 默认就是 `JI_DB_HOST_PORT=3306`、`JI_API_PORT=8080`（本机开发如端口冲突可改）；`conf` 里 `ji_ads.cnf` 用 `ji_loader` 与 `.env` 中的 `JI_LOADER_DB_PASSWORD`。
2. `export_mariadb`（`load_mariadb`）先写 `<表>__stg`，再用一条 `RENAME TABLE` 整体换下 `ji_ads` 的回流表，演示行随之退出；授权给在库上、视图按表名引用，换表后都不受影响。
3. 写入新的 `ads_sync_batch` 批次（`export_mode` 为 `json` 或 `datax`）后，后端 `dataMode` 从 `demo` 切到真实数据，演示标识消失；`report_and_refresh` 调 `/api/internal/cache/refresh` 让后端重载内存索引。
4. 演示调度日志不会被覆盖，如需清掉：`DELETE FROM ji_ads.pipeline_run_log WHERE host = 'demo';`

## 端口与安全边界

- 对外只开放前端 `JI_WEB_PORT`（默认 8088）；数据库 `127.0.0.1:${JI_DB_HOST_PORT}`、后端 `127.0.0.1:${JI_API_PORT}` 只绑本机回环。
- nginx 对外屏蔽 `/api/internal/`，内部接口只经隧道直连后端端口调用；请求体上限 1 MB。
- HTTPS：把证书只读挂进 `web` 容器并按 `nginx/default.conf` 顶部注释加 443 段；仓库不带证书。
- 全部口令与密钥只在 `deploy/.env`（权限 600）与仓库外的密钥目录，`up.sh` 不在屏幕上打印口令。
