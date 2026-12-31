# TeamOS

TeamOS is an AI-powered operating system for teams. The repository is organized
as a modular monolith with independently runnable frontend and backend
applications. 

## Technology

- Frontend: React 19, TypeScript, Vite, Tailwind CSS, React Router, Axios, Lucide React
- Backend: Java 21, Spring Boot, Maven, Spring Web, Spring Security, Spring Data JPA, PostgreSQL, Bean Validation, Lombok
- Database: PostgreSQL database `teamos_db` on `localhost:5432`

## Repository layout

```text
frontend/  React application
backend/   Spring Boot application
database/  Database-related assets
docs/      Project documentation
```

The backend is split into domain-oriented modules:
`config`, `common`, `security`, `auth`, `user`, `organization`,
`workspace`, `project`, `task`, and `ai`. Each module can evolve with
controller, service, and repository layers without coupling the frontend to
backend implementation details.

## Prerequisites

- Node.js 20.19+ (or 22.12+)
- npm
- JDK 21
- Maven 3.9+
- PostgreSQL 15+
- Docker Desktop or a compatible Docker engine for backend integration tests

## Configuration

The backend reads the database password from `DB_PASSWORD`; it is never
hardcoded. The other connection settings default to the local development
database and can also be overridden with environment variables:

```powershell
$env:DB_HOST = "localhost"
$env:DB_PORT = "5432"
$env:DB_NAME = "teamos_db"
$env:DB_USERNAME = "teamos_app"
$env:DB_PASSWORD = "<your-local-password>"
```

The backend allows one credentialed frontend origin, defaulting to Vite's
`http://localhost:5173`. Configure `CORS_ALLOWED_ORIGIN` for the deployed
frontend. Session cookies are `HttpOnly`, `SameSite=Lax`, and secure by default.
For local HTTP development only, set `$env:SESSION_COOKIE_SECURE = "false"`;
keep it enabled in HTTPS environments.

### Invitation email delivery

Invitation delivery is disabled by default. The worker also defaults to
disabled; no provider request is made unless `INVITATION_EMAIL_WORKER_ENABLED`
is explicitly enabled with a valid delivery mode and configuration. `RESEND_TEST`
always sends to the fixed Resend test recipient `delivered@resend.dev`, never
the invitee. Live delivery additionally requires
`INVITATION_EMAIL_LIVE_DELIVERY_OPT_IN=true` and
`INVITATION_ACCEPTANCE_FLOW_ENABLED=true`. Do not enable live delivery until the
invitation acceptance API and frontend route exist and are verified.

Select `INVITATION_EMAIL_MODE=RESEND_TEST` for non-live delivery.
Configure `RESEND_API_KEY`, `INVITATION_EMAIL_SENDER_EMAIL`,
`INVITATION_EMAIL_SENDER_NAME`, and `TEAMOS_APPLICATION_BASE_URL` through the
deployment environment or secret manager. Other bounded settings use
`INVITATION_EMAIL_WORKER_ENABLED`,
`INVITATION_EMAIL_CONNECTION_TIMEOUT_SECONDS`,
`INVITATION_EMAIL_REQUEST_TIMEOUT_SECONDS`,
`INVITATION_EMAIL_WORKER_INTERVAL_MILLIS`,
`INVITATION_EMAIL_BATCH_SIZE`, `INVITATION_EMAIL_LEASE_DURATION_SECONDS`,
`INVITATION_EMAIL_MAXIMUM_ATTEMPTS`,
`INVITATION_EMAIL_INITIAL_RETRY_BACKOFF_SECONDS`, and
`INVITATION_EMAIL_MAXIMUM_RETRY_BACKOFF_SECONDS`.

The outbox uses a stable Resend idempotency key per record and reuses the same
payload for retries. Resend's idempotency retention is limited to 24 hours, so
an ambiguous provider acceptance followed by a delayed retry after that window
can result in a duplicate email; delivery is at-least-once, not exactly-once.
Organization managers can manually queue a resend with
`POST /api/v1/organizations/{organizationId}/invitations/{invitationId}/resend`
only when the invitation is still pending and unexpired and its latest delivery
is `FAILED`. A resend reuses the encrypted token and starts a new delivery
generation with a distinct idempotency key; because the provider may have
accepted an earlier ambiguous request, manually resending can result in a
duplicate email.

## Run the applications

Install and run the frontend:

```powershell
cd frontend
npm install
npm run dev
```

Build the frontend:

```powershell
cd frontend
npm run build
```

Compile and run the backend:

```powershell
cd backend
mvn clean package
mvn spring-boot:run
```

Run the backend tests:

```powershell
cd backend
mvn -B test
```

Repository integration tests use a disposable PostgreSQL 16 Testcontainer and
require Docker to be running. They do not use the local PostgreSQL instance or
its `DB_*` credentials. Local PostgreSQL remains available for running the
application with the environment variables configured above.

With the backend running, check:

```text
GET http://localhost:8080/api/v1/health
```

The response is a small JSON health payload and remains public.

## Authentication and authorization

The backend uses server-side HTTP sessions. Fetch `GET /api/v1/auth/csrf` before
state-changing requests; send the returned `token` in the header named by
`headerName`, and retain the session cookie. Authenticate with
`POST /api/v1/auth/login`, inspect the server-derived user with
`GET /api/v1/auth/me`, and sign out with `POST /api/v1/auth/logout`. Browser
clients must send credentials with requests. Passwords are checked against
BCrypt hashes. Register an account and its initial organization with
`POST /api/v1/auth/register`, then authenticate separately through the login
endpoint. Registration creates an ACTIVE OWNER membership; password recovery
and invitations are not implemented. The registration request contains
`email`, `password`, `organizationName`, and `organizationSlug`. Email is
trimmed and lowercased, and the slug is canonicalized to lowercase ASCII
letters/digits with single hyphens. Passwords must contain at least 12
characters and at most 72 UTF-8 bytes. Registration returns `201` with user,
organization, and membership DTOs; it never returns a password hash. Duplicate
email or slug conflicts return the same generic `409` response.

Organization authorization policy is centralized in
`MembershipAuthorizationService`. Every resource operation derives the current
user UUID from the authenticated server-side principal and requires both an
ACTIVE membership and an ACTIVE organization. OWNER has full organization
permissions. ADMIN may manage resources and non-owner memberships, but may not
grant or change a membership to OWNER, transfer ownership, archive, or delete
the organization. MEMBER can read organization resources and update task title,
description, status, priority, due date, and position. Members cannot manage
workspaces or projects, assign/reassign tasks, delete tasks, or manage
organization settings or memberships.

Workspace and project services currently support tenant-scoped reads and
renaming; the task service supports tenant-scoped reads and collaborative
updates. Organization and workspace management APIs expose the current user's
active organizations, organization details/name updates, and scoped workspace
create/read/rename operations. OWNER and ADMIN can update organization names
and manage workspaces; MEMBER can read them. Every controller delegates to its
service and returns DTOs. Future routes must not use unscoped `JpaRepository`
ID lookups. A missing workspace and one outside the authorized organization
produce the same 404; missing or inactive membership, inactive organization,
or insufficient role produces a generic 403.

Permission details still to define before adding the remaining operations:

- Whether an organization must always have at least one active OWNER and the
  atomic rules for transferring ownership.
- Whether archived organizations can be restored, and by which administrative
  process.
- Which OWNER/ADMIN task-assignment operations and create/delete workflows to
  expose through future controllers.

