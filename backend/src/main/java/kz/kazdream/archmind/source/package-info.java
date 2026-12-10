/**
 * Repository provider boundary: authenticated webhook ingress, catalog-aware
 * change events, commit-pinned source reads and links, and classified REST API
 * failures. The core consumes only the neutral source contracts; GitLab,
 * GitHub, and Gitea are interchangeable adapters, and provider credentials
 * never cross this package boundary.
 */
package kz.kazdream.archmind.source;
