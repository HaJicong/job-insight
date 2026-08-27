# V2 Enhancement Plan

## Goal

V2 turns the current usable product into a stronger job insight platform. The priority is not to add random pages, but to add functions that prove data governance, drill-down analysis, comparison analysis, and agent-based explanation.

## Scope

V2 includes five product capabilities:

1. Data quality center.
2. Clean job detail drill-down.
3. Multi-dimensional comparison analysis.
4. Skill co-occurrence analysis.
5. Agent question answering with richer intents and cited metrics.

## New Database Contract

Global SQL contract lives in `sql/schema.sql`.

New v2 tables:

- `analysis_data_quality_summary`
- `analysis_salary_distribution`
- `analysis_city_category_matrix`
- `analysis_skill_cooccurrence`

Existing table reused for detail drill-down:

- `clean_jobs`

The big-data module may create temporary or runtime DataX job JSON files under `runtime/datax/jobs/`, but those files can contain local passwords and must not be committed.

## New API Contract

Global API contract lives in `docs/api/openapi.yaml`.

New API paths:

- `GET /api/data-quality/summary`
- `GET /api/jobs/details`
- `GET /api/jobs/salary-distribution`
- `GET /api/jobs/skill-cooccurrence`
- `POST /api/compare`

Agent v2 should extend `POST /api/agent/chat` with these intents:

- `data_quality`
- `job_detail_search`
- `compare_city`
- `compare_category`
- `skill_cooccurrence`

The agent must cite real metric rows and must not let the LLM freely execute SQL.

## Module Work Order

1. Total-control freezes SQL and OpenAPI contracts.
2. Big-data module generates new Spark metrics and DataX sync jobs.
3. Backend module implements read-only APIs and agent intents.
4. Frontend module implements new pages and UI interactions.
5. Total-control performs browser-level integration testing.
6. Report module adds screenshots and explanation.

## Acceptance Criteria

- `clean_jobs` is populated in MariaDB from clean schema data.
- V2 metric tables have non-empty rows after Spark/DataX.
- Backend APIs return real master MariaDB data.
- Frontend pages run with `VITE_USE_MOCK=false`.
- Agent answers cite actual metric rows.
- No plaintext passwords, JWT tokens, or LLM keys are committed.
