package com.uxagent.ai;

/** Minimal text-in/text-out model boundary. Implemented by Gemini (Spring AI) and by deterministic fakes in tests. */
public interface ModelClient {

    record ModelRequest(String model, String system, String user, double temperature, int maxOutputTokens) {
    }

    record ModelReply(String text, int tokensIn, int tokensOut, String model) {
    }

    /** Failure categories the gateway reacts to differently. */
    enum FailureKind {
        AUTH, RATE_LIMITED, MODEL_UNAVAILABLE, TIMEOUT, ERROR
    }

    final class ModelException extends RuntimeException {
        private final FailureKind kind;

        public ModelException(FailureKind kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
        }

        public FailureKind kind() {
            return kind;
        }
    }

    boolean available();

    ModelReply complete(ModelRequest request);
}
