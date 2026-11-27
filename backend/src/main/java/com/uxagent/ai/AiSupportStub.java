package com.uxagent.ai;

import java.util.UUID;

import com.uxagent.agent.ActionPolicy;
import com.uxagent.agent.AiUsage;
import com.uxagent.agent.PageReflector;
import com.uxagent.agent.PolicyFactory;
import com.uxagent.agent.ScriptedPolicy;

/** Temporary placeholder until the Gemini integration lands (Phase 4). Not a Spring bean once replaced. */
@org.springframework.stereotype.Component
class AiSupportStub implements PolicyFactory.AiSupport {

    @Override
    public ActionPolicy guidedPolicy(ScriptedPolicy scripted, AiUsage usage, UUID evaluationId, UUID runId) {
        return scripted;
    }

    @Override
    public PageReflector reflector(AiUsage usage, UUID evaluationId, UUID runId) {
        return PageReflector.NONE;
    }
}
