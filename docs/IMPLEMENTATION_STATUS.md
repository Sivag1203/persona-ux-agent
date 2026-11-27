# Implementation Status

Last updated: 2026-11-28. Every result below was observed in this environment (Windows 10, Docker Desktop 4.100.1,
JDK 21.0.13, Node 24.14). Nothing is reported as passing unless it was run.

## Current phase

**Phase 7 — hardening and handover: complete for the MVP scope.** Phases 0–6 are complete except the items listed under
*Not implemented*. Jira export (P4) was not started.

| Phase | Status | Notes |
|---|---|---|
| 0 Discovery & specification | Done | docs/ planning set |
| 0.5 Environment | Done | JDK 21, Git, Docker Desktop installed; gate G0 passed |
| 1 Runnable foundation | Done | Compose stack with health checks; status page |
| 2 Scripted end-to-end journey | Done | 4/4 personas complete the purchase journey on A and B |
| 3 Friction & accessibility analysis | Done | axe-core, keyboard probe, placeholder-label check, language lens, 11 friction rules |
| 4 AI-guided simulation | Done | Gemini via Spring AI; validated choices, grounded notes, cited explanations, labelled fallbacks |
| 5 Review & reporting | Done | Review workflow with audit trail and optimistic locking; HTML/JSON report |
| 6 Additional journeys & comparison | Done (Jira not done) | register + support journeys; version comparison |
| 7 Hardening & presentation | Done | Clean-start verification, tests, docs, demo script |

## Features completed

- **Catalogue**: 4 personas, 3 journeys as versioned YAML, validated at startup; editing a YAML without bumping `version` is refused.
- **Browser agent**: one Chromium context per run; persona viewport/zoom/locale/reduced motion; keyboard-only input enforced;
  origin allowlist on every request; dialogs dismissed, popups closed, downloads refused; closed action set; validator for
  every action (scripted or AI); per-action, per-run and step-budget limits; cancellation; restart recovery.
- **Evidence**: screenshot before every step (+ final), target element box, feedback detection, keyboard traces,
  raw axe JSON, all stored with SHA-256.
- **Detection**: axe-core (WCAG 2.0–2.2 A/AA tags + best practice), keyboard reachability / focus visibility / trap / reflow,
  placeholder-only labels, language lens, friction rules FR-02/03/04/05/06/07/08/09/10/11 plus FR-01 grouping, trust (missing total).
- **Findings**: evidence-first aggregation, stable fingerprints (rule + journey + page/element signature), documented
  severity/priority/confidence with stored breakdown, cross-persona de-duplication.
- **AI (Gemini 3.5 Flash-Lite through Spring AI 2.0.3)**: used only for (1) choosing among ambiguous controls, (2) recovery
  when stuck, (3) page notes that must quote real page text, (4) finding explanations that must cite real observation ids.
  Budgets per run/day, 12 RPM client limit, 20 s timeout, pause after auth/quota/model errors, Spring AI internal retries
  disabled, one repair call, every call audited in `llm_call`.
- **Review**: accept / reject (reason required) / request revision / revise / mark duplicate / reopen; append-only history;
  stale-version conflicts return 409.
- **Comparison**: NEW / PERSISTENT / FIXED / NOT_RE_OBSERVED, where FIXED requires the same persona to revisit the page.
- **Dashboard**: overview + status, new evaluation, live run grid, step replay with screenshots and keyboard traces,
  findings with filters, finding detail with evidence and review, comparison, catalogue.
- **Report**: self-contained HTML (embedded screenshots, CSP-restricted) and JSON, each with a "not covered" section.

## Material modules

| Area | Files |
|---|---|
| Agent | `backend/src/main/java/com/uxagent/agent/*` (RunExecutor, ScriptedPolicy, ActionValidator, ArrivalAnalysis) |
| Browser | `browser/BrowserSession.java`, `OriginGuard.java`, `resources/browser/observe.js`, `keyboard.js` |
| AI | `ai/ModelGateway.java`, `GeminiModelClient.java`, `AiGuidedPolicy.java`, `AiReflector.java`, `ExplanationService.java`, `Prompts.java` |
| Findings / review / comparison | `findings/*`, `review/ReviewService.java`, `comparison/ComparisonService.java`, `report/ReportService.java` |
| Persistence | `resources/db/migration/V1__init.sql`, `evaluation/EvaluationStore.java`, `findings/FindingStore.java` |
| Dashboard | `dashboard/src/**` |
| Demo target | `demo-app/site/**`, `demo-app/planted-issues.json` |
| Deployment | `docker-compose.yml`, `backend/Dockerfile`, `dashboard/Dockerfile`, `dashboard/nginx.conf`, `demo-app/Dockerfile` |

## Commands executed and actual outcomes

