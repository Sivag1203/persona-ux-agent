package com.uxagent.agent;

import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe per-run counters of model usage. */
public final class AiUsage implements RunExecutor.UsageReporter {

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger fallbacks = new AtomicInteger();
    private final AtomicInteger tokensIn = new AtomicInteger();
    private final AtomicInteger tokensOut = new AtomicInteger();

    public void call(int in, int out) {
        calls.incrementAndGet();
        tokensIn.addAndGet(Math.max(0, in));
        tokensOut.addAndGet(Math.max(0, out));
    }

    public void fallback() {
        fallbacks.incrementAndGet();
    }

    @Override
    public int llmCalls() {
        return calls.get();
    }

    @Override
    public int fallbacks() {
        return fallbacks.get();
    }

    @Override
    public int tokensIn() {
        return tokensIn.get();
    }

    @Override
    public int tokensOut() {
        return tokensOut.get();
    }
}
