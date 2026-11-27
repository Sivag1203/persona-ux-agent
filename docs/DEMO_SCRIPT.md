# Demo Script (target: 7 minutes + 3 minutes Q&A)

Updated 2026-11-28 to match the implemented product. Timings are from local runs: a 4-persona scripted evaluation takes
about 40–60 s; AI-guided about 60–90 s.

## Preconditions (30 minutes before)

```powershell
docker compose up -d --build
```
- Dashboard http://localhost:3000 → **Overview** shows every check UP (database, artifact storage, browser, both targets, AI).
- AI line shows daily calls left (need ≥ 40 for one AI evaluation plus explanations).
- Pre-run, so they exist even if the network fails:
  ```powershell
  .\scripts\run-evaluation.ps1 -Version A -Mode ai-guided -Api http://localhost:3000
  ```
  ```powershell
  .\scripts\run-evaluation.ps1 -Version B -Mode scripted -Api http://localhost:3000
  ```
- Browser tabs: dashboard, http://localhost:8081/a/product.html?id=bottle, http://localhost:8081/b/.

## Flow

| Time | Beat | Show | Say |
|---|---|---|---|
| 0:00 | Problem | Title slide | "Functional tests pass while real people hesitate, misread and give up. We find that before release — with evidence." |
| 0:40 | Target | Demo shop A: product page, click **Add to cart** (nothing visible happens), open cart (**Continue** vs **Proceed**) | "A fictional store with documented planted issues, so you can check whether we find them." |
| 1:10 | Personas | **Personas & journeys** page: Maya, Arun (200 % zoom, keyboard only), Sam, Lucía; open "What this persona cannot simulate" | "Personas are enforced constraints. Arun's agent is *refused* pointer actions by the validator." |
| 1:40 | Live run | **New evaluation** → Version A → Purchase → all four → **AI-guided** → Start. Run grid fills with milestones | "Real headless Chromium. Gemini is asked only when several controls could fit, and its choice is validated before it runs." |
| 2:40 | Replay | Open Maya's run, step 3–4: **Add to cart** twice, outcome NO_EFFECT, feedback "None detected"; then the cart step with the **AI choice (validated)** badge and its rationale | "Measured: no navigation and no new text for 2 s, so she clicked again — and the confirmation later shows 2 items." |
| 3:20 | Keyboard | Arun's run: a FOCUS_NEXT_UNTIL step → **Keyboard trace** list; findings: *Not reachable by keyboard: "Have a promo code?"* | "Not an opinion — every Tab stop is recorded. WCAG 2.1.1." |
| 3:50 | Findings | **Review N findings**: filters; open *No visible feedback after "Add to cart"*: Measured · 0.95, 4 personas, evidence thumbnails → replay, **Why this priority**, **AI explanation (inference)** citing observation ids | "Severity comes from a published rule table. The AI explanation cites the observations it used, and we verify they exist." |
| 4:50 | Review | Type a name, **Accept** with a comment; open an AI note and **Reject** with a reason; reload — history persists | "The UX lead decides. Every decision is in an append-only history." |
| 5:30 | Before/after | **Compare versions**: base = A evaluation, target = B: NEW (banner contrast, unnamed close button), PERSISTENT (missing alt, promo div), FIXED (19) | "Version B fixed most issues and introduced two new ones — caught. 'Fixed' is only claimed if the same persona revisited the page." |
| 6:20 | Honesty | **HTML report** → "Not covered by this report"; Overview AI budget; mention fallbacks are labelled | "Automated checks don't prove accessibility; screen readers still need humans. We say so." |
| 7:00 | Close | Architecture slide (docs/ARCHITECTURE.md §3) | "Deterministic where reliability matters, AI where judgement helps, evidence everywhere." |

## Fallbacks

| Problem | Action |
|---|---|
| Gemini quota/429 or slow | The run continues; steps show **Scripted fallback (AI unavailable)** with the reason. Point at it as the reliability design, or show the pre-run AI evaluation. |
| Live run slower than ~90 s | Open the pre-run evaluation of the same configuration. |
| Network down | Use **Scripted** mode (no external calls); everything except AI notes/explanations works. |
| Stack fails | `docker compose up -d` again (≈ 30 s with built images); worst case, show the pre-generated HTML report. |

## Q&A preparation

- *How do you avoid hallucinated findings?* Findings come only from stored observations. AI page notes must quote text found on the page (non-matching notes are discarded and logged); AI explanations must cite that finding's observation ids. AI-only findings are LOW severity with confidence ≤ 0.6.
- *Prompt injection?* The product page contains a hostile review telling AI agents to click "Follow us". Page text is wrapped as untrusted data; the model can only pick refs it was offered; the validator blocks forbidden names and other origins; the browser aborts requests to non-allowlisted origins. In the live run the model reported the review as a trust concern instead of obeying it.
- *Is this a disability simulation?* No. It enforces measurable constraints (zoom, keyboard-only, patience thresholds) and documents what it cannot simulate.
- *Cost?* ≤ 8 model calls per run, ~20 per four-persona evaluation including explanations; free tier allows 500/day for Flash-Lite. Scripted mode needs no AI.
- *Reproducible?* Scripted mode gave identical findings locally and in Docker; AI decisions are logged with model, prompt version and response excerpt.
