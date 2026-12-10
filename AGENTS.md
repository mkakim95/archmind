# ArchMind Engineering Guidance

## Product invariant

ArchMind is a universal architecture-knowledge tool. Treat every indexed
repository as arbitrary input: its business domain, repository layout,
programming language, framework, infrastructure, and naming conventions are
not part of ArchMind's own domain model.

The long-term product must be:

- repository agnostic;
- language and framework agnostic;
- business-domain agnostic;
- evidence grounded, with every stored or generated claim traceable to its
  repository, immutable commit, file, and source range where applicable.

Current Java and Spring Boot support is the first analyzer capability, not a
permanent product boundary. Do not design new core APIs, database structures,
retrieval logic, chat behavior, or UI flows in a way that prevents additional
languages, frameworks, repository providers, or architecture analyzers from
being added later.

## Architecture rules

- Keep the knowledge model generic. Prefer concepts such as repository, file,
  symbol, endpoint, event, data store, relation, chunk, and evidence over
  concepts from a particular business domain.
- Keep language-, framework-, and provider-specific behavior behind adapters
  and analyzer interfaces. Core indexing, storage, retrieval, grounding, and
  diagram code must consume generic analysis results.
- Select analyzers by declared capability or file support. Do not branch on a
  customer's repository name, service name, package name, or business entity.
- Treat unsupported files and repositories explicitly and safely. A missing
  analyzer must not produce invented facts or silently reinterpret source code.
- Preserve provenance throughout indexing, structured lookup, semantic
  retrieval, LLM context construction, answer validation, citations, and
  diagrams.
- Use direct structured queries for facts already represented in the knowledge
  store. Use an LLM mainly to explain and summarize retrieved evidence.
- Keep external repository providers replaceable. GitLab and GitHub are two
  interchangeable adapters behind the `source` boundary, not the definition of a
  repository in the core model. A new provider should only add an adapter set
  (client, link builder, push parser, credential verifier) and a
  `SourceProvider` value.

## Examples and test fixtures

- Examples must illustrate architecture behavior without becoming product
  behavior. Never hardcode an example topic, endpoint, table, service, or
  business entity into production logic.
- Prefer neutral fixture names such as `source-service`, `consumer-service`,
  `resource.changed`, and `/api/resources` in shared documentation and UI copy.
- Domain-specific names are acceptable only inside clearly isolated fixtures
  when a realistic parser case requires them. Assertions should verify generic
  facts and relations, not special treatment of that domain.
- Do not use any particular business flow as the default mental model for
  ArchMind.
- Public UI text and documentation should describe capabilities generically
  unless a section is explicitly labeled as an example.

## Extensibility expectations

When adding a language, framework, repository provider, or fact family:

1. extend an adapter or analyzer boundary rather than adding conditions to the
   generic pipeline;
2. emit the existing generic analysis and evidence contracts where possible;
3. add capability-specific tests plus repository-agnostic retrieval and
   grounding tests;
4. verify that repositories without the new capability retain their previous
   behavior;
5. update capability documentation without presenting the new adapter as a
   universal assumption.

## Current implementation context

The application is currently a Spring Boot modular monolith with a Vue
frontend and PostgreSQL/pgvector storage. The catalog currently exposes Java
and Spring Boot, and the analyzer set recognizes their common architecture
patterns. These are implementation facts for the present MVP. They must not be
treated as the final scope or identity of ArchMind.
