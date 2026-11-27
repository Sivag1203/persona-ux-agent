# Persona UX Agent — AI persona-based UX testing

Runs configurable user personas through **real browser journeys** (Playwright for Java), records every step with a
screenshot, detects **friction** with explicit rules, runs **accessibility checks** (axe-core plus a keyboard probe),
uses **Gemini** (through Spring AI) only where it adds judgement, and produces **prioritised, evidence-backed issues**
that a QA reviewer can accept, reject or send back for revision. Accepted issues can be exported to **Jira** and test
runs to **PDF / Excel**. Two app versions can be **compared**.

The bundled target is **Pinecone Demo Shop**, a fictional store with documented planted issues
([`demo-app/PLANTED_ISSUES.md`](demo-app/PLANTED_ISSUES.md)) in Version A and fixes (plus two new issues) in Version B.
Any public HTTPS website can also be tested (see *Testing an external website*).

## Quick start (Docker)

Prerequisites: Docker Desktop (Compose v2). Optional: a Gemini API key from Google AI Studio.

```powershell
Copy-Item .env.example .env
```

Edit `.env` and set **your own** first administrator (there is no default account or password):

```
INITIAL_ADMIN_USERNAME=qa.admin
INITIAL_ADMIN_PASSWORD=<a password of at least 12 characters>
GEMINI_API_KEY=            # optional
```

```powershell
docker compose up -d --build
```

Open http://localhost:3000 and sign in. The administrator account is created only when no account exists yet; after the
first start, **remove `INITIAL_ADMIN_PASSWORD` from `.env`** and add further users under *Administration → Users*.

- Demo shop: http://localhost:8081/a/ (Version A) and http://localhost:8081/b/ (Version B)
- API health: http://localhost:8080/actuator/health

The first build downloads base images (the Playwright Java image is large) and takes a few minutes. All ports bind to
`127.0.0.1` only. The app is meant for a local machine or a trusted network; see `docs/SECURITY_AND_PRIVACY.md` before
exposing it further (set `SESSION_COOKIE_SECURE=true` behind HTTPS).

Then: **New UX test run** → Pinecone Demo Shop — A → *Test a journey* → Purchase a product → personas → Start UX test.

From a terminal (signs in with `UXAGENT_USER` / `UXAGENT_PASSWORD`):

```powershell
.\scripts\run-evaluation.ps1 -Version A -Mode scripted -Api http://localhost:3000
```

## Roles

| Role | Can |
|---|---|
| Tester | Start and re-run UX tests, test websites, create/edit/duplicate/deactivate personas and journeys, export reports |
| Reviewer | Everything a tester can read, plus review decisions, severity/priority changes, Jira export |
| Administrator | Users, Jira connection test, service health and technical diagnostics |

Sign-in is rate-limited (5 failures → 15-minute lock per user and address). Sessions are HTTP-only cookies with CSRF
protection; sign-out invalidates the session.

## Testing an external website

*New UX test run* → **Website address** → enter `https://…`. Two modes:

- **Explore the site** — deterministic: visits up to *N* same-site pages through links, runs the accessibility and
  usability checks on each page, never submits forms.
- **Test a journey → Describe a goal** — the AI assistant works towards your goal; you must say how success is recognised
  (URL contains / text visible). Needs `GEMINI_API_KEY` and `AI_ALLOW_NON_SYNTHETIC=true` (free-tier Gemini content may
  be used by Google; only enable it if you accept that for the sites you test).

Use **Check configuration** first: it validates the address and explains any refusal. Safety rules:
- only `https` (plain `http` only with `TARGET_ALLOW_HTTP=true`), no credentials in the URL;
- the host must resolve to public addresses only — localhost, private, link-local, CGNAT, metadata and other reserved
  ranges are refused, and every redirect hop is checked again;
- the browser stays on the starting site; anything else is blocked and recorded;
- purchases, payments, deletion, sign-out and similar irreversible controls are never activated; password and payment
  fields are never filled; only synthetic test data is typed;
- a CAPTCHA/bot-protection page ends the run with a clear "site blocked" outcome (it is never bypassed); pages behind a
  sign-in cannot be tested, because password fields are never filled.

Only test sites you are allowed to test.

## Jira export (optional)

Accepted (or fixed) issues can be exported one at a time from the issue page. Configure on the backend and restart:

| Variable | Purpose |
|---|---|
| `JIRA_BASE_URL` | e.g. `https://your-site.atlassian.net` |
| `JIRA_DEPLOYMENT` | `cloud` (REST v3, ADF) or `datacenter` (REST v2) |
| `JIRA_EMAIL` + `JIRA_API_TOKEN` | Jira Cloud: Atlassian account email + API token (basic auth) |
| `JIRA_API_TOKEN` | Data Center: personal access token (bearer) |
| `JIRA_AUTH` | optional override: `basic` or `bearer` |
| `JIRA_PROJECT_KEY`, `JIRA_ISSUE_TYPE` | target project and issue type (default `Bug`) |
| `JIRA_LABELS` | extra labels, comma-separated |
| `APP_PUBLIC_URL` | dashboard address for backlinks (leave empty if Jira users cannot reach it) |

