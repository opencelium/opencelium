# Workers: the control of a worker

## User story
As an admin, I want to stop, start and restart a worker from core, so that I do not need access to its host.

## Context
An admin sees in core that a worker has a problem, but only a person with access to its host can repair it. A process that is off cannot get a message, so a part of the worker must stay on. Sections 3.5, 5, 6.2 and 6.4 of the architecture document apply, and sections 2 and 14 of the [engine document](../../execution-engine-arch.md).

## Scope
`oc-worker.jar` has 2 processes on its host:

- The **supervisor** stays on. It sends the heartbeat of the worker and controls the worker process. The host starts only the supervisor.
- The **worker process** executes the runs.

The 2 processes use 1 data directory.

```http
POST /api/workers/{id}/start      the start of the worker process
POST /api/workers/{id}/stop       the stop of the worker process
POST /api/workers/{id}/restart    a stop, and then a start
```

Core sends a **command** to the supervisor through RabbitMQ. A request has no body. The response has the status code 202 and the entry of the worker list, and a later read shows the result. Only an OpenCelium user with the rule "installation admin" can use these endpoints (decision 22).

| Case | Response |
|---|---|
| The worker is unknown. | 404 with `worker-not-found` |
| The worker is `new`. | 409 with `worker-not-added` |
| The worker is `not-reachable`, or core has no connection to RabbitMQ. | 409 with `worker-not-reachable` |
| The messages of the worker have another format number. | 409 with its `problem`, for example `worker-upgrade-needed` |

- Core keeps no refused command. Thus no worker changes its state hours later.
- The last command counts. A start of a worker process that is on changes nothing, and a restart of one that is off starts it.

**The states.** An added worker also has these states:

| State | Meaning |
|---|---|
| `starting` | The worker process starts, or the supervisor waits before the next start. |
| `stopping` | The worker process ends. |
| `stopped` | An admin stopped the worker process. |
| `crashed` | The worker process ended by itself too many times, and the supervisor does not start it. |
| `not-answering` | The worker process is on. For 30 seconds, it does not answer the supervisor or has no connection to RabbitMQ (assumption). |

- `online` and `not-reachable` obey the [workers spec](../workers/spec.md), for the heartbeat of the supervisor. An `online` worker has none of the states above. Only an `online` worker gets a run ([workers-runs spec](../workers-runs/spec.md)).
- After each change of the state, the supervisor sends a heartbeat immediately.
- `stopping` and `starting` show immediately after the request. Thus the worker gets no new run from that time.
- In each other state than `online`, the open runs follow the rules for a worker that is `not-reachable`.
- An entry also shows `processStartedAt`, `crashes` and `lastCrashAt`. `crashes` counts from the last start by an admin, or from the start of the supervisor. Only the application log of the worker tells the cause of a crash, because a log line can hold data of a customer.

**The downtime of the open runs.** It counts from the last heartbeat that named the worker process as `online`. Core uses the time when it got this heartbeat. The worker process uses the time when the supervisor sent it, but only if the answer of core came to the worker process. Thus the worker process always ends its runs before core does.

**The stop.** The worker process does the planned stop of the [workflows-run-restart spec](../workflows-run-restart/spec.md). It ends when no request and no script is open. After 30 seconds, the supervisor ends it by force. Thus the engine of a worker waits only 25 seconds for the open requests and scripts (assumption).

- The open runs continue after the next start. After `runs.max-downtime-hours`, they fail.
- A stopped worker stays `stopped` after a restart of its host, until an admin starts it. Thus an admin can stop a worker for a repair.
- A stop is no crash for the open runs. If a worker process does not answer, it does no planned stop, and its end by force is a crash for them.

**The restart.** The worker process reads its settings again. A restart also repairs a worker that is `not-answering`. Only an admin does this, because a slow worker process can still complete its requests.

The supervisor also uses the broker connection and `oc-worker.jar`. After a change of them, the service on the host must start again.

**The crash.** If the worker process ends without a stop, also at its start, the supervisor starts it again after 5 seconds (assumption). After 5 crashes in 10 minutes, the worker shows `crashed`. With the default of `runs.max-crashes`, a run that causes the crashes fails before that. An admin can start a `crashed` worker, and a restart of its host also tries again.