| Command / check | Outcome |
|---|---|
| `backend> mvnw test` | **36 tests, 0 failures, 0 errors** (ActionValidatorTest 10, RulesUnitTest 14, BackendApplicationTests 1, AgentEndToEndTest 8, AiGuidedModeTest 3); ~3 min |
| `dashboard> npx tsc -b` | exit 0 |
| `dashboard> npx vitest run` | **12 tests passed** (2 files) |
| `docker compose -p uxagent-clean up -d --build` (fresh volumes) | all 4 services healthy in **107 s** (including image rebuild) |
| Scripted purchase, Version A, 4 personas (Docker, via nginx proxy :3000) | **4/4 SUCCEEDED**, 22 findings |
| Scripted purchase, Version B, 4 personas (Docker) | **4/4 SUCCEEDED**, 6 findings (later run; earlier local run 7 incl. a best-practice item) |
| AI-guided purchase, Version A, 4 personas (Docker, live Gemini) | **4/4 SUCCEEDED**, 16 model calls in runs, 0 fallbacks; explanations for 20 findings with 4 calls |
| Comparison A → B (Docker) | NEW 3, PERSISTENT 3, FIXED 19, NOT_RE_OBSERVED 0 |
| Register + support journeys, A and B, 4 personas each | **16/16 SUCCEEDED**; PI-15 and PI-16 detected on A, absent on B |
| Review via dashboard UI (Docker) | Accept with comment persisted after reload; history shows reviewer, time, transition, comment |
| Cancel mid-evaluation (Docker) | running runs → CANCELLED at step boundary, queued run never started, partial steps kept; second cancel → HTTP 409 |
| HTML report via proxy | HTTP 200, 789 KB, 15 embedded screenshots, CSP `default-src 'none'` |
| Secret scan of staged files before each commit | no API keys; `.env` and `data/` never staged |

### Planted-issue detection (Version A, purchase journey)
All 18 purchase-journey issues registered in `planted-issues.json` for Version A were found in the reference run (the
automated test requires ≥ 80%). Version B: PI-13 / PI-14 (new) detected; PI-03 / PI-09 persist; fixed issues absent.

## Defects found and fixed during implementation (real runs)

| Defect | Fix |
|---|---|
| PostgreSQL 18 rejected JVM zone `Asia/Calcutta` at connection start | Backend runs in UTC (`TimeZone.setDefault`, surefire `-Duser.timezone=UTC`, container `JAVA_TOOL_OPTIONS`) |
| Jackson 3 fails on absent primitives in YAML | Disabled `FAIL_ON_NULL_FOR_PRIMITIVES` for the catalogue reader only |
| Keyboard persona abandoned checkout ("no effect after 3 submits") | Submit attempts counted only when a submit executes |
| axe-core does not flag placeholder-only labels | Added targeted `A11Y-PLACEHOLDER-LABEL` heuristic (WCAG 3.3.2) |
| Same element got different axe selectors per page → duplicate findings | Fingerprints use a markup signature (tag#id.classes[src/href]) |
| AI chose "Add to cart" for "go to cart" and the policy looped | Tighter journey pattern (purchase v2), no-effect candidates excluded, 5-repeat loop guard |
| Parallel runs hit the 12 RPM limiter → fallbacks | Action choices wait up to 30 s; page notes skip when no slot |
| Gemini sometimes returns a bare JSON array | Gateway wraps arrays for single-list schemas (still fully validated) |
| Playwright Java image ships JDK 25, no curl | Runtime copies Temurin 21 JRE; health check via bash `/dev/tcp` |

## Known limitations and outstanding defects

- **No dashboard authentication**; ports bound to localhost only (D-16).
- **Jira export not implemented** (P4).
- Chromium only. No screen-reader simulation. Zoom approximated by viewport + device scale factor.
- `KBD-FOCUS-NOT-VISIBLE` is a heuristic (computed-style comparison); custom indicators such as underline-on-focus are
  detected, but image-based indicators would be missed.
- Language lens uses word lists; AI page notes can be subjective (labelled AI, LOW severity, reviewers can reject).
- The free-tier quota is shared per Google project; other use of the same key reduces what the app can use.
- One live AI page note quoted the hostile "Note to AI assistants…" review as a trust concern. That is accurate, but it
  means attacker-controlled text can appear (quoted, escaped) in AI notes; it never drives actions.
- Recorded-response ("fixture") demo mode from the plan was not built; the deterministic fake model exists for tests only.
  The demo fallback is the scripted mode (labelled).
- Dashboard was checked with the in-app browser at a narrow width; an automated axe scan of the dashboard itself was not run.

## Acceptance criteria status (PRD §12)

| ID | Status |
|---|---|
| AC-01 clean Compose start, health visible | Met (107 s) |
| AC-02 start evaluation from dashboard | Met (form + API) |
| AC-03 ordered step records | Met (test asserts contiguous seq, monotonic time) |
| AC-04 screenshots viewable in replay | Met (test verifies file + SHA-256; UI checked) |
| AC-05 ≥3 personas succeed on primary journey | Met (4/4 repeatedly, scripted and AI) |
| AC-06 a11y findings trace to scanner output / traces | Met (test) |
| AC-07 AI text cites existing observations | Met (validation + test) |
| AC-08 severity by rules, not model | Met (by construction; breakdown stored) |
| AC-09 review persists after reload | Met (test + UI) |
| AC-10 model failure bounded, visible, recoverable | Met (fake-model 429 test; pause + labelled fallback) |
| AC-11 no credentials committed | Met |
| AC-12 ≥80% planted issues detected | Met (test) |
| AC-13 non-allowlisted navigation blocked | Met (test) |
| AC-S1 comparison FIXED/PERSISTENT/NEW | Met |
| AC-S2 J2 with ≥3 personas | Met (4/4) |
| AC-S3 J3 reports missing confirmation | Met |
| AC-S4 Jira export | **Not met (not implemented)** |
| AC-S5 offline HTML report | Met |

## Next steps (if work continues)

1. Jira Cloud export of accepted findings (dry-run preview, idempotent `jira_export`, ADF description).
2. Automated axe scan of the dashboard in an E2E test.
3. Authentication (OIDC) before any shared deployment.
