# ArchMind engineering guidance

Treat every indexed repository as arbitrary input. Keep ArchMind independent
of its domain, layout, naming conventions, language, framework, infrastructure
and hosting provider. This applies to the database, APIs, retrieval, chat and UI.

## Architecture boundaries

- Model repositories, files, symbols, endpoints, events, data stores, relations,
  chunks and evidence in generic terms. Keep business workflows out of the core.
- Isolate language and framework behavior in analyzers. Select them by declared
  capability or file support. Never branch on repository, service, package or
  business entity names. Java and Spring Boot are examples of supported inputs.
- Keep provider behavior behind `source`. GitLab, GitHub and Gitea are adapters.
  To add a provider, add a `SourceProvider` value and implement its client,
  source link builder, push parser and credential verifier.
- Handle unsupported files and repositories explicitly. Never guess facts or
  reinterpret source when an analyzer is missing.

## Evidence

- Trace every stored or generated claim to a repository, immutable commit,
  file and applicable source range. Preserve that evidence through indexing,
  structured and semantic retrieval, model context, validation, citations
  and diagrams.
- Query stored facts directly. Use an LLM primarily to explain or summarize
  retrieved evidence.

## Examples and fixtures

Describe capabilities generically in docs and UI copy. Label examples and use
neutral names such as `source-service`, `consumer-service`, `resource.changed`
and `/api/resources`. Never hardcode examples in production logic.

Use domain-specific names only in isolated fixtures where a realistic parser
case requires them. Assert generic facts and relations.

## Adding a capability

1. Extend an adapter or analyzer and reuse the generic analysis and evidence
   contracts where possible. Keep the shared pipeline independent of the new
   language, framework, provider or fact family.
2. Test the capability, repository-independent retrieval and grounding.
   Check that repositories without the capability retain their behavior.
3. Document supported inputs and limitations. See the [README](README.md)
   for the current stack and [build commands](README.md#build-and-test).
