package com.acme.reporting;

import org.springframework.jdbc.core.JdbcTemplate;

class ReportQueries {

    private final JdbcTemplate jdbc;

    ReportQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void refresh() {
        jdbc.query("SELECT * FROM application.resources", row -> null);
        jdbc.query("SELECT * FROM reporting.resource_report", row -> null);
        jdbc.update("UPDATE reporting.resource_report SET refreshed = true");
    }
}
