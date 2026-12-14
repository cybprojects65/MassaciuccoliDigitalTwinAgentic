package it.cnr.ncss.llm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A bounded restart of report generation after an explicit output-length cutoff. */
public final class LlmBoundedText {
    private LlmBoundedText() { }
    @FunctionalInterface public interface Generate { String run(int tokens) throws Exception; }

    public static final class Incomplete extends IllegalStateException {
        private final Map<String, Object> metadata;
        private List<Map<String, Object>> attempts;
        public Incomplete(boolean done, String reason, int tokens, String partial) {
            super("Bounded LLM response rejected: done=" + done + ", done_reason=" + reason
                    + ", requested num_predict=" + tokens + ", response_chars="
                    + (partial == null ? 0 : partial.length()));
            metadata = new LinkedHashMap<>();
            metadata.put("done", done); metadata.put("done_reason", reason);
            metadata.put("num_predict_requested", tokens);
            metadata.put("partial_response", partial == null ? "" : partial);
            attempts = List.of(metadata);
        }
        public List<Map<String, Object>> generationAttempts() { return List.copyOf(attempts); }
        public String partialResponse() { return (String) metadata.get("partial_response"); }
        boolean lengthLimited() { return "length".equals(metadata.get("done_reason")); }
    }

    public static String generate(String model, int requested, Generate generate) throws Exception {
        if (requested < 1 || requested > 8192) throw new IllegalArgumentException("Invalid text generation limits");
        boolean gemini = model != null && model.toLowerCase(Locale.ROOT).contains("gemini");
        int tokens = gemini ? Math.max(requested, 4096) : requested;
        List<Map<String, Object>> attempts = new ArrayList<>();
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                return generate.run(tokens);
            } catch (Incomplete ex) {
                Map<String, Object> metadata = new LinkedHashMap<>(ex.metadata);
                metadata.put("attempt", attempt); attempts.add(metadata);
                ex.attempts = List.copyOf(attempts);
                if (!ex.lengthLimited() || attempt == 2 || tokens >= 8192) throw ex;
                int next = Math.min(8192, tokens * 2);
                System.out.println("[LLM-REPORT-RETRY] done_reason=length; restarting report with num_predict="
                        + next + " (previous=" + tokens + ", attempt=" + (attempt + 1) + "/2)");
                tokens = next;
            }
        }
        throw new AssertionError("Unreachable report retry state");
    }
}
