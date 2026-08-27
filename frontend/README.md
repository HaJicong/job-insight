# Job Insight Frontend

Vue 3 + TypeScript + Vite + ECharts 前端，用于展示 AI 岗位智能洞察平台。

## 功能页面

- 登录页
- 工作台
- 数据分析中心
- 数据质量中心
- 岗位明细
- 对比分析
- 数据链路监控
- 日志中心
- 用户管理
- 智能问答

## 环境变量

复制模板：

```bash
cd frontend
cp .env.example .env
```

推荐正式联调配置：

```text
VITE_API_BASE_URL=http://localhost:8080
VITE_USE_MOCK=false
VITE_MOCK_FALLBACK=false
```

开发演示时如需真实 API 失败后回落 mock，必须显式设置：

```text
VITE_USE_MOCK=false
VITE_MOCK_FALLBACK=true
```

正式验收时应关闭 mock fallback。

## 启动

```bash
cd frontend
npm ci
npm run dev
```

## 构建

构建前会先跑 `vue-tsc` 类型检查：

```bash
cd frontend
npm run build
```
