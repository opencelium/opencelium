# Workflows: the limits of the runs: the plan

## Approach
A start does the 3 checks of the spec and writes the run record. In each core instance, 1 background task, the **queue task**, gives the turns. It examines the run queue after a start, after the end of a run, and at a short fixed interval. With a free place, it selects the tenant and the oldest run that can start. Then 1 conditional write gives that run its turn. The same write puts the **reservations** of the run into its run record, and the write of the end state removes them. Thus the database keeps `wait`, `skip` and the limit of a tenant exact.

After the turn, core does the checks and gives the job message to the transport. The engine compares the longest run time with its clock.

## Modules and packages

| Package | Content |
|---|---|
| `execution.engine` | The longest run time in the stop sign, and the report of a run that comes too late |
| `core.tenant` | The indexes of a tenant collection in the database of each tenant |
| `core.authz` | The lock state of the stored sender of a run |
| `core.workflow` | 1 value for the second start, and the read at a turn |
| `core.monitoring` | The waiting runs, the turn, the reservations and the calculated end |
| `core.dispatch` | The contract of the start, for each trigger |
| `core.dispatch.queue` | The start, the queue task, the places, and the tenants with waiting runs |
| `core.dispatch.job` | The checks before a run, and the job message |
| `core.dispatch.watch` | The watch and the stop of the workflows-run feature |
| `core.trigger` | The responses of a start |

- The queue uses the database, so it is in `core` (decisions 9, 73). The places are there too, because a run uses its place before the engine gets it.
- Each part of `core.dispatch` gets a sub-package (design guide, rule 12). The queue uses the job part, not the reverse. `core.dispatch.shared` holds the types of 2 or more parts.
- `core.monitoring` owns the run records, so it writes each turn. The queue gives it the rule.
- The 2 deployment shapes use the same queue. A turn also needs 1 of the 2 dispatches of the spec.

## Decisions

1. **The exact rules over several core instances.** Core uses no database transaction. What keeps `wait`, `skip` and the limit of a tenant exact (WRL-06, WRL-07, WRL-09)? Options:
   - (a) Reservations in the run record. A run reserves its workflow: from its start with `skip`, and from its turn with `wait`. In the cloud mode, each turn also reserves 1 numbered place of the tenant. 2 unique indexes refuse a second run with the same reservation.
   - (b) 1 document for each tenant, with the list of its open runs.
   - (c) A lock of the run queue for each tenant, with an end time.

   Recommended: (a). The turn and its reservations are 1 write, and so are the end and the release. With option (b), a crash between 2 writes leaves a place without a run. Option (c) adds a second time limit next to the sign of life. In a trial with 8 clients, option (a) kept a limit of 5. A count before the write gave 6 open runs.
   Held by: test: WRL-06.1, WRL-07.3 and WRL-09.2.

2. **The tenants with waiting runs.** In the cloud mode, each tenant has its own database. How does a core instance find the waiting runs, and which tenant is next (WRL-09.3)? Options:
   - (a) The collection `run_queues` in the database that the yml file names. 1 small document for each tenant with waiting runs holds the tenant ID and the start of the wait for a turn.
   - (b) The queue task asks the database of each tenant.

   Recommended: (a). Decision 11 puts the state of the scheduler into that database. 1 query gives the sequence of the tenants. The work of option (b) grows with each tenant.
   Held by: test: WRL-05 and WRL-09.

3. **The indexes in the cloud mode.** The reservations need their indexes in the database of each tenant. What makes them? Options:
   - (a) The tenant-document access, before the first operation of a process on a collection of that tenant.
   - (b) The Service Portal, with the database.
   - (c) Core at its start, for all tenants.

   Recommended: (a). It also works for a tenant that comes after the start. With option (b), each new index needs a change of the Service Portal. With option (c), many tenants make the start slow. This feature uses (a) for the run records. It closes the open decision "The database of the indexes of a tenant collection in the cloud mode". Candidate for section 7 of the architecture document: record 83.
   Held by: test: WRL-09.2, with 1 database for each tenant.

4. **The sequence of the waiting runs.** What gives it (WRL-02.1, WRL-05)? Options:
   - (a) The time of the request.
   - (b) A number from the database for each start.

   Recommended: (a). It needs no more data. Different clocks change only the sequence of runs in that difference. Option (b) is exact, but nobody sees the effect.
   Held by: test: WRL-05. Review: the clocks.

5. **A calculated end.** A read calculates `process-ended` and `start-too-late`, and nothing writes them. What releases the reservations of such a run? Options:
   - (a) The queue task for a tenant, and a start with `skip` for its workflow. They write the end state before they examine a rule.
   - (b) A cleaning task that examines each tenant.

   Recommended: (a). It uses the rule of the read, so a read shows the same state. `start-too-late` applies only before the turn. After the turn, only an old sign of life ends a run from outside the engine. Option (b) needs a list of all tenants.
   Held by: test: a crash with `wait`, `skip` and the limit of a tenant.

6. **The end of the longest run time.** What starts the stop procedure (WRL-08)? Options:
   - (a) The stop sign. It compares the clock each time that a step reads it.
   - (b) A timer for each run.

   Recommended: (a). The stop procedure interrupts no open request (decision 72), so a timer stops nothing earlier.
   Held by: test: WRL-08.

