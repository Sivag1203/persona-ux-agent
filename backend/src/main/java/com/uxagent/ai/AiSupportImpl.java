package com.uxagent.ai;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.uxagent.agent.ActionPolicy;
import com.uxagent.agent.AiUsage;
import com.uxagent.agent.PageReflector;
import com.uxagent.agent.PolicyFactory;
import com.uxagent.agent.ScriptedPolicy;
import com.uxagent.config.AiProperties;

/** Wires the Gemini-backed policy and reflector for AI-guided runs. */
@Component
class AiSupportImpl implements PolicyFactory.AiSupport {

    private final ModelGateway gateway;
    private final AiProperties props;

    AiSupportImpl(ModelGateway gateway, AiProperties props) {
        this.gateway = gateway;
        this.props = props;
    }

    @Override
    public ActionPolicy guidedPolicy(ScriptedPolicy scripted, AiUsage usage, UUID evaluationId, UUID runId) {
        return new AiGuidedPolicy(scripted, gateway, props, usage, evaluationId, runId);
    }

    @Override
    public ActionPolicy goalPolicy(AiUsage usage, UUID evaluationId, UUID runId, boolean external) {
        return new GoalPolicy(gateway, props, usage, evaluationId, runId, external);
    }

    @Override
    public PageReflector reflector(AiUsage usage, UUID evaluationId, UUID runId) {
        return new AiReflector(gateway, props, usage, evaluationId, runId);
    }
}