*Administration → Jira integration → Test connection* checks the credentials and project. Duplicate prevention: each
issue carries a stable correlation key (also used as a Jira label). The exporter claims the key in the database,
searches Jira for the label before creating, and if a create times out it marks the export *Needs reconciliation*
and searches again before any retry. Verified live against Jira Cloud on 2026-11-28 (project KAN): connection test, issue creation (KAN-1), repeat and concurrent exports reusing it, the same problem from a later run reusing it, and label search finding it after the local link was removed. Not exercised live: Data Center, timeouts/ambiguous creates, deleted issues and auth errors (covered by automated tests against a fake Jira server).

## Environment variables (`.env`)

| Variable | Default | Purpose |
|---|---|---|
| `INITIAL_ADMIN_USERNAME` / `INITIAL_ADMIN_PASSWORD` | empty | First administrator, created only when no account exists |
| `SESSION_COOKIE_SECURE` | `false` | Set `true` when served over HTTPS |
| `GEMINI_API_KEY` | empty | Gemini Developer API key. Empty = AI disabled; AI-assisted runs fall back to rules and say so |
| `GEMINI_ACTION_MODEL` / `GEMINI_EXPLAIN_MODEL` | `gemini-3.5-flash-lite` | Models for decisions/notes and explanations |
| `AI_MODE` | `scripted` | Default decision mode (`scripted` or `ai-guided`) |
| `AI_CALLS_PER_RUN` / `AI_GOAL_CALLS_PER_RUN` / `AI_CALLS_PER_DAY` | 8 / 25 / 150 | Model-call budgets |
| `AI_ALLOW_NON_SYNTHETIC` | `false` | Allow AI on real (non-demo) websites |
| `TARGET_ALLOW_HTTP` | `false` | Allow plain-http external websites |
| `JIRA_*`, `APP_PUBLIC_URL` | empty | See *Jira export* |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` | uxagent / uxagent / change-me-locally | Local database |
| `UXAGENT_USER` / `UXAGENT_PASSWORD` | empty | Used by `scripts/run-evaluation.ps1` only |

`.env` is git-ignored. Never commit real keys or passwords.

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
comparison, review conflicts, origin and redirect blocking, explore mode), security (roles, CSRF, rate limiting),
PDF/XLSX exports and Jira export against a fake Jira server. No test calls Gemini or a real Jira.

```powershell
npm --prefix dashboard test; npm --prefix dashboard run typecheck
```

## What the labels mean

| Label | Meaning |
|---|---|
| **Measured** | Direct browser fact or scanner output (e.g. axe violation, no DOM/URL change after a click, Tab never reached an element) |
| **Heuristic** | Deterministic rule over measured facts; can be a false positive (e.g. focus style unchanged, generic CTA wording) |
| **AI inference** | Gemini interpretation; must quote real page text or cite stored observations; confidence capped at 0.6 |

**Severity** (Critical / High / Medium / Low — how seriously it affects users) and **priority** (P0–P3 — how urgently to
fix it) are suggested by documented rules (`docs/ARCHITECTURE.md`); the model never sets them. Reviewers can change
each independently with an optional reason; changes are audited and carried over when the same issue recurs in later runs.

Screenshots highlight the real element only when the browser measured its position; otherwise the issue page says the
location could not be pinpointed.

Every issue is written for manual testers in plain English — **What happened**, **Why it matters** and **Expected
behaviour** — based on the recorded evidence. **Technical details** (rule, affected elements, pages, WCAG, raw
observations) are kept separately, folded under the issue text and in their own column/section in exports and Jira.

## Repository layout

```
backend/     Spring Boot 4.1.3, Java 21, Spring Security, Spring AI 2.0.3, Playwright 1.65.1, axe-core 4.14.1, Flyway, PostgreSQL 18, OpenPDF, Apache POI
dashboard/   React 19, Vite 8, TypeScript 6, TanStack Query (light and dark themes)
demo-app/    Pinecone Demo Shop (static, zero-dependency Node server), planted-issues.json
docs/        Requirements, architecture, plans, tests, security, decisions, demo script, implementation status
scripts/     dev-backend.ps1, run-evaluation.ps1
```

## Known limitations

See [`docs/IMPLEMENTATION_STATUS.md`](docs/IMPLEMENTATION_STATUS.md). In short: Jira failure cases verified only against a
fake server, no sign-in support for external websites, Chromium only, no screen-reader simulation, zoom approximated by
viewport/device scale, personas are enforced constraints rather than real users.
