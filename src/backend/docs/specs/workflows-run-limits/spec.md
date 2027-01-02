# Workflows: the limits of the runs

## User story
As an OpenCelium user, I want a run to wait for its turn when too many runs are open, so that OpenCelium stays available.

## Context
Without a limit, many runs together can use all memory of core. Each trigger must have the same limits, so the triggers share 1 run queue. Sections 3.4, 6.3, 6.4 and 6.6 of the architecture document apply, and sections 2, 3, 13, 16 and 17 of the [engine document](../../execution-engine-arch.md).

## Scope
A run has 3 steps:

1. **Trigger:** an OpenCelium user, a schedule or a webhook is the reason why the run begins.
2. **Dispatch:** core examines the workflow, gathers the data and gives the job message to the engine.
3. **Run:** the engine executes the workflow.

A run waits in the **run queue** of its tenant. At its **turn**, the dispatch starts. From its turn to its end state, a run is **open** and uses 1 **place**.

**The start.** `POST /api/workflows/{key}/runs` examines 3 points in this sequence:

| Point | Response, if not |
|---|---|
| The sender can start the workflow. | 401, 403 or 404 (workflows-run-start spec) |
| With the choice `skip`, no run of the workflow waits or is open. A test run does not count (workflows-test-run spec). | 409 with `run-skipped` (assumption) |
| The run queue has space. | 429 with `too-many-waiting` |

- Each other start gets 201 and the run record with `waiting`, without a wait for a place.
- A skipped start keeps no run record, because the sender sees the response. The same applies to a start with 429 (assumption). The text of a 429 names the setting and the limit. When the 2 limits are reached, it names the setting of the tenant (assumption).
- The run record waits, with the workflow, the sender and the time. The start data of a call waits next to it (workflows-webhooks spec). Core keeps no job message, because 1,000 job messages are too large to keep.
- During the wait, `workflow.revision` is `null`, and `workflow.name` is the name at the start (assumption). The run record shows no position (assumption). It shows a reason of the wait only with a broker connection in the settings ([workers-runs spec](../workers-runs/spec.md)).

**The turn.** Core does the checks and gathers the data of the workflows-run-start spec at the turn. Thus the run uses the last saved version of the workflow, and the access levels and the settings of that moment. Only a read of the run record shows an error.

- A locked or deleted sender fails the run with `sender-locked`, because a lock must stop a stolen account. In the cloud mode, core knows no lock.
- After the delete of a workflow, its waiting runs do not start. At its turn, such a run fails with `workflow-not-found`, but a read gives 404 (assumption). The workflows-run-log spec gives the end of its run record.
- An unexpected error at the turn fails the run with `internal-error` (workflows-run spec), because the start has no response for it (assumption).
- Each run gets 1 turn, from 1 core instance. If that process ends before the run starts, the workflows-run-restart spec applies.
- Each core instance makes only 2 job messages at the same time, because 1 can use much memory (assumption).

**The places.** Each process that executes workflows has its own places: core in the monolith, or each worker. Thus 2 core instances with 20 places execute 40 runs. The [workers-runs spec](../workers-runs/spec.md) gives the places of a worker. With a broker connection in the settings, a run gets no place of core, and it waits. A run that has a place of core keeps it after a change of the settings.

**The sequence.**

- The oldest run in the run queue gets its turn first. No run has a priority (assumption).
- A run that must wait for its own workflow does not stop the runs after it.
- A free place gives a turn immediately, and through another core instance 5 seconds later or earlier (assumption).
- In the cloud mode, each tenant also has a limit of open runs. When all places are in use, the next place goes to the tenant that waits longest for a turn (assumption).
- The 2 limits of the run queue, the limit of a tenant and the second start apply to all core instances together. A run that still waits after its latest start time does not count.
- A test run counts in each limit except the one of 1 workflow, because it uses the same memory (workflows-test-run spec).

**The second start.** The workflows-settings spec gives the meaning of `parallel`, `wait` and `skip`. The default is `parallel` for each trigger, because a run of 10 minutes can start each 2 minutes.

- With `wait`, a run gets its turn when its workflow has no open run, also with a broker connection (assumption). A test run does not count (workflows-test-run spec).
- With `skip`, only 1 run of the workflow waits or is open. After a change to `skip`, the runs that already wait follow `wait` (assumption).
- In `appliedSettings`, `secondStart` is 1 value, because the default is the same for each trigger.

**The longest run time.** After the applied `maxDurationSeconds` (workflows-settings spec), the stop procedure fails the run with `run-too-long` (assumption). The time starts at `startedAt`, so the wait does not count. An open request or calculation can still end, and the `message` has the limit. If the stop prevents nothing, the run keeps the state of its usual end (assumption). An open run keeps the limit from its turn.

**The settings.** They are installation settings:

