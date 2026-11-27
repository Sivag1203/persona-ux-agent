package com.uxagent.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.deque.html.axecore.playwright.AxeBuilder;
import com.deque.html.axecore.results.AxeResults;
import com.deque.html.axecore.results.CheckedNode;
import com.deque.html.axecore.results.Rule;
import com.microsoft.playwright.Page;

/**
 * Runs axe-core (via com.deque.html.axe-core:playwright) against the current page state. Violations become MEASURED
 * observations; "incomplete" results are only counted, because axe itself says they need human review.
 */
@Component
public class AxeScanner {

    private static final Logger log = LoggerFactory.getLogger(AxeScanner.class);
    static final List<String> TAGS = List.of("wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa", "best-practice");

    public record Violation(String ruleId, String impact, String help, String helpUrl, List<String> tags, List<String> wcag,
            boolean bestPractice, List<Map<String, String>> nodes) {

        /** Stable element signatures (from markup, not axe's page-dependent selectors), used for fingerprints. */
        public List<String> normalizedTargets() {
            return nodes.stream().map(n -> signature(n.get("html"), n.get("target"))).distinct().sorted().toList();
        }
    }

    public record ScanResult(String url, List<Violation> violations, int passes, int incomplete, String error) {
    }

    public ScanResult scan(Page page) {
        try {
            AxeResults r = new AxeBuilder(page).withTags(TAGS).analyze();
            if (r.isErrored()) {
                return new ScanResult(page.url(), List.of(), 0, 0, r.getErrorMessage());
            }
            List<Violation> out = new ArrayList<>();
            for (Rule rule : r.getViolations()) {
                List<Map<String, String>> nodes = new ArrayList<>();
                for (CheckedNode n : rule.getNodes()) {
                    if (nodes.size() >= 10) {
                        break;
                    }
                    Map<String, String> m = new LinkedHashMap<>();
                    m.put("target", targetString(n.getTarget()));
                    m.put("html", truncate(n.getHtml(), 300));
                    m.put("failureSummary", truncate(n.getFailureSummary(), 500));
                    nodes.add(m);
                }
                out.add(new Violation(rule.getId(), rule.getImpact(), rule.getHelp(), rule.getHelpUrl(), rule.getTags(),
                        WcagMapper.successCriteria(rule.getTags()), WcagMapper.bestPracticeOnly(rule.getTags()), nodes));
            }
            return new ScanResult(page.url(), out, r.getPasses() == null ? 0 : r.getPasses().size(),
                    r.getIncomplete() == null ? 0 : r.getIncomplete().size(), null);
        } catch (RuntimeException e) {
            log.warn("axe scan failed on {}: {}", page.url(), e.getMessage());
            return new ScanResult(page.url(), List.of(), 0, 0, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    static String targetString(Object target) {
        if (target instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object o : list) {
                parts.add(o instanceof List<?> inner ? String.join(" >>> ", inner.stream().map(String::valueOf).toList())
                        : String.valueOf(o));
            }
            return String.join(" ", parts);
        }
        return String.valueOf(target);
    }

    private static final java.util.regex.Pattern OPEN_TAG = java.util.regex.Pattern.compile("^\\s*<([a-zA-Z][a-zA-Z0-9-]*)([^>]*)>");

    /**
     * Signature of an element from its opening tag: tag#id.class1.class2 plus src/href basename for images and links.
     * axe picks the shortest unique CSS selector, which differs between pages for the same element ("button" vs
     * ".banner-close"), so selectors alone are not stable enough for de-duplication and version comparison.
     */
    public static String signature(String html, String fallbackSelector) {
        if (html == null) {
            return normalizeSelector(fallbackSelector);
        }
        java.util.regex.Matcher m = OPEN_TAG.matcher(html);
        if (!m.find()) {
            return normalizeSelector(fallbackSelector);
        }
        String tag = m.group(1).toLowerCase();
        String attrs = m.group(2);
        StringBuilder sb = new StringBuilder(tag);
        String id = attr(attrs, "id");
        if (id != null && !id.isBlank()) {
            sb.append('#').append(id);
        }
        String cls = attr(attrs, "class");
        if (cls != null && !cls.isBlank()) {
            java.util.Arrays.stream(cls.trim().split("\\s+")).sorted().forEach(c -> sb.append('.').append(c));
        }
        String ref = "img".equals(tag) ? attr(attrs, "src") : ("a".equals(tag) ? attr(attrs, "href") : null);
        if (ref != null) {
            String base = ref.replaceAll("[?#].*$", "");
            sb.append("[").append(base.substring(base.lastIndexOf('/') + 1)).append("]");
        }
        return sb.toString();
    }

    private static String attr(String attrs, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b" + name + "\\s*=\\s*\"([^\"]*)\"").matcher(attrs);
        return m.find() ? m.group(1) : null;
    }

    /** Removes positional parts so the same element keeps the same selector across visits and versions. */
    public static String normalizeSelector(String selector) {
        if (selector == null) {
            return "";
        }
        return selector.replaceAll(":nth-child\\(\\d+\\)", "").replaceAll(":nth-of-type\\(\\d+\\)", "")
                .replaceAll("\\[data-uxa-ref=\"?e\\d+\"?]", "").replaceAll("\\s+", " ").trim();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
