package com.uxagent.agent;

import com.uxagent.browser.ActionResult;

/** Chooses the next action. Implementations never touch the browser; the run loop validates and executes. */
public interface ActionPolicy {

    Decision decide(RunContext ctx);

    void onResult(Decision decision, ActionResult result, RunContext ctx);

    /** Short label shown in the UI and report, e.g. "Scripted policy — no AI". */
    String label();
}
