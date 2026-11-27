# Implementation Status

Last updated: 2026-11-28 (product-refinement phase). Every result below was observed in this environment (Windows 10,
Docker Desktop 4.100.1, JDK 21.0.13, Node 24.14). Nothing is reported as passing unless it was run.

## Current phase

**Product refinement, QA usability, authentication and Jira — complete, with the limits listed below.** The plan and
requirement mapping are in [`PRODUCT_REFINEMENT_PLAN.md`](PRODUCT_REFINEMENT_PLAN.md); decisions D-24 … D-31 in
[`DECISIONS.md`](DECISIONS.md). The MVP record (phases 0–7) is kept at the end of this file.

**Jira verified live** on 2026-11-28 against Jira Cloud (project KAN) — see *Live Jira verification*. Jira failure cases
(timeouts, deleted issues, auth errors) and Data Center were exercised only against a fake Jira server.

**Not verified live:** a test run against a real external website (policy, redirect and restriction behaviour are
covered by automated tests against local servers).

## Requirements completed

| Requirement | Status | Where |
|---|---|---|
| Flat Hexaware-inspired design, red accent, no logos | Done (brand values not verified against an official source — D-30) | `dashboard/src/styles.css` |
| Light and dark themes, persisted, OS default, no flash | Done; checked on all main pages in the in-app browser | `index.html` pre-paint script, `ThemeToggle` |
| QA-friendly wording | Done ("UX test run", "Issues", "Needs review", plain replay text) | `labels.ts`, `RuleCatalog.shortText`, `ReplayService` |
| Overview without system status; stored-data metrics only | Done (system health moved to Administration) | `OverviewService`, `OverviewPage` |
| One "New UX test run" entry point | Done (header button; legacy routes redirect) | `App.tsx` |
| Human-editable severity (Critical–Low) and priority (P0–P3), independent, audited, preserved across reruns | Done; verified in the UI (P1 → P2 persisted after reload with history entry; back to P1 cleared the override) | V2, `ReviewService.classify`, `FindingAggregator` carry-over |
| Annotated evidence: highlight only measured locations; original view; enlarge | Done; "could not be pinpointed" otherwise | `EvidenceAnnotator`, `Annotations`, `EvidenceViewer.tsx` |
| Concise replay language | Done | `ReplayService`, `ReplayPage` |
| Issue search by ID (`28`, `uxf-28`, `UXF-0028`) | Done | `FindingStore.normalizePublicId`, `/api/findings/lookup` |
| Test any website by URL: Explore and Journey/goal modes | Done (goal mode needs Gemini + `AI_ALLOW_NON_SYNTHETIC`) | `TestRunService`, `ExplorePolicy`, `GoalPolicy` |
| SSRF/egress protections, redirect revalidation, irreversible actions blocked, synthetic data, no passwords | Done (residual: DNS rebinding — see below) | `TargetPolicy`, `BrowserSession`, `ActionValidator` |
| Persona and journey management: CRUD, duplicate, activate/deactivate, versioned | Done | `CatalogService`, `CatalogController`, `PersonasPage`, `JourneysPage` |
| Spring Security, roles TESTER / REVIEWER / ADMIN, secure first user, rate limiting, CSRF, logout | Done | `auth/*`, V3 |
| PDF and XLSX through one "Export report" menu, formula-injection escaping | Done; both downloaded from the running stack (PDF 1.2 MB, XLSX 17 KB, correct content types) | `ReportExporter`, `TestRunPage` |
| Jira export with duplicate prevention (correlation key, DB uniqueness, claim, search-before-create, ambiguous-timeout reconciliation, review-state independence) | Done; verified live on Jira Cloud (create, reuse, cross-run reuse, label search); failure cases against a fake Jira only | `integration/jira/*`, V5 |
| Optional: lifecycle (Fixed, Reopened), cross-run recurrence, filters, rerun, audit history, preflight | Done | `ReviewService`, `FindingAggregator`, `IssuesPage`, `TestRunService.preflight` |
| Optional: dashboard accessibility scan | Done manually (axe-core in the in-app browser, both themes); not an automated test | see *Verification* |
| Optional: onboarding | Partial: empty states and page leads explain each area; no guided tour | — |

## Follow-up changes (2026-11-28, after the push)

