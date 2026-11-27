# Product Refinement Plan — QA usability, authentication, Jira, external sites

Status: active · 2026-11-28 · Baseline commit `90504e1` (clean working tree, branch `main`, no remote).

## 1. Baseline (inspected, not assumed)

| Area | Actual state at `90504e1` |
|---|---|
| Auth | None. Ports bound to 127.0.0.1. No Spring Security dependency. |
| Jira | Only an unused `jira_export` table (V1). No client, service or UI. |
| Personas/journeys | Read-only: YAML → `persona`/`journey` tables (key, version, checksum). Runs store JSON snapshots (good for history). |
| Severity/priority | Computed by `FindingAggregator`; `priority_score` numeric. No human override, no P0–P3. |
| Review | OPEN / ACCEPTED / REJECTED / NEEDS_REVISION / DUPLICATE; append-only `review_event`; optimistic `version`. |
| Evidence | Step screenshots (pre-action, viewport) + `signals.targetBox` for the acted-on element. axe nodes have selectors but no boxes. |
| Reports | HTML + JSON endpoint. No PDF/XLSX. Two separate buttons. |
| Targets | Only configured hosts (`agent.allowed-hosts`); `OriginGuard` blocks all other origins (strict, including CDNs). |
| UI | Developer-flavoured wording, system status on Overview, "New evaluation" both as nav item and button, light theme only. |
| Tests | Baseline run recorded in IMPLEMENTATION_STATUS.md (backend `mvnw test`, dashboard typecheck + vitest). |

External facts checked: Jira Cloud JQL search moved to `GET/POST /rest/api/3/search/jql` (legacy `/rest/api/3/search` removed);
Data Center keeps `/rest/api/2/search`. Libraries: OpenPDF 3.0.6, Apache POI 6.0.0 (Maven Central metadata). Hexaware's
exact palette could not be verified (brand manual PDF not text-extractable here) — the UI uses a restrained red accent
"inspired by" the brand, and **no Hexaware logo or trademark artwork**.

## 2. Key decisions (inferred, documented)

| # | Decision |
|---|---|
| R-1 | **Session auth with Spring Security** (JSON login endpoint, HttpOnly session cookie, SameSite=Lax, CSRF cookie token for the SPA, BCrypt). Roles TESTER, REVIEWER, ADMIN. First admin created only from `INITIAL_ADMIN_USERNAME`/`INITIAL_ADMIN_PASSWORD` when no user exists; no default password. In-memory login throttling (5 failures → 15 min lock per username+IP). |
| R-2 | **Jira Cloud REST v3 (ADF) as primary**, Data Center v2 selectable (`JIRA_DEPLOYMENT=cloud|datacenter`, `JIRA_AUTH=basic|bearer`). Live verification only if credentials exist; automated tests use a local Jira test double. |
| R-3 | **Jira identity = correlation key** `uxa-` + hash(target app, journey, finding fingerprint). Stored in a uniquely constrained `jira_issue` table with a claim/state machine; also written as a Jira **label** for Jira-side lookup. Same key across runs ⇒ recurring issue reuses the Jira issue. |
| R-4 | **Human severity/priority**: `finding.severity`/`priority` are current values; `suggested_severity`/`suggested_priority` keep the rule output; `*_overridden` flags; changes logged in `review_event` with field/old/new/reason. Overrides carried to the same fingerprint in later runs of the same target app. Priority P0–P3 derived from the documented score for the suggestion. |
| R-5 | **Lifecycle**: Needs Review (OPEN), Accepted, Rejected, Needs Revision, Duplicate, Fixed (new), Reopened (new). "New/Recurring" is an occurrence flag, not a review status. Jira export never changes review status. |
| R-6 | **Personas/journeys become DB-managed** with immutable versions (edit ⇒ new version row), `active` flag, `source` SEED/USER. YAML seeds only missing keys or newer seed versions of unedited items. Runs keep their snapshot. No hard delete. |
| R-7 | **External sites**: new target policy — http(s) only, HTTPS required for non-local hosts unless `TARGET_ALLOW_HTTP=true`, DNS-resolved addresses must be public (loopback/private/link-local/CGNAT/metadata/multicast/ULA blocked) unless the host is on the explicit local-demo list. Navigation to other origins blocked (route + main-frame navigation check + final-URL check); sub-resources allowed only from public hosts. Modes: **Explore** (deterministic, bounded, links only, no form submission) and **Goal journey** (AI, tester-defined success criteria required). AI on non-synthetic content requires `AI_ALLOW_NON_SYNTHETIC=true` (free-tier data use). Password and payment fields are never filled on external targets; irreversible actions blocked by a default deny-list. |
| R-8 | **Reports**: OpenPDF (PDF) + Apache POI SXSSF streaming (XLSX). Formula-injection escaping. One "Export report" dropdown (PDF, Excel, Web page). |
| R-9 | **Evidence annotation** computed server-side from real metadata only: action target box (viewport space on the step screenshot) or element boxes captured at scan time (page space on a full-page evidence screenshot). Otherwise "location could not be pinpointed". |

