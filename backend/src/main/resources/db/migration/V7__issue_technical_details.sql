-- Plain-language issue text: the existing columns now hold tester-facing text (description = "What happened",
-- user_impact = "Why it matters", suggested_fix = "Expected behaviour"); technical details move to their own column.
-- Existing issues are rewritten from their stored evidence at startup (IssueTextBackfill) while this column is null.
alter table finding add column technical_details text;
