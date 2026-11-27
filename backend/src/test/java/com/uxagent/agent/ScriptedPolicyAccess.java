package com.uxagent.agent;

import java.util.List;

import com.uxagent.browser.PageObservation.Element;
import com.uxagent.catalog.JourneyDefinition;

/** Test access to package-private helpers. */
public final class ScriptedPolicyAccess {

    private ScriptedPolicyAccess() {
    }

    public static int matchTarget(Element e, List<JourneyDefinition.Target> targets) {
        return ScriptedPolicy.matchTarget(e, targets);
    }

    public static String chooseOption(List<String> options, String wanted) {
        return ScriptedPolicy.chooseOption(options, wanted);
    }
}
