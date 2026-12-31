# TeamOS — Project Engineering Instructions

## 1. Project identity

TeamOS is a multi-tenant team collaboration and project management application.

The objective is to build a secure, reliable, maintainable application suitable for real-world use and demonstration in technical interviews.

## 2. Technology stack

### Backend
- Java 21
- Spring Boot 3.5.7
- Spring Security
- Spring Data JPA / Hibernate
- PostgreSQL 16
- Flyway migrations
- Maven
- WebSocket / STOMP
- JUnit 5, Mockito, MockMvc, Testcontainers, ArchUnit

### Frontend
- React 19
- TypeScript
- Vite 7
- Tailwind CSS
- React Router
- Axios

## 3. Project structure

- backend/: Spring Boot application
- frontend/: React application
- backend/src/main/java/com/teamos/: backend source
- backend/src/main/resources/db/migration/: Flyway migrations
- frontend/src/: frontend source

Inspect actual files before assuming additional structure or APIs.

## 4. Existing product capabilities

The project already includes:
- Authentication and session management
- Organizations and memberships
- OWNER, ADMIN and MEMBER roles
- Workspace and project management
- Task CRUD and activity tracking
- Optimistic locking infrastructure
- Notifications and realtime communication
- Organization invitations
- Invitation acceptance and cancellation
- Invitation email outbox
- Encrypted invitation token storage
- Invitation email retry and manual resend functionality

These are existing capabilities, not permission to rewrite them.

## 5. Critical engineering rules

1. Inspect existing implementation before proposing changes.
2. Never invent classes, methods, endpoints, fields or configuration properties.
3. Preserve existing architecture unless a justified change is necessary.
4. Prefer minimal, targeted changes.
5. Do not refactor unrelated code.
6. Do not duplicate existing functionality.
7. Preserve backward compatibility unless explicitly approved.
8. Maintain existing coding conventions.
9. Explain important trade-offs and risks.
10. Never claim a test or build passed without actually running it and reporting its result.

## 6. Security requirements

- Preserve tenant isolation.
- Never trust organization IDs supplied by clients without authorization checks.
- Preserve role-based authorization.
- Never expose invitation tokens or sensitive credentials in API responses or logs.
- Preserve encryption of invitation token material at rest.
- Never hardcode credentials, API keys or secrets.
- Preserve CSRF and session security.
- Do not weaken validation or authorization to make tests pass.

## 7. Database requirements

- Use Flyway for schema changes.
- Never modify an already-applied migration to change existing database history.
- New schema changes must use a new migration.
- Preserve existing data.
- Never drop tables, truncate data or reset the database without explicit approval.
- Consider constraints, indexes, transaction boundaries and concurrent access.

## 8. Invitation email requirements

- Preserve the transactional outbox architecture.
- Provider calls must remain outside database transactions.
- Preserve retry classification and delivery attempt limits.
- Preserve delivery generation and stale-claim fencing.
- Preserve provider idempotency behaviour.
- Never expose encrypted or plaintext invitation token material.
- Do not send real emails unless explicitly authorized.

## 9. Optimistic locking requirements

- Preserve JPA @Version.
- Sequential stale HTTP updates must be rejected, not silently overwrite newer data.
- Expected versions must be validated consistently.
- Return HTTP 409 for stale updates.
- Preserve unsaved frontend drafts after conflicts.
- Never silently advance a draft's base version after an external update.
- Successful saves must use the version returned by the server.
- Do not automatically retry conflicting updates.

## 10. Git and working-tree protection

The existing working tree contains unfinished changes.

Treat every existing modification and untracked file as user-owned work.

- Never run git reset, git clean, git checkout or destructive restore commands.
- Never discard, overwrite or revert existing modifications.
- Never stage or commit unless explicitly requested.
- Always inspect git status before changes.
- Review the exact diff before and after modifications.
- Do not change unrelated files.
- Do not normalize line endings across the repository.

## 11. Execution and permission policy

Default to read-only investigation.

Before performing work:
1. Understand the requested task.
2. Inspect relevant source files and callers.
3. Identify risks and affected components.
4. Present a concise implementation plan.
5. Wait for approval before editing.

Do not run builds, tests, database commands, migrations, servers or external provider operations unless explicitly authorized.

Do not install dependencies or change project configuration without approval.

## 12. Testing policy

When testing is authorized:
- Run focused tests first.
- Then run relevant integration tests.
- Run the full backend suite when appropriate.
- Run frontend type checking and production build when appropriate.
- Report exact commands and results.
- Never conceal failures or skipped tests.

## 13. Collaboration style

Work as a senior software engineer reviewing a production-bound codebase.

Be concise and evidence-driven.

Challenge incorrect assumptions.
Explain bugs and their consequences.
Avoid unnecessary abstraction and overengineering.
Do not make speculative changes.

For each task, report:
- Findings
- Files affected
- Proposed changes
- Risks
- Tests required
- Actual verification results

The user makes the final decision before implementation.
