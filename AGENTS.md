# Working on FlowLab

FlowLab is a local workflow simulation and debugging studio. Deliver one inspectable payment workflow first. Keep increments independently verifiable.

## Architecture

- Use Java 21, Maven and a Spring Boot modular monolith. Keep graph validation and deterministic execution in plain Java. The engine receives a snapshot and inputs and returns a trace. It has no clock, database or network dependency.
- Build the editor with React, strict TypeScript, Vite and React Flow. Persist domain graph documents. Keep selection, camera position and playback state in the browser.
- Use PostgreSQL, Flyway and Docker Compose. Introduce the two tables in one initial migration. Keep run snapshots immutable. Apply changes to an installed schema through subsequent migrations.
- Read [architecture](docs/architecture.md), [execution semantics](docs/execution-semantics.md), and the [OpenAPI contract](docs/openapi.json) before changing cross-layer behavior. Graph format 2 also uses [parallel semantics](docs/parallel-execution.md) and the [v2 contract](docs/openapi-v2.json). Format 3 also uses [reliability semantics](docs/reliability.md) and the [v3 contract](docs/openapi-v3.json). Seeded runs follow the [scenario contract](docs/scenarios.md). Keep contracts, fixtures and tests together in the same commit.

## Development and verification

From the repository root with Node 24, run `node --test tests/*.test.mjs` to check the contract and reference traces. Run `git diff --cached --check` before committing. Start the studio with `docker compose up --build -d` after configuring the local passwords described in [README.md](README.md). Run `(cd backend && ./mvnw verify)` with Java 21 and Docker. Run `(cd frontend && npm ci && npm test && npm run build)`. Run Playwright against a test Compose project using the README instructions.

Pin the backend toolchain to Java 21. Exercise the Java engine against the shared golden traces. Test migrations, revision conflicts, simultaneous run submissions, retries and history preservation against real PostgreSQL using Testcontainers. Use Vitest for editor behavior and Playwright for the edit–save–run–inspect journey.

## Constraints

Use synthetic data and environment-supplied credentials. Validate inputs on the server. Simulated nodes perform bounded in-memory work using virtual time. Keep dependencies justified by a current product requirement. Report commands and observed results, keep commits focused, and follow the current user-approved milestone scope.
