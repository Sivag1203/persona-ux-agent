# Demo Script (target: 8 minutes + 3 minutes Q&A)

Updated 2026-11-28 for the product-refinement release. Timings are from local runs: a 4-persona scripted test run takes
about 40–60 s; AI-assisted about 60–90 s.

## Preconditions (30 minutes before)

- `.env` has your own `INITIAL_ADMIN_USERNAME` / `INITIAL_ADMIN_PASSWORD` (first start only) and optionally `GEMINI_API_KEY`.

```powershell
docker compose up -d --build
```
- Sign in at http://localhost:3000. Under **Administration** create two demo accounts: a *tester* (Tester role) and a
  *reviewer* (Reviewer role). **Administration → Service health** shows every check UP.
- Pre-run, so results exist even if the network fails (set `UXAGENT_USER` / `UXAGENT_PASSWORD` for a tester account):
  ```powershell
  .\scripts\run-evaluation.ps1 -Version A -Mode ai-guided -Api http://localhost:3000
  ```
  ```powershell
  .\scripts\run-evaluation.ps1 -Version B -Mode scripted -Api http://localhost:3000
  ```
- Browser tabs: dashboard (signed in as the reviewer), http://localhost:8081/a/product.html?id=bottle.
- Optional: Jira configured and **Administration → Jira integration → Test connection** OK. Without Jira credentials,
  skip the Jira beat and say it is tested against a fake Jira server only.

## Flow

| Time | Beat | Show | Say |
|---|---|---|---|
| 0:00 | Problem | Title slide | "Functional tests pass while real people hesitate, misread and give up. We find that before release — with evidence." |
| 0:40 | Overview | **Overview**: issues awaiting review, open P0/P1, recent runs; toggle **light/dark** | "This is what needs a QA lead's attention — counted from stored results, not guessed." |
| 1:00 | Target | Demo shop A: click **Add to cart** (nothing visible happens) | "A fictional store with documented planted issues, so you can check whether we find them." |
| 1:20 | Personas | **Personas**: Maya, Arun (200 % zoom, keyboard only); **Edit** shows the limits; **Duplicate** | "Personas are enforced constraints, editable and versioned. Earlier test runs keep the version they used." |
| 1:50 | Live run | **New UX test run** → Pinecone Demo Shop — A → *Test a journey* → Purchase → four personas → **AI-assisted** → *Check configuration* → **Start UX test** | "Real headless Chromium. Gemini is asked only when several controls could fit; its choice is validated before it runs." |
| 2:50 | Replay | Maya → **Replay steps** → step 3 "Click 'Add to cart' — No response", screenshot with the button highlighted | "Plain language: what she did, what happened. The highlight is where the browser measured the button." |
| 3:20 | Issue | **Issues** → search `UXF-8` → *No confirmation after clicking the “Add to cart” button*: what happened, why it matters, expected behaviour (plain English), **Technical details** (rule, element, pages) folded away, evidence with highlight, **Enlarge**, **Show original screenshot** | "Every issue is backed by stored evidence. If we cannot pinpoint the location, we say so instead of drawing a box." |
| 4:10 | Classify & review | Change **Priority** P1 → P2 with a reason (✎ appears, History shows it); **Accept** with a comment | "Severity is how bad it is for users; priority is how urgently to fix it. Rules suggest both; the reviewer decides, and every change is audited." |
| 4:50 | Jira | **Export to Jira** → the panel shows the linked issue key; the same issue in the B run's issue list points to the same Jira issue once accepted and exported | "Each issue has a correlation key, claimed in the database and searched in Jira before creating — retries and recurrences never duplicate." |
| 5:20 | Website | **New UX test run** → *Website address* `https://example.com` → **Explore the site** → *Check configuration*; then try `https://169.254.169.254/` (cloud metadata address) → refused with a reason | "Any public site, safely: private addresses and redirects to them are refused, nothing irreversible is clicked, no passwords are typed." |
| 6:00 | Before/after | **Compare**: A vs B — NEW, PERSISTENT, FIXED | "Version B fixed most issues and introduced two new ones — caught. 'Fixed' is only claimed if the same persona revisited the page." |
| 6:40 | Report | Test run → **Export report** → PDF and Excel | "Ready for people who never open the tool. The spreadsheet is safe to open: cell formulas are neutralised." |
| 7:20 | Honesty & close | PDF "Not covered" section; architecture slide | "Automated checks don't prove accessibility; screen readers still need humans. Deterministic where reliability matters, AI where judgement helps, evidence everywhere." |

## Fallbacks

| Problem | Action |
|---|---|
| Gemini quota/429 or slow | The run continues with labelled rule-based fallback; point at it as the reliability design, or show the pre-run AI test run. |
| Live run slower than ~90 s | Open the pre-run test run of the same configuration. |
| Network down | Use deterministic rules (no external calls); skip the website and Jira beats. |
| Jira not configured | Show the Jira panel's "not configured" message and the automated test list (`JiraExportTest`). |
| Stack fails | `docker compose up -d` again (≈ 30 s with built images); worst case, show the pre-generated PDF. |

## Q&A preparation

- *How do you avoid hallucinated findings?* Issues come only from stored observations. AI page notes must quote page text;
  AI explanations must cite that issue's observation ids. AI-only issues are Low severity with confidence ≤ 0.6.
- *Prompt injection?* The product page contains a hostile review addressed to AI agents. Page text is wrapped as untrusted
  data; the model can only pick elements it was offered; the validator blocks forbidden names and other sites.
- *Can it test our real site?* Yes for public HTTPS pages without sign-in. Private addresses are refused by design; sign-in
  flows are not supported (passwords are never typed). AI on real sites needs an explicit opt-in because of free-tier data terms.
- *Duplicate Jira tickets?* Database claim on a correlation key, Jira label search before create, reconciliation after
  timeouts. Verified live on Jira Cloud (create, repeat, later-run reuse, label search after the local link was lost) and against a fake Jira server for failure cases.
- *Is this a disability simulation?* No. It enforces measurable constraints and documents what it cannot simulate.
- *Cost?* ≤ 8 model calls per scripted-journey run (25 for goal runs); free tier allows 500/day for Flash-Lite. Deterministic mode needs no AI.
