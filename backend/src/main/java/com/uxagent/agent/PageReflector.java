package com.uxagent.agent;

/**
 * Optional hook called when a run first reaches a page. The AI implementation asks the model for persona-specific
 * observations grounded in quotes from the page; the scripted implementation does nothing.
 */
public interface PageReflector {

    PageReflector NONE = (ctx, seq) -> { };

    void onPageArrival(RunContext ctx, int seq);
}
