# FlowLab

Design a workflow on a canvas, run it on a virtual clock and inspect the evidence behind each branch. FlowLab is a local, single-user studio. Simulated actions use configured values and never contact payment providers or other services.

## Start locally

Install Docker with Compose and start the Docker engine. From the repository root, copy `.env.example` to `.env` on a fresh checkout and fill in two different passwords. Set them before the first database startup. Keep the file private. The same values must be available when the existing volume restarts.

```sh
docker compose up --build -d
```

Open [the workflow library](http://localhost:8080). The first build downloads Java and Node dependencies. The database uses a named volume and the studio binds to loopback. Set `FLOWLAB_PORT` in `.env` to choose another port. Use `docker compose logs studio` to inspect startup and `docker compose stop` to stop the application while keeping its data.

## Inspect a payment

1. Choose **Use payment example**, give the copy a name, and create it. Click **Run simulation**. Select **Authorization approved?** to see the observed field, comparison and selected branch.
2. Open the current workflow. In **Run setup**, select **Authorize payment** under **Force action failure**, then run. The failed action consumes 120 virtual milliseconds.
3. Open the current workflow again. Select **Authorize payment**, set its fixed output to `{"approved":false}`, and save. Run to reach **Payment declined**. The trace records a successfully simulated decline.
4. Open **Run history** to revisit each revision. Deleting the editable workflow keeps all three snapshots and their recorded inputs.

Use **New workflow** for a blank canvas or another example. Drag or click palette nodes. Connect handles or select a destination in the inspector. Select a node or edge to remove it. Edit the workflow name in the editor header. Save incomplete drafts and use **Check** to locate readiness issues. Run saves pending edits before executing.

## Inspect parallel order fulfillment

In the library choose **Parallel**, then **Use fulfillment example** and **Run simulation**. Preparation takes 20 ms. Inventory and payment then run concurrently for 80 and 120 ms. In the event list, the Join enters at 140 ms and the order finishes at 150 ms. In **Run setup**, forcing inventory failure ends the run at 100 ms and cancels the outstanding payment. The result canvas and inspector show the recorded outcomes.

Choose **New workflow** in the Parallel library to build a graph with Fork and Join nodes. Add a Join, select it in the Fork inspector and connect every named branch. Sequential workflows have a **Create parallel copy** command. It creates a revision 1 copy of the current draft. The original workflow and run links continue to open with their original semantics.

## Develop and verify

The Compose build packages the Vite frontend inside the Spring Boot JAR. For frontend development against the running application, use `cd frontend && npm ci && npm run dev`. Vite proxies requests to port 8080. Native builds require Node 24 and Java 21. On macOS set `export JAVA_HOME=$(/usr/libexec/java_home -v 21)` before invoking Maven.

```sh
node --test tests/*.test.mjs
(cd backend && ./mvnw verify)
(cd frontend && npm ci && npm test && npm run build)
```

Backend integration tests start an isolated PostgreSQL instance using Testcontainers. Docker must be available. For browser verification, start a **test** Compose project on a separate port to keep generated QA runs out of your library.

```sh
FLOWLAB_PORT=18101 docker compose -p flowlab-check up --build -d
cd frontend
npx playwright install chromium
FLOWLAB_URL=http://localhost:18101 npm run e2e
```

With installed Google Chrome, use `CHROME_CHANNEL=chrome` in the browser test environment. The browser tests create uniquely named workflows and retained runs in the target database.

## Repository

| Directory | Responsibility |
| --- | --- |
| `frontend/` | Strict TypeScript editor, React Flow canvas, library, replay, history, Vitest and Playwright checks |
| `backend/` | Java 21 application, graph validation, deterministic engine, JDBC persistence, Flyway migration and integration tests |
| `docs/` | Architecture, execution rules, OpenAPI contract, payment fixtures and milestones |
| `infrastructure/` | PostgreSQL application-role initialization |
| `tests/` | Dependency-free contract and fixture checks |
| `.github/workflows/` | Build, database and browser verification |

Graphs support up to 100 nodes and 200 edges. Graph format 2 supports up to eight branches per fork. Inputs and outputs are flat scalar objects. History is retained locally and listed without pagination. Public hosting, authentication, collaboration, outbound integrations and workflow-version comparison remain outside this release.

For IntelliJ, select the same installed Java 21 SDK for the project, language level and Maven runner. IDE metadata stays local. After a save conflict, **Save local draft as new workflow** creates an independent copy of the edits. After an interrupted run, use **Recover run** in the same browser tab.

In a parallel run, choose **Analyze critical path** to see the executed instances on a shared virtual-time axis. Select a row or time bar to inspect its recorded event on the canvas. Select a Join to inspect its branch arrivals and slack. A failed run shows the path to failure and the elapsed work of cancelled siblings. [Critical-path semantics](docs/critical-path.md)

## Inspect retries and compensation

Choose **Reliability** in the library and **Use retry example**. Run it and open **Analyze critical path**. Select an attempt or backoff interval to inspect its timing and evidence. Under **Open current workflow**, select the payment action to edit its simulated failures, attempt budget, backoff or deadline.

For a recovery example choose **New workflow** in the Reliability library and select **Payment and reservation**. Its finalization fails after both branches succeed. Open the recovery summary to inspect each compensation and the original failure. A format 2 editor offers **Create reliability copy**. [Format 3 execution rules](docs/reliability.md)

## Reproduce a scenario or compare revisions

In a Reliability workflow, open **Run setup → New scenario**. Choose a saved action and attempt, set a fixed duration or a sampled range, and save the scenario. The seed has 16 lowercase hexadecimal digits. Run the simulation and select an affected attempt to inspect its rule and draw.

From the result, **Reproduce this run** creates a fresh run with the captured inputs. After saving another workflow revision, reopen the baseline and choose **Compare with revision**. The comparison shows timing, executed edges, terminal cause and paired action attempts. Both results remain readable after deleting their sources. [Scenario and sampling semantics](docs/scenarios.md)
