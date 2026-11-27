# Persona UX Agent — AI persona-based UX testing

Runs configurable user personas through **real browser journeys** (Playwright for Java), records every step with a
screenshot, detects **friction** with explicit rules, runs **accessibility checks** (axe-core plus a keyboard probe),
uses **Gemini** (through Spring AI) only where it adds judgement, and produces **prioritised, evidence-backed findings**
that a UX/QA lead can accept, reject or send back for revision. Two app versions can be **compared**.

The bundled target is **Pinecone Demo Shop**, a fictional store with documented planted issues
([`demo-app/PLANTED_ISSUES.md`](demo-app/PLANTED_ISSUES.md)) in Version A and fixes (plus two new issues) in Version B.

## Quick start (Docker)

Prerequisites: Docker Desktop (Compose v2). Optional: a Gemini API key from Google AI Studio.

```powershell
Copy-Item .env.example .env    # then edit .env: GEMINI_API_KEY=... (optional)
docker compose up -d --build
```

Open:
- Dashboard: http://localhost:3000
- Demo shop: http://localhost:8081/a/ (Version A) and http://localhost:8081/b/ (Version B)
- API health: http://localhost:8080/actuator/health

First build downloads base images (the Playwright Java image is large) and takes a few minutes. All ports bind to
`127.0.0.1` only; the dashboard has no login (single local operator).

Then: **New evaluation** → Version A → Purchase → all four personas → *Scripted* or *AI-guided* → Start.
Or from a terminal:

```powershell
.\scripts\run-evaluation.ps1 -Version A -Mode scripted -Api http://localhost:3000
```

## Environment variables (`.env`)

| Variable | Default | Purpose |
|---|---|---|
| `GEMINI_API_KEY` | empty | Gemini Developer API key. Empty = AI disabled; AI-guided runs fall back to scripted decisions and say so. |
| `GEMINI_ACTION_MODEL` | `gemini-3.5-flash-lite` | Model for action choices and page notes |
| `GEMINI_EXPLAIN_MODEL` | `gemini-3.5-flash-lite` | Model for finding explanations |
| `AI_MODE` | `scripted` | Default mode for new evaluations (`scripted` or `ai-guided`) |
| `AI_CALLS_PER_RUN` / `AI_CALLS_PER_DAY` | 8 / 150 | Model-call budgets (free tier is 500 requests/day for Flash-Lite) |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` | uxagent / uxagent / change-me-locally | Local database |

`.env` is git-ignored. Never commit real keys. Free-tier Gemini content may be used by Google to improve its products, so
AI-guided mode is limited to targets flagged as synthetic content.

## Local development (without Docker for the app)

Prerequisites: JDK 21, Node 20+, Docker (for Postgres and tests).

```powershell
docker compose up -d db
```
```powershell
node demo-app/server.mjs
```
```powershell
.\scripts\dev-backend.ps1
```
```powershell
npm --prefix dashboard install; npm --prefix dashboard run dev
```

Dashboard dev server: http://localhost:5173 (proxies `/api` to http://localhost:8080).

## Tests

```powershell
cd backend; .\mvnw.cmd test
```
Unit tests, Testcontainers PostgreSQL 18, real headless Chromium against the demo site (planted-issue detection,
comparison, review conflicts, origin blocking), and AI mode with a deterministic fake model. No test calls Gemini.

```powershell
npm --prefix dashboard test; npm --prefix dashboard run typecheck
```

## What the evidence labels mean

| Label | Meaning |
|---|---|
| **Measured** | Direct browser fact or scanner output (e.g. axe violation, no DOM/URL change after a click, Tab never reached an element) |
| **Heuristic** | Deterministic rule over measured facts; can be a false positive (e.g. focus style unchanged, generic CTA wording) |
| **AI inference** | Gemini interpretation; must quote real page text or cite stored observations; confidence capped at 0.6 |

Severity and priority are computed by documented rules (`docs/ARCHITECTURE.md` §5.3). The model never sets them.

## Repository layout

```
backend/     Spring Boot 4.1.3, Java 21, Spring AI 2.0.3, Playwright 1.65.1, axe-core 4.14.1, Flyway, PostgreSQL 18
dashboard/   React 19, Vite 8, TypeScript 6, TanStack Query
demo-app/    Pinecone Demo Shop (static, zero-dependency Node server), planted-issues.json
docs/        Requirements, architecture, plan, tests, security, decisions, demo script, implementation status
scripts/     dev-backend.ps1, run-evaluation.ps1
```

## Known limitations

See [`docs/IMPLEMENTATION_STATUS.md`](docs/IMPLEMENTATION_STATUS.md). In short: no dashboard authentication, no Jira
export, Chromium only, no screen-reader simulation, zoom approximated by viewport/device scale, personas are enforced
constraints rather than real users.