**The end of the supervisor.** The worker process then does its planned stop. A new supervisor starts no second worker process before the first one ended. The host must start the supervisor again.

**The memory.** The Java options of the service apply only to the supervisor, which uses 100 MB or less (assumption). The property `opencelium.worker.max-memory-mb` gives the largest heap of the worker process. Without a value, Java uses a quarter of the memory of the host or of the container.

**The protection.**

- Core signs each command for 1 worker. The supervisor ignores a command without a correct signature or for another worker.
- A command names a heartbeat of the worker. The supervisor accepts it only for 1 minute after that heartbeat. It accepts each command 1 time, and no command from before the last one or from before its own start. Thus an old command and a wrong clock have no effect. Without a confirmation in this minute, the list shows the true state again.
- A command holds no path, no program and no value. The supervisor starts only its own `oc-worker.jar`. Thus a person who controls core cannot start another program on the host.
- The command line of the worker process holds no secret, because each system user of the host can read it.
- Core and the supervisor write each command to their application logs, and core writes the username of the admin.

**Accepted risks.**

- An admin can stop the last worker. New runs then wait and fail at their latest start time.
- A request that is open for more than 25 seconds at a stop counts as a lost request (workflows-run-restart spec).
- A worker that is `crashed` or `not-answering` at night stays off until an admin does something.
- The open runs of a worker that is `not-answering` fail at its third end by force, with the default of `runs.max-crashes`.
- Core cannot repair the host, its network or the supervisor.
- A stolen private key of core permits a stop of each worker.
- A person with the broker login can delete a command. The admin then sees no change and sends it again.

## Acceptance criteria

### The commands

- **WKC-01** Given an `online` worker, when an admin stops it, then its worker process must end after 30 seconds or less.
  1. The list shows `stopping` and then `stopped`.
  2. The worker gets no new run.
  3. After a restart of its host, it is still `stopped`.
- **WKC-02** Given a `stopped` worker with an open run, when an admin starts it, then the run must continue.
  1. The list shows `online`.
- **WKC-03** Given an `online` worker, when an admin restarts it, then the list must show a later `processStartedAt`.
  1. An open run continues.
  2. A worker that is `not-answering` gives the same result.
  3. A changed `opencelium.worker.max-memory-mb` applies.
- **WKC-04** Given a worker that is `not-reachable`, when an admin starts it, then core must answer 409.
  1. After its return, the worker does nothing.
  2. A `new` worker gives `worker-not-added`.
- **WKC-05** Given a sender without the rule "installation admin", when a command comes, then core must answer 403.

### The crash

- **WKC-06** Given an `online` worker, when its worker process crashes, then the supervisor must start it again.
  1. `crashes` is 1.
  2. An open run continues.
- **WKC-07** Given 4 crashes in 10 minutes, when the next one occurs, then the list must show `crashed`.
  1. The supervisor does not start the worker process.
  2. A start by an admin works.
- **WKC-08** Given a worker process that does not answer, when 30 seconds end, then the list must show `not-answering`.
  1. The worker gets no new run.

### The protection

- **WKC-09** Given a false command, when the supervisor gets it, then the worker process must stay as it is.
  1. An old command that comes again gives the same result.
  2. The command of another core gives the same result.

## Out of scope
- The start of the supervisor by the host. The spec `workers-setup` gives it.
- The upgrade of a worker from core.
- The restart of core.
- The cloud mode, because no OpenCelium user passes the rule there.
- 1 command for all workers, and a restart at a fixed time.
- The pause of a worker, and its own number of places.
- A notification about a worker that is not `online`.
- The application log of a worker in core.
- The screens of the frontend. They show a warning before the stop of the last `online` worker, and before the stop of a worker with open runs.

## Decisions that apply
Decisions 3, 4, 9, 13, 20, 22, 23, 26, 73, 74, 77, 78, 79, 82, 86 and 88.

The feature changes a clause of decision 9: a worker also keeps the stop of an admin. It changes a clause of decision 74: the supervisor sends the heartbeat.

## Open questions
None.
