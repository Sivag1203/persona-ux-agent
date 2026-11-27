package com.uxagent.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Maps axe-core tags such as "wcag143" or "wcag1410" to success criterion numbers ("1.4.3", "1.4.10"). */
public final class WcagMapper {

    private static final Pattern SC_TAG = Pattern.compile("^wcag(\\d)(\\d)(\\d{1,2})$");

    private WcagMapper() {
    }

    public static List<String> successCriteria(List<String> tags) {
        List<String> out = new ArrayList<>();
        if (tags == null) {
            return out;
        }
        for (String t : tags) {
            Matcher m = SC_TAG.matcher(t);
            if (m.matches()) {
                String sc = m.group(1) + "." + m.group(2) + "." + Integer.parseInt(m.group(3));
                if (!out.contains(sc)) {
                    out.add(sc);
                }
            }
        }
        return out;
    }

    /** True when the rule is only a best practice (no WCAG success criterion tag). */
    public static boolean bestPracticeOnly(List<String> tags) {
        return successCriteria(tags).isEmpty();
    }
}
