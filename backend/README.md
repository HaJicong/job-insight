# Job Insight Backend

Spring Boot backend for the AI job insight platform.

## Local Run

The backend automatically reads `.env` from the current working directory and its parent directory. When running from
`backend/`, the repository root `.env` is picked up automatically. Real OS environment variables take precedence over
values from `.env`.

```bash
cd backend
mvn spring-boot:run
```

Required root `.env` keys for real MariaDB integration:

- `MYSQL_HOST`（默认 `localhost`）
- `MYSQL_PORT`（默认 `3306`）
- `MYSQL_DATABASE`（默认 `job_insight`）
- `MYSQL_USER` with a real MariaDB user, not a placeholder
- `MYSQL_PASSWORD`
- `JWT_SECRET` with at least 32 characters
- `JWT_EXPIRES_MINUTES` optional, defaults to `720`
- `APP_MOCK_ENABLED=false`

Real mode validates that all analysis and system tables from `sql/schema.sql` already exist. If startup reports missing
tables, apply the global schema and seed data first（`sql/schema.sql` + `sql/seed.sql`）. Seeded demo logins:
`admin / admin123`（管理员）and `analyst / analyst123`（数据分析师）— demo only, change them after first login.

When MariaDB credentials are not available, enable mock mode explicitly:

```bash
cd backend
APP_MOCK_ENABLED=true \
MOCK_ADMIN_PASSWORD=change-admin-demo-password \
MOCK_ANALYST_PASSWORD=change-analyst-demo-password \
mvn spring-boot:run
```

Mock login users are local demo accounts only and require explicit passwords:

- `admin` / `MOCK_ADMIN_PASSWORD`
- `analyst` / `MOCK_ANALYST_PASSWORD`

Do not commit real database passwords, tokens, or JWT secrets.

## LLM Agent (optional)

智能问答的 LLM 总结功能默认关闭（`AGENT_LLM_ENABLED=false`）。启用时需要配置任意 OpenAI 兼容端点：

```bash
AGENT_LLM_ENABLED=true
LLM_API_BASE=https://your-openai-compatible-endpoint/v1
LLM_API_KEY=sk-xxx
LLM_MODEL=your-model-name
```

未启用或调用失败时，智能问答自动退回固定意图 + SQL 模板 + 规则拼装的回答。

## API Groups

- `POST /api/auth/login`
- `POST /api/auth/logout`
- `GET /api/auth/me`
- `GET /api/overview`
- `GET /api/data-quality/summary`
- `GET /api/jobs/category`
- `GET /api/jobs/city`
- `GET /api/jobs/skills`
- `GET /api/jobs/education`
- `GET /api/jobs/experience`
- `GET /api/jobs/source`
- `GET /api/jobs/details`
- `GET /api/jobs/salary-distribution`
- `GET /api/jobs/skill-cooccurrence`
- `POST /api/compare`
- `GET /api/users`
- `POST /api/users`
- `PATCH /api/users/{userId}/status`
- `GET /api/roles`
- `GET /api/logs/login`
- `GET /api/logs/operation`
- `GET /api/pipeline/latest`
- `GET /api/pipeline/runs`
- `GET /api/saved-views`
- `POST /api/saved-views`
- `POST /api/agent/chat`
- `GET /api/agent/sessions`
- `GET /api/agent/sessions/{sessionId}/messages`

Full contract: `../docs/api/openapi.yaml`.

## Tests

```bash
cd backend
mvn test
```
