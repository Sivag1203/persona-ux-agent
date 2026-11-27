package com.uxagent.ai;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeoutException;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.google.genai.errors.ApiException;

/**
 * Gemini through Spring AI's Google GenAI integration (Gemini Developer API, selected by setting an API key).
 * Requests JSON responses; parsing and validation happen in {@link ModelGateway}.
 */
@Component
public class GeminiModelClient implements ModelClient {

    private final ObjectProvider<ChatModel> chatModel;
    private final Environment env;

    public GeminiModelClient(ObjectProvider<ChatModel> chatModel, Environment env) {
        this.chatModel = chatModel;
        this.env = env;
    }

    @Override
    public boolean available() {
        return !env.getProperty("spring.ai.google.genai.api-key", "").isBlank() && chatModel.getIfAvailable() != null;
    }

    @Override
    public ModelReply complete(ModelRequest req) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null) {
            throw new ModelException(FailureKind.MODEL_UNAVAILABLE, "No chat model configured", null);
        }
        GoogleGenAiChatOptions options = GoogleGenAiChatOptions.builder()
                .model(req.model())
                .temperature(req.temperature())
                .maxOutputTokens(req.maxOutputTokens())
                .responseMimeType("application/json")
                .build();
        try {
            ChatResponse response = model.call(new Prompt(List.of(new SystemMessage(req.system()), new UserMessage(req.user())), options));
            String text = response.getResult() == null || response.getResult().getOutput() == null ? null
                    : response.getResult().getOutput().getText();
            if (text == null || text.isBlank()) {
                throw new ModelException(FailureKind.ERROR, "Empty model response", null);
            }
            var usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
            int in = usage == null || usage.getPromptTokens() == null ? 0 : usage.getPromptTokens();
            int out = usage == null || usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();
            String usedModel = response.getMetadata() == null || response.getMetadata().getModel() == null ? req.model()
                    : response.getMetadata().getModel();
            return new ModelReply(text, in, out, usedModel);
        } catch (ModelException e) {
            throw e;
        } catch (RuntimeException e) {
            throw classify(e);
        }
    }

    /** Maps SDK/HTTP failures to categories without leaking request contents. */
    static ModelException classify(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ApiException api) {
                int code = api.code();
                String msg = "HTTP " + code + " " + safe(api.status());
                if (code == 401 || code == 403) {
                    return new ModelException(FailureKind.AUTH, msg + " (check GEMINI_API_KEY)", e);
                }
                if (code == 429) {
                    return new ModelException(FailureKind.RATE_LIMITED, msg + " (quota or rate limit)", e);
                }
                if (code == 404) {
                    return new ModelException(FailureKind.MODEL_UNAVAILABLE, msg + " (model not found for this key)", e);
                }
                if (code == 400 && safe(api.message()).toLowerCase(Locale.ROOT).contains("api key")) {
                    return new ModelException(FailureKind.AUTH, msg + " (invalid API key)", e);
                }
                return new ModelException(FailureKind.ERROR, msg, e);
            }
            if (t instanceof TimeoutException || t instanceof java.net.SocketTimeoutException
                    || t instanceof java.net.http.HttpTimeoutException) {
                return new ModelException(FailureKind.TIMEOUT, "Model call timed out", e);
            }
        }
        String m = safe(e.getMessage()).toLowerCase(Locale.ROOT);
        if (m.contains("429") || m.contains("resource_exhausted") || m.contains("quota")) {
            return new ModelException(FailureKind.RATE_LIMITED, "Quota or rate limit reached", e);
        }
        if (m.contains("api key") || m.contains("permission_denied") || m.contains("unauthenticated")) {
            return new ModelException(FailureKind.AUTH, "Authentication failed (check GEMINI_API_KEY)", e);
        }
        return new ModelException(FailureKind.ERROR, e.getClass().getSimpleName() + ": " + truncate(safe(e.getMessage()), 200), e);
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String truncate(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n);
    }
}
