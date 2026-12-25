# Workflows: the run: the plan

## Approach
The run intake accepts a job message and gives the run its own virtual thread. On this thread, the preparation reads all nodes, conditions and references, and it makes the execution data. Then the flow walks through the order with 1 recursive operation. It calls the action of a node, the calculation of a condition, or itself for a branch. Each open run has 1 stop sign, which holds the first reason. The flow and the action of a node read it before each step.

The engine reports each change of a run through the contract of `common.transport`. Core collects these reports in memory and writes them to the run record. 1 background task of each core instance, the **watch**, writes the states and a **sign of life**, and it reads the stops. A read calculates the state of a run whose core instance ended.

## Modules and packages

| Package | Content |
|---|---|
| `common.transport` | The reports of a run, the form of an error, and the stop in the transport SPI |
| `execution.engine` | The preparation of the workflow, the flow, the stop sign, and the open runs of the process with their stop |
| `execution.node` | The stop sign between 2 pages of a node |
| `execution.authentication` | The stop sign between an authentication step and the next request. A connector test gives none. |
| `execution.transport` | The `local` transport gives the stop to the engine. |
| `core.trigger` | The endpoint of the stop |
| `core.dispatch` | The operation of the stop, the watch, and the call of the engine at the planned stop of core |
| `core.monitoring` | The stored states, the collected reports, the sign of life and the calculated state |

- The flow decides the end state of a run and the state of each node, and the reports carry them. The stored states need the database, so they are in `core`.
- `execution.engine` gets 2 parts, each in its own sub-package: the intake with the preparation, and the flow. The intake uses the flow. The flow knows no HTTP and no job message.
- The watch gives a stop to the transport, so it is in `core.dispatch`. It asks `core.monitoring` for each write. `core.monitoring` sends no stop, so the features and the beans have no cycle.
- Until the engine sends a `request` node through the global proxy, `core.dispatch` asks `core.proxy` for it. With a global proxy, a run with a `request` node stays `waiting`, and the transport gets nothing.
- `core.workflow` gets 1 published operation: the examination of `execute` for a stop, with the stored sender.
- The 2 deployment shapes use the same engine code. A worker makes no engine until the spec of the workers.

## Decisions

1. **The way of a stop to another core instance.** A run is in the memory of 1 core instance. How does a stop get there from another one, without a broker (WRN-06)? Options:
   - (a) Through the run record. The stop is a field of it, and the watch reads this field for its own open runs.
   - (b) A change stream of MongoDB.
   - (c) An HTTP request between the core instances.

   Recommended: (a). It uses only the database, with 1 small query for each tenant with open runs. Option (b) needs a replica set of MongoDB. Option (c) needs the address of each core instance and a second kind of authentication.
   Held by: test: WRN-06 with 2 core instances on 1 database.

2. **A stop and a start at the same time.** A waiting run that gets a stop must send nothing (WRN-06). Which place decides which one is first? Options:
   - (a) The engine. Core writes only the stop into the run record. The engine gets the stop through the transport and does not start a run that still waits.
   - (b) The database. The stop and the start are each 1 conditional update, and the first node starts only after the write of `running`.

   Recommended: (a). The engine waits for no answer of core, so a worker can do the same (decisions 73, 75). With option (b), no run starts without the database. With option (a), a run that starts before it gets the stop follows the stop procedure.
   Held by: test: WRN-06, a stop before the first node.

3. **A run whose process ended.** What changes it to `failed` (WRN-09)? Options:
   - (a) The time. The watch writes a sign of life, and a read calculates the state from its age.
   - (b) A background task that looks for old signs of life in the database of each tenant.
   - (c) Core changes its own runs at its next start.

   Recommended: (a). Core calculates `start-too-late` in the same way. It needs no list of all tenants. With option (c), a run of a core instance that does not come back stays `running`.
   Held by: test: WRN-09.

4. **The threads of the branches.** Decision 8 names structured concurrency for the branches, and decision 72 names virtual threads. Options:
   - (a) 1 virtual thread for each branch from an injected thread factory. The Parallel node waits for all of them.
   - (b) The structured concurrency of the JDK.

   Recommended: (a). Option (b) is a preview API in Java 25. Each jar then needs a start option. It also interrupts the other branches after a failure, against decision 72. Record 8 gets this correction.
   Held by: build: the compiler refuses a preview API without its option.

## Interfaces and contracts

**The endpoints.** A session JWT is sufficient.

| Endpoint | Access level on the workflow | Error codes |
|---|---|---|
| `POST /api/runs/{run}/stop` | `execute` | 403 `access-denied`, 404 `run-not-found`, 409 `run-ended`, 500 `stop-failed` |
| `GET /api/runs/{run}` | `view` | 404 `run-not-found`, 500 `read-failed` |

**The transport SPI.** It gets a second operation: the stop of 1 run by an OpenCelium user, with its run ID. The username stays in core. A stop for an unknown run has no effect.

