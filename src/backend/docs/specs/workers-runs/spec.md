# Workers: the runs on a worker

## User story
As an admin, I want the workers to execute the runs, so that my installation can execute more runs at the same time.

## Context
1 process has limited places, so a large installation needs more processes. Sections 3.4, 5, 6.2 and 6.5 of the architecture document apply, and sections 2, 3, 10, 14, 16 and 17 of the [engine document](../../execution-engine-arch.md).

## Scope
With a broker connection in the settings, each new run goes to 1 worker, and core executes no run itself. Without this setting, core executes the runs.

A run on a worker has the same nodes, states, errors and limits as in core. In the self-host mode, a worker also runs scripts in QuickJS.

**The choice of the worker.** At the turn of a run, core selects a worker with these properties:

- It is `online` ([workers spec](../workers/spec.md)).
- It has a free place.
- It has no `problem` in the worker list.

Core sends the job message 1 time, to the worker with the most free places.

**The places.** The setting `runs.max-parallel` gives the places of each worker. Core counts the open runs of each worker, for all core instances together.

**The worker list.** Each entry also shows `places`, `openRuns` and `problem`:

| `problem` | Case |
|---|---|
| `worker-upgrade-needed` | The messages of the worker have an older format number than the ones of core. |
| `core-upgrade-needed` | The messages of core have the older format number. |
| `cannot-save` | The worker cannot write its working file, for example on a full disk. |
| `null` | The worker can take runs. |

All messages between core and a worker have 1 format number. The admin can upgrade core and the workers in any order. Until then, a worker with another number counts as `not-reachable` for its open runs.

**The wait.** Without such a worker, the run waits in the run queue. The run record shows the reason in `waitReason`:

| `waitReason` | Case |
|---|---|
| `broker-not-reachable` | Core has no connection to RabbitMQ. |
| `no-worker` | No worker is `online`. |
| `worker-not-ready` | Each `online` worker has a `problem`. |
| `no-free-place` | No `online` worker without a `problem` has a free place. |
| `null` | The run has its turn, or it waits for another reason. |

- The first row that applies counts.
- A free worker gives a turn 5 seconds later or earlier (assumption).
- At its latest start time, the run fails with `start-too-late`. The message names the reason of the wait. If core examines the run more than 1 minute later, for example after a stop of core, the message names no reason (assumption).

**The question before a run.** Before a worker starts a run, it asks core "can this run go on?". After a restart, it asks before it continues a run. During a run, it asks nothing.

- Core answers "yes" only for an open run of this worker without a stop. After a "no", the worker sends nothing and deletes the data of the run. If the run has a stop, it then shows `stopped`.
- Without an answer, the run waits, and the worker asks again.
- Without a "yes" until the latest start time, the run fails with `start-too-late`. A later "yes" does not start it. Core selects no other worker.
- A job message that comes a second time gives no second run and no error.
- At its start, a worker tells core which runs it has. A run with a "yes" that the worker does not have fails with `saved-data-not-usable` (workflows-run-restart spec).

**The states.** The worker sends each state to core, and a read shows it 5 seconds later or earlier (assumption). When RabbitMQ or core does not answer, the run continues, and the worker sends the states later. A restart of RabbitMQ loses no job message, no stop and no state.

**The stop.** Core sends the stop of an open run to its worker. A run without a "yes" shows `stopped` immediately and sends nothing.

If the worker is `not-reachable` for 5 minutes, the run shows `stopped` ([workflows-run-restart spec](../workflows-run-restart/spec.md)). `errors` then has `worker-not-reachable`. The message tells that the worker possibly sent more requests.

**A worker that does not answer.** Core answers a heartbeat of a worker with its own, after the database has that heartbeat. Thus a lost database is a downtime for the worker too. The workflows-run-restart spec gives the rules for a downtime. For core, the downtime starts at the last heartbeat that it got. For the worker, it starts when it sent the last heartbeat that core answered. Thus the worker is always earlier. The [workers-control spec](../workers-control/spec.md) gives the times with a supervisor.

- If the worker is `not-reachable`, `workerReachable` in the run record is `false`. The run keeps its state.
- After `runs.max-downtime-hours`, core fails the run with `downtime-too-long`. The worker ends its runs 5 minutes earlier with the same code.
- When the database does not answer, the worker ends its runs with `downtime-too-long`. Thus no run on a worker shows `database-lost`.
- When core fails a run itself, it sends a stop to the worker.
- When a worker sends a state of a run that has an end state, core answers with a stop. The worker then deletes the data of the run.

**The remove of a worker with open runs.** Core answers 409 with `worker-has-open-runs` and the number of the open runs. After the admin confirms this in a second request, the runs fail immediately with `worker-removed`, and the worker gets a stop for each run. The message tells that the worker possibly sent more requests.

**A change of the broker connection.** Core refuses no change. An open run completes where it started, also after a restart.

