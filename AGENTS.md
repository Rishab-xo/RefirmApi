# Project-Wide Engineering Rules

These rules apply **unconditionally on every task and across the entire repository** (`RefirmApi`), for all production code, configurations, and tests.

## 0. Never Modify Backend Files Without Explicit Permission
- **Ask before touching the backend:** Do **NOT** create, edit, delete, or otherwise modify any backend files — including Java sources/tests under `src/`, `pom.xml`, Maven wrapper files (`mvnw`, `mvnw.cmd`, `.mvn/`), Spring Boot properties/configs, database schemas/migrations, or server/API routes (such as `frontend/src/app/api/`) — without asking the user and receiving explicit permission first.
- **If a task requires backend changes:** Explain what backend change is needed and ask for confirmation before making any edits (read-only inspection of backend files to verify API contracts is allowed).

## 1. Reuse Existing Design Patterns
- **Match the repository's architecture and idioms:** Follow the established layered structure (`controller` + `dto` → `service` → `domain` / `entity` / `repository` / `ingestion`) and Spring Boot constructor-based dependency injection.
- **Extend via existing abstractions:** Implement or compose the project's existing interfaces, provider/strategy beans, DTO/record mappers, and shared utilities (e.g., `DocumentPageExtractor`, `PageOcrProvider`, `DocumentOkfIndexer`, `PrecedentAuthorityProvider`, `JsonFenceSanitizer`, `GlobalExceptionHandler`) instead of duplicating logic or introducing parallel ad-hoc patterns.
- **Keep domain models idiomatic:** Prefer immutable Java `record` types for domain value objects/DTOs and JPA entities implementing `Persistable<UUID>` where pre-assigned UUIDs are used.

## 2. Follow SOLID Principles
- **Single Responsibility (SRP):** Keep each class, service, and helper focused on one cohesive responsibility; extract focused collaborators rather than growing monolithic services.
- **Open/Closed (OCP):** Add new capabilities and edge-case handlers by extending interfaces, strategy/pipeline stages, or parameterized mappings rather than scattering `if/else` special cases across callers.
- **Liskov Substitution (LSP):** Every implementation of an interface or base type must honor its full contract, nullability/empty-collection semantics, and documented exception behavior.
- **Interface Segregation (ISP):** Keep service and provider interfaces small, cohesive, and client-specific; never force callers or implementations to depend on unused methods.
- **Dependency Inversion (DIP):** Depend on abstractions (interfaces injected via constructors) rather than instantiating concrete services directly inside business logic.

## 3. Follow ACID Principles for All Persistence & State Transitions
- **Atomicity:** Perform multi-entity or multi-step state updates within proper `@Transactional` boundaries so failures roll back cleanly without leaving partial, orphaned, or out-of-sync records. Avoid external I/O inside write transactions where it risks partial commits or connection starvation unless explicitly required and compensated.
- **Consistency:** Validate inputs early, enforce domain invariants, preserve tenant isolation (`clerkUserId` / `workspaceId`), respect lawyer-locked fields, and only persist valid state transitions (`IngestionStatus`, `CaseFactLedger`, etc.).
- **Isolation:** Keep services stateless and thread-safe; avoid shared mutable state across concurrent/async batches, prevent race conditions in deduplication/cache lookups, and use appropriate transaction/locking boundaries for concurrent updates.
- **Durability:** Persist all committed state changes through Spring Data JPA repositories (`workspaceRepository`, `documentRepository`, `pageRepository`, etc.) before returning success, never rely on ephemeral in-memory state for durable domain data, and never silently swallow persistence errors.
