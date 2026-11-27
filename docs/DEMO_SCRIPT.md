# Demo Script (target: 7 minutes + 3 minutes Q&A)

Status: Draft · 2026-11-27. Final timings set in Phase 7 rehearsal.

## Preconditions (checked 30 min before)
- `docker compose up` healthy; System Status all green; AI budget ≥ 40 calls left today.
- Evaluation **E-B** (Version B, J1, P1–P4) already run earlier today for the comparison (re-running live is optional).
- `AI_MODE=fixture` profile tested as fallback; switch is one env var + restart (~20 s).
- Browser zoom on presenter screen 125%; dashboard and demo shop in two tabs.

## Flow

| Time | Beat | Show | Say (key line) |
|---|---|---|---|
| 0:00 | **Problem** | One slide: "Feature works ✔ — user gives up ✘" | "Functional tests pass while real users hesitate, misread and abandon. We find that *before* release." |
| 0:40 | **Target app** | Pinecone Demo Shop, Version A; click through product → cart quickly | "A small fictional store with issues we planted and documented — so you can check whether we find them." |
| 1:10 | **Personas** | Personas page: Maya (cautious), Arun (200% zoom, keyboard-only), Sam (impatient), Lucía (non-native) | "Personas are enforced constraints, not prompts: Arun's agent *cannot* click — only Tab, Enter, Space." |
| 1:40 | **Live run** | New evaluation → Version A, J1, all four, AI-guided → Start; live grid shows steps ticking | "Real headless Chromium, real clicks. Gemini is consulted only at ambiguous points — every decision is labelled AI or scripted." |
| 2:40 | **Replay** | Open Maya's run: filmstrip; step where "Add to cart" gave no feedback, then cart shows quantity 2 | "Measured: no DOM change or announcement for 2 s, the persona retried, and the cart now holds two bottles." |
| 3:20 | **Keyboard evidence** | Arun's run: keyboard trace overlay — 40 Tab presses never reached "Apply promo code" | "Not an opinion: the trace shows every focus stop. WCAG 2.1.1, measured." |
| 3:50 | **Findings** | Findings list sorted by priority; filters; open top finding: evidence, tier, confidence, score breakdown, suggested fix | "Severity comes from a published rule table — the model can't inflate it. AI text cites the observation IDs it's based on." |
| 4:50 | **Review** | Accept 2, reject a heuristic one with reason, request revision on one; reload page | "The UX lead stays in control; every decision is in the audit trail." |
| 5:30 | **Before/after** | Compare E-A vs E-B: FIXED (contrast, labels, validation), PERSISTENT (missing alt, promo div), NEW (promo banner contrast) | "Version B fixed most issues — and introduced a new one, which we caught." |
| 6:20 | **Honesty & limits** | Report "Not covered" section; AI budget; fallback badge | "Automated checks don't prove accessibility; screen-reader testing still needs humans. We say so in the report." |
| 6:45 | **(Optional) Jira** | Dry-run preview of an accepted finding | "Accepted findings flow to the backlog." |
| 7:00 | Close | Architecture slide | "Deterministic where it must be reliable, AI where it adds understanding." |

## Fallbacks during the demo
| Problem | Action |
|---|---|
| Gemini 429 / slow | Runs continue in scripted fallback automatically; point at the "fallback" badge — it demonstrates the reliability design. |
| Live run slower than 1 min | Switch to an identical evaluation run 10 min before the demo (same config, timestamps visible). |
| Total failure of the stack | Recorded screen capture of a full rehearsal (made in Phase 7) — announce it as a recording. |

## Q&A preparation
- *How do you avoid hallucinated findings?* Observation-first pipeline; findings require stored evidence; AI citations validated; confidence capped for AI-only.
- *Is this a real disability simulation?* No — it enforces measurable constraints (zoom, keyboard-only, patience thresholds); we don't claim lived experience.
- *Cost?* ≤8 model calls per run by design; works on the free tier; scripted mode needs no AI.
- *Prompt injection?* Closed action set over current element refs, origin allowlist, no URL navigation, synthetic data only.