| Setting | Meaning | Default |
|---|---|---|
| `runs.max-parallel` | The places of each core process | `20` |
| `runs.max-parallel-per-tenant` | The open runs of 1 tenant, only in the cloud mode | `5` |
| `runs.max-waiting` | The waiting runs of 1 tenant | `1000` |
| `runs.max-waiting-per-workflow` | The waiting runs of 1 workflow | `500` |

- Each value is 1 or more, without an upper limit (assumption, also the names).
- A change applies without a restart (assumption). A lower limit stops no open run and removes no waiting run.
- Who changes them in the cloud mode is an open decision of the architecture document. Later, the Service Portal can change the tenant limit.

**A restart.** The open runs get their places first, also above the limit (workflows-run-restart spec). The waiting runs keep their sequence and their latest start time. During a planned stop, core gives no turn.

**Accepted risks.**

- A mistake in a workflow shows only at the turn, and a changed workflow applies to its waiting runs.
- With `parallel`, 2 runs of 1 workflow can write the same data 2 times. A run of 10 minutes that starts each 2 minutes always uses 5 places, the full limit of a cloud tenant.
- 1 OpenCelium user with 2 workflows can fill the run queue of the tenant. All other starts then get 429.
- Starts at the same time can put some more runs into the run queue than its limits permit.
- The places limit the number of runs, not their memory. A few large runs can use all memory of core.
- A run with very many secrets can delay other turns for more than 1 minute.
- Slow scripts can make the scripts of other runs wait (workflows-scripts-run spec). The limits only make this risk smaller.
- During a downtime of core, an open run counts in the limits and for the second start (workflows-run-restart spec).
- A damaged run record can hold its workflow until an operator repairs the record. With `wait`, the next run waits, and with `skip`, each start gets 409. The application log names the run (assumption).
- Clocks that differ by more than 4 minutes, or a process that pauses for 5 minutes, can end an open run with a stop. The next run then starts too early, also with `wait`.
- A sender who lost `execute` keeps its waiting runs.
- After a long wait, also with `wait`, a run fails with `start-too-late`.

## Acceptance criteria

### The run queue

- **WRL-01** Given a free place, when an OpenCelium user with `execute` starts a workflow, then the response must show `waiting`.
  1. The status code is 201.
  2. A later read shows `running` or an end state.
  3. With an error in the checks, a later read shows `failed`.
- **WRL-02** Given no free place, when a workflow starts, then its run must wait until an open run ends.
  1. The oldest waiting run starts first.
  2. A higher `runs.max-parallel` starts waiting runs without a restart.
  3. With 50 places, 50 runs are open together, and each one completes.
- **WRL-03** Given a waiting run, when its workflow changes, then the run must use the changed version.
  1. The run record then shows that revision number.
  2. An owner who lost `execute` on a connector gives `connector-not-usable`.
  3. A locked sender gives `sender-locked`.
- **WRL-04** Given 500 waiting runs of a workflow, when it starts again, then the status code must be 429.
  1. The code is `too-many-waiting`, and core keeps no run record.
  2. Another workflow gets 201.
  3. After 1,000 waiting runs of the tenant, each workflow gets 429.
- **WRL-05** Given waiting runs, when core starts again, then each run must start 1 time, in the same sequence.
  1. 2 core instances also start each run 1 time.
  2. After its latest start time, a run shows `start-too-late`.
  3. A run with a stop does not start.

### The second start

- **WRL-06** Given `wait` and an open run, when the workflow starts again, then the new run must start after its end.
  1. 2 core instances give the same result.
  2. A later run of another workflow starts before it.
  3. Without a choice, the new run starts immediately.
- **WRL-07** Given `skip` and an open run, when the workflow starts again, then the status code must be 409.
  1. The code is `run-skipped`, and core keeps no run record.
  2. A waiting run gives the same result.
  3. Of 2 starts at the same time, 1 gets 409.

### The longest run time

- **WRL-08** Given an open run, when its longest run time ends, then the run must fail with `run-too-long`.
  1. An open request ends, and no later node starts.
  2. The wait in the run queue does not count.
  3. Without a choice, the admin limit applies.

### The tenants

- **WRL-09** Given 5 open runs of a cloud tenant, when it starts another run, then that run must wait.
  1. A run of another tenant starts.
  2. 2 core instances together give the same result.
  3. Without a free place, the tenants take turns.

## Out of scope
- The schedules, the webhooks and their data, the workers and the broker.
- The count of the skipped starts of a schedule (workflows-schedules spec), and a refused start by a webhook.
- The execution quota, the list of the runs, and the life of a run record.
- The limits of the requests, and the second start of a test run.
- The migration. A converted workflow gets `wait`, because OpenCelium 5 executes 1 run of a schedule at a time (assumption).
- The notifications, the confirmation of a moved workflow, and the screens of the frontend.

## Decisions that apply
Decisions 3, 4, 7, 9, 11, 13, 15, 16, 19, 20, 22, 24, 56, 60, 69, 70, 72, 73, 74, 75 and 82.

The schedules, the webhooks and the workers must follow decision 82.

## Open questions
None.
