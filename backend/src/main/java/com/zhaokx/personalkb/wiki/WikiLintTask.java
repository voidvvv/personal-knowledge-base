package com.zhaokx.personalkb.wiki;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class WikiLintTask {

    private final WikiProperties properties;
    private final JdbcTemplate jdbc;

    WikiLintTask(WikiProperties properties, JdbcTemplate jdbc) {
        this.properties = properties;
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelayString = "${app.wiki.lint-interval-ms:900000}")
    void audit() {
        if (!properties.enabled()) {
            return;
        }
        jdbc.update("""
                INSERT INTO wiki_lint_run(category_id, checked_at, pages_checked, issue_count)
                SELECT policy.category_id, now(),
                    (SELECT count(*) FROM wiki_visible_page p WHERE p.category_id = policy.category_id),
                    (SELECT count(*) FROM wiki_visible_issue i WHERE i.category_id = policy.category_id)
                FROM wiki_policy policy WHERE policy.enabled
                ON CONFLICT (category_id) DO UPDATE SET checked_at = excluded.checked_at,
                    pages_checked = excluded.pages_checked, issue_count = excluded.issue_count
                """);
    }
}
