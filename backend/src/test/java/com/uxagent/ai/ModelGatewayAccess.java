package com.uxagent.ai;

/** Test access to package-private helpers. */
public final class ModelGatewayAccess {

    private ModelGatewayAccess() {
    }

    public static String wrap(String text, Class<?> type) {
        return ModelGateway.wrapBareArray(text, type);
    }

    public static String strip(String text) {
        return ModelGateway.stripFences(text);
    }
}