**The stop of the open runs of a process.** The engine gets 1 operation for its host application. It stops the runs that its host names, or all open runs, with a reason of the process, and it waits for the open requests. The 2 reasons are a lost database and a planned stop. It is no message of the transport (decision 74).

**The reports of a run.** The contract gets 4 more reports: the run started, a node started, a node ended, and the run ended.

- "Run started" has the alias of each node.
- "Node ended" has the state, the status code and the branch.
- "Run ended" has the end state and the errors. An error has the fields of the workflows-request spec, and `errorId`. When it is the only report of a run, it also has the alias of each node (WRN-01).
- No report waits for a write of core or gives the engine an answer (decisions 73, 75).
- No report holds a value of the run. Thus a mask is not necessary.

`core.monitoring` holds the tenant of each open run of its process in memory, because a report names only the run (decision 73). The count of the waiting runs in `core.dispatch` reads this list.

**The run record.** The collection `runs` gets the start time, the stop, the sign of life, and the state of each node. 1 place holds the permitted changes of the state. Each change is a conditional update with the state and the age of the sign of life. Thus an end state does not change, also a calculated one. The watch writes all changes of a run together, at a short fixed interval, and the start and the end of a run immediately. It works for each tenant apart, because each tenant of the cloud mode has its own database (decision 11).

**The action of a node.** Its send gets the stop sign and 1 more result: the node stopped between 2 requests. It has the status code of the last page.

**The planned stop.** Core calls the engine in the shutdown phase after the web server, so no new start comes. The engine measures the 30 seconds of the spec with the injected clock. The planned stop then writes the last states itself, because the watch possibly does not run then.

**An internal error.** The application log gets the `errorId`, the run ID, and the class and the lines of the exception. The text of the exception can hold a value, so it does not go there.

The feature adds no setting, no bootstrap property and no dependency.

## Test strategy
In the unit tests of the flow, a fake executes 1 node. It holds each node until the test releases it, so 2 branches end in each order. The full-application tests send real requests to WireMock, a new exception in section 6.8.

| Criterion | Test |
|---|---|
| WRN-01 | Unit in `execution`: each row of the table of mistakes, 2 mistakes together, more than 100. Full application: the run record, and no request at WireMock. |
| WRN-02 | Unit: the sequence. Full application: 2 nodes with a reference. |
| WRN-03 | Unit: each branch, an empty branch, an IF in an IF, `wrong-result`. Full application: the state of each node. |
| WRN-04 | Unit: the 2 orders of the ends, an empty branch, a Parallel in a Parallel. Full application: 2 open requests at the same time. |
| WRN-05 | Unit: an error in 1 branch with an open node in the other one, 2 errors, the first reason. Full application: the error in the run record, and `done` for the node of the other branch. |
| WRN-06 | Unit: a stop before the first node, between 2 pages, after an authentication step, after the last node. Full application: a stop during a request, also from a second core instance. |
| WRN-07 | Full application: each access level, a locked tenant admin, a deleted sender, a run that ended. |
| WRN-08 | Full application: a read during an open request. A search for each value in the response and in the log lines at the level TRACE. |
| WRN-09 | Full application: a planned stop with an open request, a restart on the same database without a new request, an old sign of life, no answer of the database. Unit: an internal error on each thread. |

The tests use the clock and the stored runs of `testsupport`. A new fixture gives workflows with a sequence, an IF and a Parallel.

## Risks

| Risk | How the plan handles it |
|---|---|
| The workflows-run-start spec has open tasks: the connectors, the global variables and the count of the waiting runs. | The first tasks use only `request` nodes. The tasks with an `operation` node or a global variable come after them. The second feature connects the count to the report "run started". |
| The workflows-scripts feature also adds the preparation, for `script-not-supported`. | The first feature makes the preparation, and the second one adds its mistake. |
| The preparation of a large workflow holds a processor for a long time. | It lets other threads work between 2 nodes, as a calculation does. |
| A database call that never ends blocks the watch. | It holds no write, no stop and no sign of life of another tenant. Another thread measures the age of the last write for each tenant. |
| The clocks of 2 core instances are different. | 1 minute is between the stop of the engine and the calculated end (WRN-08, WRN-09). A larger difference can show an open run as `failed`. |
| A run ends while the database does not answer. | The watch tries the write again. After the time of WRN-09, the run shows `process-ended`, also after a successful last node. |
| A workflow has so many nodes that its run record is too large for the database. | The stored state of a node is smaller than the node in the workflow document, which has the same limit. A test uses the largest workflow with the smallest nodes. |
| An error in the engine leaves a secret of a run in memory. | 1 block around the full run closes the key, the execution data and the kept values of the authentication steps. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Sections 3.2, 3.3, 3.4 and 6.8 of the architecture document describe the stop, the watch and the exception of the tests.
