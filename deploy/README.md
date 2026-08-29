# 部署准备（deploy 分支）

本目录存放生产部署所需的模板与操作手册。部署形态：

```
浏览器 ──> nginx ──┬── 前端静态文件（frontend/dist，历史路由回退 index.html）
                   └── /api/* 反向代理 ──> Spring Boot jar（127.0.0.1:8080）──> MariaDB（job_insight）
```

大数据链路（Flume/HDFS/Spark/DataX）不在 Web 部署范围内，仍按 `docs/env/` 手册在 CentOS7 VM 中运行。

## 目录内容

| 文件 | 用途 |
| --- | --- |
| `README.md` | 本部署手册 |
| `.env.production.example` | 后端生产环境变量模板 |
| `nginx.conf.example` | nginx 站点配置示例（静态托管 + API 反代） |
| `job-insight-backend.service` | 后端 systemd 服务单元示例 |

## 前置要求

- JDK 17、Maven 3.8+（构建后端）
- Node.js 20 + npm（构建前端，构建机可与运行机分离）
- MariaDB 10.6+（运行 `sql/schema.sql` + `sql/seed.sql`）
- nginx（托管前端静态文件并反代后端）

## 部署步骤

### 1. 初始化数据库

```bash
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS job_insight DEFAULT CHARACTER SET utf8mb4;"
mysql -u root -p job_insight < sql/schema.sql
mysql -u root -p job_insight < sql/seed.sql
```

seed 自带演示账号 `admin / admin123`、`analyst / analyst123`，**上线前必须登录修改**，或直接删除 analyst 演示账号。

### 2. 部署后端

```bash
# 构建产物
cd backend && mvn -B -DskipTests package
# 产物：backend/target/job-insight-backend-0.1.0-SNAPSHOT.jar
```

```bash
# 准备运行目录与环境变量
sudo mkdir -p /opt/job-insight/backend
sudo cp backend/target/job-insight-backend-0.1.0-SNAPSHOT.jar /opt/job-insight/backend/
sudo cp deploy/.env.production.example /opt/job-insight/backend/.env
sudoedit /opt/job-insight/backend/.env   # 填写数据库口令与 JWT_SECRET
```

`.env` 由后端启动时从工作目录读取（`DotenvEnvironmentPostProcessor` 依次查找工作目录及其父目录），无需写入 systemd 单元。

真实模式启动时 `StartupConfigValidator` 会校验 `JWT_SECRET`（≥32 字符）与全部数据表是否存在，缺项会直接拒绝启动。

用 systemd 托管（推荐）：

```bash
sudo cp deploy/job-insight-backend.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now job-insight-backend
```

### 3. 部署前端

```bash
cd frontend
npm ci
VITE_API_BASE_URL=/ npm run build   # 同源部署：API 走 nginx 反代
# 产物：frontend/dist/
```

`VITE_API_BASE_URL=/` 必须显式设置：代码默认回退 `http://localhost:8080`，留空会导致浏览器跨域直连。

```bash
sudo mkdir -p /opt/job-insight/frontend
sudo cp -r frontend/dist /opt/job-insight/frontend/
```

### 4. 配置 nginx

```bash
sudo cp deploy/nginx.conf.example /etc/nginx/conf.d/job-insight.conf
sudoedit /etc/nginx/conf.d/job-insight.conf   # 修改 server_name 与静态目录
sudo nginx -t && sudo systemctl reload nginx
```

### 5. 验证

- `curl -s http://127.0.0.1:8080/api/auth/login -X POST -H 'Content-Type: application/json' -d '{"username":"admin","password":"<新密码>"}'` 返回 token
- 浏览器打开站点，能登录、工作台出图、`/api` 请求走同源（Network 面板无跨域直连 8080）
- `journalctl -u job-insight-backend -f` 无启动报错

## 上线检查清单

- [ ] `JWT_SECRET` 已用 `openssl rand -base64 48` 生成并填写
- [ ] `MYSQL_PASSWORD` 为强口令，数据库账号最小权限
- [ ] 演示账号密码已修改（或 analyst 已停用）
- [ ] `APP_MOCK_ENABLED=false`（生产禁止 mock）
- [ ] 前端以 `VITE_API_BASE_URL=/` 构建，产物来自本仓库当前提交
- [ ] nginx 已配置 HTTPS（或由外层网关统一 termination）
