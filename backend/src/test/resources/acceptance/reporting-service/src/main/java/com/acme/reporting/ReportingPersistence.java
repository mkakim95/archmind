package com.acme.reporting;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.springframework.data.jpa.repository.JpaRepository;

@Entity
@Table(name = "resource_report", schema = "reporting")
class ResourceReportEntity {
    @Id String resourceId;
}

interface ResourceReportRepository extends JpaRepository<ResourceReportEntity, String> {}