7. **The load test.** How does the build show 50 open runs (WRL-02.3)? Options:
   - (a) A full-application test. The external system answers only when 50 requests are open together.
   - (b) A program outside the build.

   Recommended: (a). It measures no time, so a slow computer gives the same result. A person can forget option (b).
   Held by: test: WRL-02.

## Interfaces and contracts

**The endpoints.** A start needs `execute`, and the 2 reads need `view`.

| Endpoint | Contract |
|---|---|
| `POST /api/workflows/{key}/runs` | 201, 403 `access-denied`, 404 `workflow-not-found`, 409 `run-skipped`, 429 `too-many-waiting`, 500 `start-failed` |
| `GET /api/runs/{run}` | `workflow.revision` can be `null`. |
| `GET /api/workflows/{key}` | `appliedSettings.secondStart` is 1 text. |

**The start.** Each trigger uses 1 operation. Its 4 results are the run record, an unknown workflow, a skipped start, and a full run queue with its setting.

**The settings.** The 4 settings of the spec are runtime settings: core reaches a database without them, and they give access to nothing. The queue task reads them from the database each time, so the open decision on the change notifications stays open. The feature adds no bootstrap property and no dependency.

**The run record.** The collection `runs` gets the user ID of the sender, the time of the turn and the reservations. No response shows them. The turn removes the user ID, and so does the write of a calculated end.

- The turn writes the first sign of life, so the rule for a crash also applies before the start.
- Core writes the name and the revision number when it reads the workflow at the turn.
- A stop before the turn writes the end state, because no engine has the run.

**The collection `run_queues`.** It is data of the installation (decision 20). A start writes the document of its tenant before the run record and again after it. The queue task removes a document without a waiting run only if no start changed it. Thus a crash or a start at the same moment loses no run. After the 2 together, the run waits for the next start of its tenant.

**The access at the turn.** The access control gives the lock state of the sender, and a deleted sender counts as locked. `core.workflow` gives the workflow without an access level, through an operation for `core.dispatch` only.

**The reports.** The report of the end of a run carries `start-too-late` and `run-too-long`, so `common.transport` gets no new report. The engine reports each run that it gets. If not, the place stays in use.

**The other specs.** The PR of each function changes these texts, and it shortens "The other specs" of `spec.md`.

| PR of | Spec | Text |
|---|---|---|
| The second start | workflows-settings | The default, the example of `appliedSettings`, WFS-09 |
| The run queue | workflows-run-start | The checks and the data, "A later change of the access", `too-many-waiting`, `starts-busy`, `runs.max-waiting-size-mb`, WRS-07.2, WRS-10, the accepted risks of these points and of a locked sender |
| The run queue | workflows-run | The accepted risk on the number of runs, the case of `internal-error` |
| The end of a crashed run | workflows-run | `start-too-late` after a crash |
| The longest run time | workflows-run | The accepted risk on the duration |

## Test strategy
Each test of 2 core instances starts the application 2 times on 1 database, with the clock of `testsupport`.

| Criterion | Test |
|---|---|
| WRL-01, WRL-03, WRL-04 | Full application, with stored runs for the limits |
| WRL-02 | Full application: the sequence, a higher setting, and 50 open runs. WireMock needs more than its 25 default threads. |
| WRL-05 | Full application: a restart, 2 core instances, a stop before the turn |
| WRL-06, WRL-07 | Full application: 2 core instances, parallel starts, a crash |
| WRL-08 | Unit in `execution`: each step that reads the stop sign. Full application: the run record. |
| WRL-09 | Full application in the cloud mode: a test connection resolver gives 2 tenants their own databases. |

**The memory.** The load test uses small runs, so it does not show their memory.

- Measured: a body of 20 MB needs up to 249 MB for a short time (engine document, section 17).
- Limited: the path evaluations, the calculations and the scripts (decisions 69, 71, 81).
- Assumed: the memory is sufficient for 20 usual runs. No limit applies to all data of 1 run.

A hand test measures 20 and 50 open runs, each with a response of 1 MB.

## Risks

| Risk | How the plan handles it |
|---|---|
| Tasks 4 to 7 of the workflows-run feature change the same packages. | A task in these packages starts after them and uses their stop sign, watch and sign of life. |
| The engine ends a run without a report. | A unit test examines each path of the run intake. |
| A stop comes between the turn and the engine. | The watch gives the stop to the engine again until the run ends. |
| Many runs of 1 workflow wait with `wait`. | The query for the next run ignores this workflow and uses an index. |
| An admin lowers the limit of a tenant. | Each open run above the limit makes the permitted numbers fewer. |
| The database of 1 tenant does not answer. | The queue task examines each tenant apart. |
| The second start changes, and an earlier run has no reservation. | The queue task and a start with `skip` also examine such runs. A turn at the same moment uses the earlier choice. |
| The clocks are different, or a process pauses. | The spec accepts it. The watch stops an open run that another core instance ended. |
| 2 core instances select the same tenant at the same moment. | It gets 2 turns, and then the other tenants are first. |
| The other tenant collections have their indexes only in the database of the yml file. | The self-host mode has only that database. The cloud mode needs decision 83 for each collection. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The build rule for the tenant documents names the repository of `run_queues`.
- The PR text has the memory numbers.