## 3. Phases, deliverables, gates

| Phase | Deliverables | Gate (must pass) |
|---|---|---|
| 1 Baseline | This plan; baseline test results | Baseline recorded |
| 2 UI redesign | Design tokens, light/dark themes (no flash, persisted, OS default), app shell with one "New UX Test Run" action, QA wording, Overview with stored-data metrics only, Diagnostics page (admin) for service health | typecheck, vitest, manual check both themes |
| 3 Review & evidence | Severity/priority override API + UI + filters/sort, lifecycle (Fixed/Reopened), evidence annotation API + viewer (highlight, original, zoom), replay step summaries, finding-ID lookup & cross-run Issues page | backend tests for override persistence/independence, lookup; UI check |
| 4 Personas & journeys | CRUD/duplicate/activate APIs with validation + versioning; editors in UI; goal-journey type | persistence/validation tests; existing runs unaffected |
| 5 Reports | PDF/XLSX endpoints, dropdown | tests: content incl. overrides, empty report, special chars, formula escaping, missing evidence |
| 6 Auth | Spring Security, users table, login/logout UI, roles, admin user management, rate limit | MockMvc tests: 401 unauthenticated, 403 role, CSRF, logout invalidates |
| 7 Jira | Config, connection test, export/reuse/reconcile/relink, statuses in UI, review independence | test double: once-only create, reuse, reopen/reaccept, concurrency, ambiguous timeout, deleted link, 401/403, outage |
| 8 External sites | Target policy, preflight, Explore + Goal modes, redirect/IP protection | security tests: schemes, private IPs, metadata, redirect off-origin, blocked actions |
| 9 Final gate | Full regression, Docker clean start, dashboard axe scan + keyboard checks, docs, demo script | all suites green; DoD table in IMPLEMENTATION_STATUS.md |

Order note: auth (6) is implemented after UI/review work so earlier phases stay testable without login friction, but
**no network exposure changes before Phase 6** (ports stay on 127.0.0.1).

## 4. Requirement → implementation → test map

| Req | Implementation | Verification |
|---|---|---|
| 3.1/3.2 design + themes | `dashboard/src/theme.css`, `ThemeToggle`, inline pre-paint script in `index.html` | manual both themes; axe scan both themes |
| 3.3 wording | `labels.ts` mapping internal enums → QA labels | review of UI; vitest for label map |
| 3.4 Overview | `OverviewPage` uses `/api/dashboard/summary` (counts from DB) | API test |
| 3.5 navigation | App shell: single primary button; nav without "New evaluation" | manual |
| 4 severity/priority | `V2` migration, `ReviewService.changeClassification`, filters | `ReviewClassificationTest` |
| 5 annotations | `EvidenceAnnotator`, axe boxes + full-page shot in `ArrivalAnalysis` | test: box present for axe + action findings, absent for AI notes |
| 6 external sites | `TargetPolicy`, `ExplorePolicy`, `GoalPolicy`, preflight endpoint | `TargetPolicyTest`, redirect fixture test, explore run test |
| 7 personas/journeys | `CatalogService` (DB-backed), `CatalogController` CRUD, editors | `CatalogManagementTest` |
| 8 auth | `SecurityConfig`, `UserService`, `AuthController`, login page | `SecurityTest` (MockMvc) |
| 9 reports | `PdfReportWriter`, `XlsxReportWriter` | `ReportExportTest` |
| 10 ID search | `/api/findings/lookup`, Issues page search box, `/issues/UXF-…` deep link | test + manual |
| 11 replay text | `ReplayService` step view (plain action text, outcome, short explanation) | test on stored run |
| 12 Jira | `JiraClient`, `JiraExportService`, `jira_issue` table | `JiraExportTest` with `FakeJiraServer` |
| 13A–H | lifecycle, recurrence links, filters, dashboard a11y scan, preflight, rerun, audit history, demo onboarding | as listed per phase |

## 5. Risks

| Risk | Mitigation |
|---|---|
| Auth breaks scripts/tests | Service-level tests unaffected; MockMvc tests use `@WithMockUser`; `run-evaluation.ps1` logs in with session + CSRF |
| Jira search index lag after ambiguous create | NEEDS_RECONCILIATION state; search again after a cool-down before any create; never auto-retry create |
| External sites vary wildly (CAPTCHA, SPA, consent banners) | Honest outcomes (blocked/challenge/login wall detected), bounded explore, documented limits |
| DNS rebinding between our check and the browser | Documented residual risk; per-request host checks in route handler reduce it; container-level egress policy is roadmap |
| Scope size | Strict phase order; deferrals recorded in IMPLEMENTATION_STATUS.md |
