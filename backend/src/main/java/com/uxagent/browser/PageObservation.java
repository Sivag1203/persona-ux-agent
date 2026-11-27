package com.uxagent.browser;

import java.util.List;
import java.util.Optional;

/** What the agent observed on a page at one moment. Produced by the bundled observe.js script. */
public record PageObservation(
        String url,
        String title,
        List<Element> elements,
        List<String> textLines,
        List<String> alerts,
        List<String> headings,
        int viewportWidth,
        int viewportHeight,
        int scrollWidth,
        int clientWidth,
        int scrollX,
        int scrollY,
        String lang,
        String pageKey) {

    public PageObservation withPageKey(String key) {
        return new PageObservation(url, title, elements, textLines, alerts, headings, viewportWidth, viewportHeight,
                scrollWidth, clientWidth, scrollX, scrollY, lang, key);
    }

    public Optional<Element> element(String ref) {
        return elements.stream().filter(e -> e.ref().equals(ref)).findFirst();
    }

    public Optional<Element> focused() {
        return elements.stream().filter(Element::focused).findFirst();
    }

    public String text() {
        return String.join("\n", textLines);
    }

    /** One observed element. Values typed by the agent are never captured; only whether a value is present. */
    public record Element(
            String ref,
            String tag,
            String role,
            String name,
            /** label | aria-label | aria-labelledby | placeholder | title | content | none */
            String nameFrom,
            String type,
            String placeholder,
            String nameAttr,
            String id,
            String testId,
            String href,
            String text,
            boolean visible,
            boolean enabled,
            boolean focused,
            boolean required,
            boolean invalid,
            String describedBy,
            boolean hasValue,
            Boolean checked,
            List<String> options,
            String formId,
            int x,
            int y,
            int w,
            int h,
            boolean inViewport,
            boolean nativelyFocusable,
            Integer tabIndex,
            boolean pointerOnly) {

        public boolean isFormField() {
            return "input".equals(tag) || "select".equals(tag) || "textarea".equals(tag);
        }

        public boolean isTextEntry() {
            return "textarea".equals(tag) || ("input".equals(tag) && !"checkbox".equals(type) && !"radio".equals(type)
                    && !"submit".equals(type) && !"button".equals(type));
        }

        /** Combined label-like text used to match fields to journey data keys. */
        public String matchText() {
            return String.join(" | ", nz(name), nz(placeholder), nz(nameAttr), nz(id));
        }

        /** Human-readable descriptor used in evidence and fingerprints (no values). */
        public String descriptor() {
            String n = name == null || name.isBlank() ? "(no accessible name)" : "\"" + name + "\"";
            return role + " " + n;
        }

        private static String nz(String s) {
            return s == null ? "" : s;
        }
    }
}