- After a new address or a new broker login, the open runs go on when the worker connects with the new values.
- Without a broker connection in the settings, each worker counts as `not-reachable`.

**The size.** If RabbitMQ refuses a job message because of its own limit, the run fails with `job-message-too-large`. The message names that limit.

**The protection.**

- Only the selected worker can open the job message.
- The worker encrypts each state with the key of the run. Core accepts a state only for an open run, only with this key, and each state 1 time.
- Without this key, a worker signs its report of a refused job message and the list of its runs.
- Core signs each message to a worker, but not its public key (workers spec). A worker ignores a message without a correct signature, a message for another worker, and an old message. An answer applies only to its question.
- On RabbitMQ, only the IDs, the format number and the kind of a message are readable.
- Only the application log of core names the worker of a run, because the name can be a host name.

**Accepted risks.**

- A worker without a connection to RabbitMQ can send requests for a `stopped` or `failed` run. This ends at its return or at the longest downtime. The next run can send the same data.
- After the loss of a worker, its runs keep their state until a remove, a stop or the end of the longest downtime. With `wait` or `skip`, they block their workflows.
- RabbitMQ can lose messages, and a person with the broker login can delete them or hold them back. Then a run fails, a stop comes late, or a run shows an old state.
- Each added worker can read the secrets of each run that it gets, also of different tenants.
- A worker with an incorrect clock can fail a run too early.
- After an upgrade of core only, the open runs on the workers show no change. They fail after the longest downtime.
- A job message can wait for a stopped worker until its latest start time, with old data.
- Each worker counts the limits of a connector for its own requests only (connectors-limits spec).
- Core does not know which external systems a worker can reach. Each worker must reach all external systems of the installation. If a worker cannot reach a system, a run on it can fail, and the same run on another worker can succeed.

## Acceptance criteria

### The choice of the worker

- **WKJ-01** Given 2 `online` workers without an open run, when 2 runs start, then each worker must execute 1 run.
  1. Core executes no run.
  2. The run records show the state of each node.
  3. The worker list shows `openRuns` 1 for each worker.
- **WKJ-02** Given no free place on the workers, when a run starts, then it must wait with `no-free-place`.
  1. After the end of an open run, it starts.
  2. Without an `online` worker, it shows `no-worker`.
  3. Without a connection to RabbitMQ, it shows `broker-not-reachable`.
- **WKJ-03** Given only workers with another format number, when a run starts, then it must wait with `worker-not-ready`.
  1. The list shows the `problem`.
  2. After the upgrade of a worker, the run starts.
  3. A worker with a full disk gives the same result.

### The run

- **WKJ-04** Given an open run on a worker, when an OpenCelium user stops it, then no new request must go out.
  1. The run shows `stopped`.
  2. A stop before the "yes" of core gives the same result.
- **WKJ-05** Given an open run on a worker, when RabbitMQ stops for 10 minutes, then the run must continue.
  1. The run record later shows each state.
  2. A stop of core gives the same result.
- **WKJ-06** Given a restart of a worker, when core ended its run before, then the worker must send no request.
  1. Without an answer of core, the run waits.
  2. A job message that comes a second time gives 1 run.

### The loss of a worker

- **WKJ-07** Given an open run, when its worker ends, then the run record must show `workerReachable` `false` after 30 seconds.
  1. After the next start of the worker, the run continues.
  2. After `runs.max-downtime-hours`, it shows `downtime-too-long`.
  3. A stop shows `stopped` after 5 minutes, with `worker-not-reachable`.
- **WKJ-08** Given a worker with 3 open runs, when an admin removes it, then core must answer 409 with this number.
  1. After the confirmation, the runs fail with `worker-removed`.
  2. The worker sends no new request.

### The protection

- **WKJ-09** Given a false message, when core or a worker gets it, then the receiver must ignore it.
  1. An old message that comes again gives the same result.
  2. A worker cannot open the job message of another worker.
  3. RabbitMQ gets no readable value of a run.

## Out of scope
- The start, the stop and the restart of a worker process (`workers-control`), and its setup wizard (`workers-setup`).
- The number of places for each worker, the pause of a worker, and the worker groups.
- The continuation of an open run on another worker.
- A connector test through a worker. Core sends the test request, also when only a worker can reach the external system.
- The run log.
- A `custom` transport, and the workers in the cloud mode.
- The screens of the frontend.

## Decisions that apply
Decisions 4, 9, 13, 14, 20, 21, 22, 23, 72, 73, 74, 75, 77 to 80, 82, 86, 87 and 89.

The feature closes these open decisions:

- "The stop of a run in the queue of the broker"
- "The events of a worker"
- "The proof that a stop comes from core"
- "The limit of runs of a worker"
- "Payload encryption and key distribution"

It changes clauses of decisions 4, 11, 14, 73, 74, 77, 78, 82 and 87. They are about a broker that does not answer, the format number, the signed messages and the question of a worker. The other clauses are about the tenant of an event and the copy of the key of a run.

## Open questions
None.
