/**
 * Registration and lifecycle of services and their source repositories.
 *
 * <p>The module owns catalog normalization, detected-technology publication,
 * persistence, REST contracts, active-service lookup, the indexing status read
 * model, and transactional lifecycle orchestration. Chat cleanup, indexing
 * supersession, and knowledge retirement remain behind in-process ports
 * implemented by their owning modules.
 */
package kz.kazdream.archmind.servicecatalog;
