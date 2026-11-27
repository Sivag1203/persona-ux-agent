package com.uxagent.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.uxagent.agent.AiUsage;
import com.uxagent.agent.PageReflector;
import com.uxagent.agent.RunContext;
import com.uxagent.browser.PageObservation.Element;
import com.uxagent.config.AiProperties;

/**
 * On the first visit to a milestone page, asks the model what could confuse or worry this persona. Every note must
 * quote text that really appears on the page; notes that fail this grounding check are discarded. Accepted notes are
 * stored as AI-tier observations (inference, capped confidence), clearly separate from measured evidence.
 */
public class AiReflector implements PageReflector {

    /** Calls kept in reserve for action choices, which matter more than reflections. */
    private static final int RESERVED_FOR_ACTIONS = 3;

    private final ModelGateway gateway;
    private final AiProperties props;
    private final AiUsage usage;
    private final UUID evaluationId;
    private final UUID runId;

    public AiReflector(ModelGateway gateway, AiProperties props, AiUsage usage, UUID evaluationId, UUID runId) {
        this.gateway = gateway;
        this.props = props;
        this.usage = usage;
        this.evaluationId = evaluationId;
        this.runId = runId;
    }

    @Override
    public void onPageArrival(RunContext ctx, int seq) {
        Set<String> milestonePages = ctx.journey.milestones().stream().map(m -> m.reached() == null ? null : m.reached().pageKey())
                .filter(p -> p != null).collect(Collectors.toSet());
        if (!milestonePages.contains(ctx.pageKey()) || !gateway.available()) {
            return;
        }
        if (usage.llmCalls() >= props.callsPerRun() - RESERVED_FOR_ACTIONS) {
            return;
        }
        String haystack = normalize(ctx.observation.text() + "\n" + ctx.observation.elements().stream()
                .map(e -> String.join(" ", nz(e.name()), nz(e.placeholder()))).collect(Collectors.joining("\n")));
        List<String> dropped = new ArrayList<>();
        var result = gateway.call(new ModelGateway.CallSpec("PAGE_REFLECTION", evaluationId, runId, seq, props.actionModel(),
                Prompts.SYSTEM, Prompts.reflection(ctx), usage, props.callsPerRun(), 0),
                Prompts.ReflectionReply.class, r -> {
                    if (r.notes() == null) {
                        return Optional.of("notes must be a list (possibly empty)");
                    }
                    if (r.notes().size() > 3) {
                        return Optional.of("at most 3 notes");
                    }
                    for (var n : r.notes()) {
                        if (n.issueType() == null || !Prompts.ISSUE_TYPES.contains(n.issueType())) {
                            return Optional.of("issueType must be one of " + Prompts.ISSUE_TYPES);
                        }
                    }
                    return Optional.empty();
                });
        if (!result.ok()) {
            return;
        }
        for (var n : result.value().notes()) {
            String quote = n.quote() == null ? "" : n.quote().trim();
            if (quote.isEmpty() || quote.length() > 200 || !haystack.contains(normalize(quote))) {
                dropped.add(quote);
                continue;
            }
            String explanation = truncate(nz(n.explanation()), 400);
            double conf = n.confidence() == null ? 0.4 : Math.max(0, Math.min(0.6, n.confidence()));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("issueType", n.issueType());
            data.put("quote", quote);
            data.put("explanation", explanation);
            data.put("modelConfidence", conf);
            data.put("model", result.model());
            data.put("promptVersion", Prompts.VERSION);
            data.put("title", "AI note (" + n.issueType().toLowerCase(Locale.ROOT).replace('_', ' ') + "): \"" + truncate(quote, 60) + "\"");
            if (result.value().thought() != null) {
                data.put("personaThought", truncate(result.value().thought(), 300));
            }
            ctx.evidence.record("AI-NOTE", "AI", ctx.pageKey(), "\"" + truncate(quote, 80) + "\"",
                    "AI inference for " + ctx.persona.name() + ": \"" + truncate(quote, 80) + "\" — " + explanation, data);
        }
        if (!dropped.isEmpty()) {
            ctx.evidence.record("AI-NOTE-REJECTED", "AI", ctx.pageKey(), null,
                    dropped.size() + " AI note(s) discarded because the quoted text does not appear on the page",
                    Map.of("quotes", dropped));
        }
    }

    static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll("[“”\"]", "").replaceAll("\\s+", " ").trim();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String truncate(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    static boolean unused(Element e) {
        return e == null;
    }
}
