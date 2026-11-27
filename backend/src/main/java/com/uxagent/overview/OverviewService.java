package com.uxagent.overview;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Overview numbers for testers, computed only from stored data. Issue counts use the latest finished run of each
 * target version, so re-running a test does not double-count the same issues.
 */
@Service
public class OverviewService {

    private static final String LATEST_RUNS = """
            with latest as (
              select distinct on (target_version_id) id from evaluation
              where findings_status = 'READY' order by target_version_id, created_at desc)
            """;

    public record Activity(OffsetDateTime at, String kind, String text, String link) {
    }

    private final JdbcClient jdbc;

    public OverviewService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> summary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("openIssues", count("status in ('OPEN', 'REOPENED', 'NEEDS_REVISION', 'ACCEPTED')"));
        out.put("needsReview", count("status in ('OPEN', 'REOPENED')"));
        out.put("highPriorityOpen", count("status in ('OPEN', 'REOPENED', 'NEEDS_REVISION', 'ACCEPTED') and priority in ('P0', 'P1')"));
        out.put("acceptedNotFixed", count("status = 'ACCEPTED'"));
        out.put("totalRuns", jdbc.sql("select count(*) from evaluation").query(Integer.class).single());
        out.put("activeRuns", jdbc.sql("select count(*) from evaluation where status in ('QUEUED', 'RUNNING', 'ANALYZING')")
                .query(Integer.class).single());
        out.put("countsBasis", "Latest finished run of each target version");
        out.put("topIssues", jdbc.sql(LATEST_RUNS + """
                select f.id, f.public_id, f.title, f.severity, f.priority, f.status from finding f
                where f.evaluation_id in (select id from latest) and f.status in ('OPEN', 'REOPENED', 'ACCEPTED')
                order by f.priority, case f.severity when 'CRITICAL' then 0 when 'HIGH' then 1 when 'MEDIUM' then 2 else 3 end, f.id
                limit 6""").query((rs, i) -> Map.of("id", rs.getLong("id"), "publicId", rs.getString("public_id"),
                "title", rs.getString("title"), "severity", rs.getString("severity"), "priority", rs.getString("priority"),
                "status", rs.getString("status"))).list());
        out.put("activity", activity());
        return out;
    }

    private int count(String where) {
        return jdbc.sql(LATEST_RUNS + "select count(*) from finding where evaluation_id in (select id from latest) and " + where)
                .query(Integer.class).single();
    }

    private List<Activity> activity() {
        List<Activity> reviews = jdbc.sql("""
                select r.created_at, r.reviewer, r.action, r.field, r.new_value, f.public_id, f.id from review_event r
                join finding f on f.id = r.finding_id order by r.id desc limit 8""")
                .query((rs, i) -> new Activity(rs.getObject("created_at", OffsetDateTime.class), "review",
                        rs.getString("reviewer") + " " + action(rs.getString("action"), rs.getString("field"), rs.getString("new_value"))
                                + " " + rs.getString("public_id"), "/issues/" + rs.getString("public_id")))
                .list();
        List<Activity> runs = jdbc.sql("""
                select e.finished_at, e.status, coalesce(e.name, t.app_name || ' — ' || t.version_label) as label, e.id
                from evaluation e join target_version t on t.id = e.target_version_id
                where e.finished_at is not null order by e.finished_at desc limit 8""")
                .query((rs, i) -> new Activity(rs.getObject("finished_at", OffsetDateTime.class), "run",
                        "UX test run " + rs.getString("label") + " " + rs.getString("status").toLowerCase(),
                        "/test-runs/" + rs.getObject("id"))).list();
        return java.util.stream.Stream.concat(reviews.stream(), runs.stream())
                .sorted((a, b) -> b.at().compareTo(a.at())).limit(10).toList();
    }

    static String action(String action, String field, String newValue) {
        return switch (action) {
            case "ACCEPT" -> "accepted";
            case "REJECT" -> "rejected";
            case "REQUEST_REVISION" -> "requested a revision of";
            case "MARK_DUPLICATE" -> "marked as duplicate";
            case "MARK_FIXED" -> "marked as fixed";
            case "REOPEN" -> "reopened";
            case "REVISE" -> "revised";
            case "CHANGE_SEVERITY", "CHANGE_PRIORITY" -> "set " + field + " to " + newValue + " on";
            case "JIRA_EXPORT" -> "exported to Jira";
            default -> action.toLowerCase();
        };
    }
}
