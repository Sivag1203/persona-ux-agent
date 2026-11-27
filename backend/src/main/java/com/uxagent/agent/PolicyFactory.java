package com.uxagent.agent;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.uxagent.catalog.JourneyDefinition;
import com.uxagent.config.AiProperties;

/** Builds the policy, page reflector and usage counters for one run according to the journey type and evaluation mode. */
@Component
public class PolicyFactory {

    public record Policies(ActionPolicy policy, PageReflector reflector, AiUsage usage) {
    }

    private final AiSupport ai;

    public PolicyFactory(AiSupport ai) {
        this.ai = ai;
    }

    public Policies create(String mode, UUID evaluationId, UUID runId) {
        return create(mode, null, false, evaluationId, runId);
    }

    public Policies create(String mode, JourneyDefinition journey, boolean external, UUID evaluationId, UUID runId) {
        AiUsage usage = new AiUsage();
        boolean aiMode = AiProperties.MODE_AI_GUIDED.equals(mode);
        PageReflector reflector = aiMode ? ai.reflector(usage, evaluationId, runId) : PageReflector.NONE;
        if (journey != null && journey.exploreJourney()) {
            return new Policies(new ExplorePolicy(journey.maxPages() == null ? 6 : journey.maxPages()), reflector, usage);
        }
        if (journey != null && journey.goalJourney()) {
            return new Policies(ai.goalPolicy(usage, evaluationId, runId, external), reflector, usage);
        }
        ScriptedPolicy scripted = new ScriptedPolicy();
        if (aiMode) {
            return new Policies(ai.guidedPolicy(scripted, usage, evaluationId, runId), reflector, usage);
        }
        return new Policies(scripted, PageReflector.NONE, usage);
    }

    /** Implemented by the ai package; kept as an interface so the agent package does not depend on Spring AI. */
    public interface AiSupport {
        ActionPolicy guidedPolicy(ScriptedPolicy scripted, AiUsage usage, UUID evaluationId, UUID runId);

        ActionPolicy goalPolicy(AiUsage usage, UUID evaluationId, UUID runId, boolean external);

        PageReflector reflector(AiUsage usage, UUID evaluationId, UUID runId);
    }
}
