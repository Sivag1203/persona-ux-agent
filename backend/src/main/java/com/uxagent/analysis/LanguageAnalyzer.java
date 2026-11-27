package com.uxagent.analysis;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.uxagent.browser.PageObservation;

/**
 * Deterministic plain-language heuristics for the non-native-speaker lens: idioms, unexplained abbreviations and very
 * long sentences in visible text, labels and placeholders. Heuristic only — it cannot prove a reader is confused.
 */
public final class LanguageAnalyzer {

    static final List<String> IDIOMS = List.of("you're all set", "you’re all set", "all set", "hang tight", "out the door",
            "goodies", "heads up", "no worries", "good to go", "on the fly", "piece of cake", "touch base", "almost there");
    static final Pattern ABBREVIATIONS = Pattern.compile("(?i)(\\baddr\\.|\\bpc/zip\\b|\\bqty\\b|\\be\\.g\\.|\\bi\\.e\\.|\\basap\\b|\\bapt\\.|\\bdept\\.)");
    static final int LONG_SENTENCE_WORDS = 30;

    public record Hit(String kind, String term, String context) {
    }

    private LanguageAnalyzer() {
    }

    public static List<Hit> analyze(PageObservation obs) {
        Set<String> texts = new LinkedHashSet<>(obs.textLines());
        obs.elements().forEach(e -> {
            if (e.placeholder() != null) texts.add(e.placeholder());
            if (e.name() != null && !e.name().isBlank()) texts.add(e.name());
        });
        List<Hit> hits = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String t : texts) {
            String lower = t.toLowerCase(Locale.ROOT);
            for (String idiom : IDIOMS) {
                if (lower.contains(idiom) && seen.add("idiom|" + idiom)) {
                    if (idiom.equals("all set") && (seen.contains("idiom|you're all set") || seen.contains("idiom|you’re all set"))) {
                        continue;
                    }
                    hits.add(new Hit("idiom", idiom, t));
                }
            }
            Matcher m = ABBREVIATIONS.matcher(t);
            while (m.find()) {
                String term = m.group(1);
                if (seen.add("abbr|" + term.toLowerCase(Locale.ROOT))) {
                    hits.add(new Hit("abbreviation", term, t));
                }
            }
            for (String sentence : t.split("(?<=[.!?])\\s+")) {
                int words = sentence.trim().isEmpty() ? 0 : sentence.trim().split("\\s+").length;
                if (words > LONG_SENTENCE_WORDS && seen.add("long|" + sentence)) {
                    hits.add(new Hit("long-sentence", words + " words", sentence));
                }
            }
        }
        return hits;
    }
}