| Change | How |
|---|---|
| Sign out returned to nothing — the app stayed on screen | Sign-out now does a full page load to `/` (sign-in page, no previous user's data in memory). The "session expired" path uses a local flag, because clearing the query cache detached the query the page was observing |
| Plain-language issue text for manual testers, all issue types | `IssueWriter` writes title, *What happened*, *Why it matters* and *Expected behaviour* from the recorded evidence (element HTML from axe-core, field names, messages, pages, personas); e.g. `<button class="banner-close">` → "the close button on the banner". *Suggested fix* is renamed *Expected behaviour* in the dashboard, PDF, Excel, HTML report, Jira issues and the AI prompt (the internal field name `suggestedFix` is kept) |
| Technical details kept separately | New `technical_details` column (V7): rule, check, affected elements, pages, WCAG, personas, raw observations. Shown folded under the issue text, as its own Excel column, in PDF/HTML reports and as a code block in Jira |
| Existing issues | Rewritten once at startup from their stored evidence (`IssueTextBackfill`); text a reviewer revised is kept. Detection, grouping, severity, priority, status and history are unchanged |

## Files changed in this phase

- **Backend, new:** `auth/` (SecurityConfig, AuthController, UserService, LoginThrottle), `integration/jira/`
  (JiraProperties, JiraClient, JiraExportService), `overview/OverviewService`, `target/TargetPolicy`,
  `agent/Annotations`, `agent/ExplorePolicy`, `ai/GoalPolicy`, `evaluation/ReplayService`, `evaluation/TestRunService`,
  `findings/EvidenceAnnotator`, `report/ReportExporter`, `web/CatalogController`, `web/CurrentUser`,
  `web/JiraController`, migrations V2–V6, `catalog/journeys/explore.yaml`.
- **Backend, changed:** ActionValidator, ArrivalAnalysis, PolicyFactory, RunExecutor, ScriptedPolicy, AiSupportImpl,
  BrowserSession, PageObservation, CatalogService, JourneyDefinition, AiProperties, EvaluationService, EvaluationStore,
  FindingAggregator, FindingStore, RuleCatalog, ReviewService, TargetService, ApiController, FindingController,
  `application.yaml`, `observe.js`, `keyboard.js`, journey YAMLs (version bumps), `pom.xml`.
- **Backend tests:** new SecurityAndReviewTest, CatalogExternalAndReportTest, JiraExportTest, FakeJiraServer; updated
  AgentEndToEndTest, DemoSiteServer, RulesUnitTest, TestData.
- **Dashboard:** new `auth.tsx`, `labels.ts`, `EvidenceViewer.tsx`, pages Admin, IssueDetail, Issues, Journeys,
  NewTestRun, Personas, Replay, TestRun, TestRuns; rewritten App, api, components, styles, Overview, Compare; removed
  the MVP pages (Catalog, Evaluation, FindingDetail, Findings, NewEvaluation, ReviewPanel, RunReplay).
- **Other:** `docker-compose.yml`, `.env.example`, `scripts/run-evaluation.ps1`, README and docs.

## Verification (commands executed and actual outcomes)

| Command / check | Outcome |
|---|---|
| `backend> mvnw test` (after the last code change) | **78 tests, 0 failures, 0 errors** — ActionValidatorTest 10, AgentEndToEndTest 12, AiGuidedModeTest 3, BackendApplicationTests 1, CatalogExternalAndReportTest 11, ErrorResponsesOverHttpTest 4, IssueWriterTest 5, JiraExportTest 8, RulesUnitTest 15, SecurityAndReviewTest 9 |
| `dashboard> npx tsc -b --noEmit` | exit 0 |
| `dashboard> npx vitest run` | **14 tests passed** (2 files) |
| `docker compose -p uxagent-final up -d --build` (fresh volumes, earlier in this phase) | all 4 services healthy in 208 s; first administrator created from env |
| Scripted purchase A and B, 4 personas each (Docker) | **A 4/4, B 4/4 completed** (22 issues on A) |
| After the final backend rebuild (allow-list fix, V6): preflight on the running stack | `http://localhost:5432`, `http://127.0.0.1:8080/…`, `http://demo-app:8080` refused; `http://demo-app:8081/a/` allowed; `https://169.254.169.254` refused as private/reserved; plain http refused |
| After the final rebuild: scripted purchase, Version A, 1 persona | SUCCEEDED, 4/4 checkpoints, 19 steps |
| UI in the in-app browser (Docker, signed in as a temporary test account `ui.check`, created through the admin API and disabled afterwards) | Overview (no system status), Issues, Issue detail (highlight on the measured "Add to cart" button, Enlarge dialog with Escape and focus return, Show original), classification override + audit, Test run, Export menu, Replay, Personas editor, Journeys, Administration — in light and dark |
| Dashboard axe-core 4.14.1 scan, 11 pages × 2 themes, WCAG 2.0–2.2 A/AA tags | Before fixes: `label-content-name-mismatch` on the brand link (all pages) and `color-contrast` on highlight labels in dark theme (issue page). Both fixed; re-scan of the rebuilt dashboard: **0 violations on all 22 page/theme combinations**, and 0 on the sign-in page in both themes. axe finds only machine-detectable problems; this is not a full WCAG audit |
| Keyboard (spot checks) | Tab moves through the page with a visible 3 px focus outline on the elements checked; the evidence dialog closes with Escape and returns focus to its button. Not a full keyboard audit |
| Secret scan of staged files before commit | see commit record below |

### Defects found during verification and fixed

| Defect | Fix |
|---|---|
| Journey goal text stored and returned as `false` (Jackson read `isGoal()` as the `goal` property) — goal runs would have sent "false" to the model; the New test run form showed "Explore the site —" | Helpers renamed (`goalJourney()`/`exploreJourney()`), migration V6 removes corrupted values and re-seeds shipped journeys, regression test added (D-31). In-place upgrade of the existing Docker database: V6 applied, all 4 shipped journeys re-seeded with their goal text, 16 old run snapshots cleaned; the New test run form now shows the goals |
| Inside Docker, `http://localhost:<any port>` was accepted as a "local demo target" (bare `localhost`/`127.0.0.1` on the allow-list; inside the container that is the backend itself) — an SSRF path for signed-in testers | Allow-list entries are now `host:port`; Docker allows only `demo-app:8081`, local development `localhost:8081`/`127.0.0.1:8081`; unit test added. Found by checking preflight messages against the running stack |
| Every dashboard `PUT` (persona/journey edits, user changes) returned 403 "Invalid CORS request" behind the nginx proxy: CORS allowed only GET/POST/DELETE. MockMvc tests send no `Origin`, so they missed it | PUT added; regression test with an `Origin` header (fails with 403 without the fix, verified); `PUT /api/admin/users/{id}` returns 200 on the rebuilt stack |
| `/api/auth/me` listed Spring Security 7's `FACTOR_PASSWORD` authority as a role (shown in the user menu) | Only `ROLE_*` authorities are returned; test asserts it |
| **Every API error (400 validation, 404, 409 conflict) reached the browser as an empty 403**, so the dashboard showed "You do not have permission to do this." instead of the real message. `ResponseStatusException` was forwarded to `/error`, which the security rules denied. MockMvc never performs that forward, so the tests could not see it (found during the live Jira check) | ProblemDetail responses enabled (`spring.mvc.problemdetails.enabled`) and the ERROR dispatch permitted; new `ErrorResponsesOverHttpTest` against a real embedded server (3 of 4 tests fail without the fix — verified) |
| Every repeated Jira export added a history entry "changed jira from null to KEY" | History is recorded once per link per issue; test asserts a single entry |
| Explore journey listed in the journey dropdown and labelled "Scripted journey" | Filtered from the journey list (it is the Explore mode); labelled "Explore journey" |
| All personas abandoned at the start page in Docker after the redirect hardening | Chromium Private Network Access: demo targets resume navigation normally (D-29) |
| Brand link accessible name mismatch; dark-theme highlight label contrast 3.2:1 | Visible name used; fixed label colour (≥ 4.5:1) |
| Raw Playwright `ERR_BLOCKED_BY_CLIENT` shown for blocked start redirects | Friendly message naming the blocked destination |
| `JIRA_AUTH` not passed through Compose; Compose comment still said "no authentication" | Fixed |

## Security controls (summary — details in SECURITY_AND_PRIVACY.md)

Session authentication with roles and per-route checks; unknown routes denied; BCrypt(12), minimum 12 characters; no
default password (first admin only from env when no account exists); login throttle 5 failures → 15 min; session id
rotation; CSRF cookie token; logout invalidation; reviewer identity from the principal; secrets never returned by the
API or sent to the browser; external-website URL/DNS policy with hop-by-hop redirect checks; irreversible actions and
sensitive fields refused; synthetic data only; AI on real sites opt-in; XLSX formula escaping; localhost-only ports.

## Jira duplicate-prevention strategy and edge cases

Correlation key `uxa-` + sha256(app | journey | fingerprint)[0..20] (same in Java and the V5 backfill), primary key of
`jira_issue` and a Jira label. Export: insert-claim → label search → link (reused) or create → LINKED.

| Edge case | Behaviour | Fake Jira test | Live Jira Cloud |
|---|---|---|---|
| Repeated clicks | Existing link returned after checking the issue still exists | yes | yes (KAN-1 returned) |
| Concurrent exports | One claim wins; others see PENDING or LINKED; exactly one create | yes (8 threads, first export) | 5 parallel exports of an already linked issue → all KAN-1 (first-export race not tried live) |
| Reopen and re-accept | Same key → existing link; no new issue | yes | — |
| Same problem in a later run | Same key → reuses the issue | yes | yes (UXF-0036 → KAN-1) |
| Local link lost after a create (crash, restore) | Label search finds the issue → linked as reused | yes | yes (found KAN-1 by label in 0.7 s; no KAN-2) |
| Create times out / 5xx (ambiguous) | NEEDS_RECONCILIATION; next attempt searches first (30 s cooldown for search-index lag) | yes | no |
| Search index lag longer than the cooldown | **Residual risk**: a duplicate is possible; the label identifies it | no | no |
| Stale PENDING claim (crashed process) | Taken over after 2 min | no (logic only) | no |
| Linked issue deleted in Jira | INVALID_LINK; only an explicit Re-link searches/creates again | yes | no (would require deleting a real issue) |
| Auth, permission, outage errors | FAILED with an understandable reason; nothing created | yes | no |
| Review status | Export never changes it; only ACCEPTED/FIXED can be exported | yes | yes (OPEN issue → 409 "Only accepted issues…") |

### Live Jira verification (2026-11-28, Jira Cloud, project KAN)

| Step | Result |
|---|---|
| Administration → Test connection | "Connected as <account>; project KAN is accessible." |
| Export UXF-0008 while still *Needs review* | 409 "Only accepted issues can be exported to Jira (current status: OPEN)" (after the error-response fix below) |
| Accept UXF-0008, export | **KAN-1 created** (≈ 2.6 s), state LINKED, link shown on the issue page, history entry "Created Jira issue KAN-1" |
| Export again; then 5 parallel exports | All return KAN-1; nothing created |
| Same problem from a later run (UXF-0036), accept + export | Linked to KAN-1 |
| Delete the local `jira_issue` row, export again | Jira label search found KAN-1 → linked as REUSED; no KAN-2 |
| Result in Jira | Exactly one issue (KAN-1) was created by this verification. Its rendered content was not inspected in the Jira UI by me |

## External-website capabilities and limits

- Public HTTPS sites (HTTP with `TARGET_ALLOW_HTTP`), Explore (deterministic, same-site links, never submits) and goal
  journeys (AI, success criteria, page and call budgets).
- Refused: private/local/reserved addresses, user-info URLs, redirects off-site or to private addresses, CAPTCHA pages.
- **Residual risk:** DNS rebinding between our resolution and Chromium's own; no container egress policy configured.
- Not supported: sites requiring sign-in; file uploads; multi-domain journeys (e.g. third-party checkout).
- Demo targets use normal navigation (D-29); the hop-by-hop fetch is used for external targets only.

## Known limitations and deferred items

- Jira failure cases (timeouts, deleted issues, auth) and Data Center verified against a fake server only; no Jira status
  sync back into the app; screenshots not attached to Jira.
- No bulk review actions; no CSV export (PDF/XLSX/HTML/JSON exist).
- No automated Playwright E2E or axe test of the dashboard (the scan was run by hand).
- No sign-in support for external websites; no OIDC/MFA; login throttle in memory per instance.
- Goal text of journeys created by users before migration V6, and of older run snapshots, could not be recovered.
- Chromium only; no screen-reader simulation; zoom approximated by viewport + device scale factor.
- AI page notes can be subjective (labelled AI, Low severity, reviewers can reject).

---

## MVP record (phases 0–7, 2026-11-28)

| Phase | Status |
|---|---|
| 0 Discovery & specification, 0.5 Environment, 1 Foundation, 2 Scripted journey, 3 Friction & a11y, 4 AI-guided, 5 Review & reporting, 6 Journeys & comparison, 7 Hardening | Done |

MVP results observed then: 36 backend tests passing; clean Compose start in 107 s; scripted purchase A 4/4 (22 findings)
and B 4/4; AI-guided purchase A 4/4 with live Gemini (16 run calls, 0 fallbacks); comparison A → B NEW 3 / PERSISTENT 3 /
FIXED 19; register + support 16/16; all 18 planted purchase-journey issues on A detected; review persistence, cancel and
HTML report verified. MVP defects fixed then: PostgreSQL 18 time-zone rejection (UTC), Jackson 3 primitives in YAML,
keyboard submit counting, placeholder-only labels, per-page axe selector duplicates, AI "Add to cart" loop, RPM-limiter
fallbacks, bare JSON arrays from Gemini, JDK 25 in the Playwright image.
