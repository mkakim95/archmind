package com.acme.reporting;

import org.springframework.jdbc.core.JdbcTemplate;

class ReportingQueries {

    private final JdbcTemplate jdbc;

    ReportingQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void refresh() {
        jdbc.query("SELECT * FROM application.resources", row -> null);
        jdbc.query("SELECT * FROM reporting.resource_report", row -> null);
        jdbc.update("UPDATE reporting.resource_report SET refreshed = true");
    }
}
