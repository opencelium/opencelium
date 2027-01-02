# Workers: the runs on a worker: the plan

## Approach
With a broker connection, the run queue reserves a place on a worker in the `worker_runs` collection. Core seals the job message for that worker and publishes it to the queue of the worker. The worker saves it in its working file and asks core. A saved run uses this same path. Core writes its "yes" into the run record with 1 conditional write. During the run, the worker sends blocks with the changed states, and core confirms each block after its write. The heartbeats of the worker move the end of the longest downtime of its runs. Each message except the job message goes out again until it has its effect. Thus a loss of RabbitMQ or of core loses no state and no stop. The worker side is in `execution`, so the tests of core use the real one.

## Modules and packages

| Package | Change |
|---|---|
| `common.transport` | The messages of the 2 sides, the state of a node, the transport SPI |
| `execution.transport.amqp` | The queues of the runs, the `amqp` transport |
| `execution.worker` (new) | The worker side of a run |
| `execution.logging` (new) | The collection of the states of 1 run |
| `execution.engine` | A run that is saved first and starts after the answer |
| `execution.heartbeat` | The sign of a full disk, the heartbeat of core |
| `execution.secrets` | The protection of the messages of a worker, the check of the messages of core |
| `core.dispatch.worker` (new) | The places on the workers, the core side of a run |
| `core.dispatch.queue` | 1 contract for the places: this process, or the workers |
| `core.dispatch.watch` | The signs of life and the stops of these runs |
| `core.monitoring.record` | The run record, the write of a block |
| `core.workers.list` | The new fields, the heartbeat of core, the remove |
| `core.secrets.run`, `core.secrets.keys` | The seal for 1 worker, the copy of the key of a run, the open of a block, the signature of a message |
| `worker` | The beans of the engine, with QuickJS |

`execution.worker` is an execution feature, so it is not in the module `worker` (architecture 3.5). The collection of the states moves from `core.monitoring.record` to `execution`, because the 2 applications use it. `core.dispatch` uses `core.workers` and `core.monitoring`, never the reverse. They declare contracts for what only `core.dispatch` knows.

Core selects the transport at each turn. Without a broker connection, it uses its own places and the `local` transport. The run record of a run in core names no worker, so this run stays in core after a change of the settings.

## Decisions

1. **The form of the states.** What does a worker send? Options: (a) each changed node with its complete values, for example the sums of a LOOP. (b) each report of the engine as 1 event. Recommended: (a). Core needs no memory of the run, so a restart of core or a second core instance loses nothing. With (b), the worker must send all reports again after each restart of core.
   Held by: test WKJ-05, and a test with 2 core instances.
2. **The safe way of a message.** Who keeps a message until it has its effect? Options: (a) the sender, which sends it again until then. (b) RabbitMQ, with a durable queue for each kind. Recommended: (a). RabbitMQ does not know if the database has a state, and it can lose a message. Only the job message uses (b), because core sends it 1 time. Record: decision 89.
   Held by: test WKJ-05, and a test that deletes each queue during a run.
3. **The count of the places.** How does core count the open runs of a worker? Options: (a) the collection `worker_runs`, with a unique place number for each worker. (b) a count of the run records in each tenant. (c) the memory of core. Recommended: (a). The database then refuses 1 run too many, also with 2 core instances. A message of a worker names only the run, and this collection gives its tenant.
   Held by: test WKJ-02 with 2 core instances.
4. **The copy of the key of a run** (decision 87). Which key encrypts it? Options: (a) the DEK of the tenant. (b) the system DEK. Recommended: (a). Without the DEK of a deleted tenant, nobody can open the copy (decision 14).
   Held by: a test that reads the database during a run and after its end.
5. **The reason of a wait.** Where does `waitReason` come from? Options: (a) core calculates it at each read. At the latest start time, the run queue writes the end of the run with this reason. (b) core writes it into each waiting run. Recommended: (a). With (b), each change of 1 worker writes up to 1,000 run records.
   Held by: test WKJ-02, WKJ-03, and a test of the message of `start-too-late`.

## Interfaces and contracts

**The names on the broker.** The permissions of the broker login stay.

| Name | Kind | Use |
|---|---|---|
| `opencelium.jobs` | Exchange, direct | Core publishes a job message for 1 worker ID. |
| `opencelium.jobs.<worker ID>` | Queue, durable | 1 worker reads. RabbitMQ deletes it after 8 days without a reader. |
| `opencelium.runs` | Exchange, direct | A worker publishes for the ID of its core. |
| `opencelium.runs.<ID of core>` | Queue, durable | Each core instance reads. A message stays 1 minute. |

The other messages of core use the exchange `opencelium.workers`.

**The messages** (`common.transport`). The readable part has the format number, the kind, and the IDs of the worker, of the run and of the message. The protection also covers this part.

| Message | Protection | It goes out again |
|---|---|---|
| Job message | The seal (decisions 73, 77) | Never. RabbitMQ confirms it and keeps it on its disk until its latest start time. |
| Question | The key of the run | Until the answer |
| Block of states | The key of the run | Until its confirmation. The next block of the run waits for it. |
| Refused job message, list of the saved runs | The signature of the worker | Until its confirmation |
| Answer, confirmation, heartbeat of core | The signature of core | After the next message of the worker |
| Stop | The signature of core | Until the end of the run |

- The number of a message of a worker is the larger value of the clock and the last number plus 1. Thus it only goes up, also with an old data directory. Core writes only a block with a higher number, and it confirms a repeated one.
- At its start, a worker sends the list first. Then it asks for each saved run with a new number, and it reads the job messages. Core fails each other run on this worker with an older "yes" (spec). The worker entry keeps the number of the list, and an older question gets no "yes".
- Each message of core names 1 thing that exists 1 time: a question, a heartbeat or a run. Thus an old one has no effect (WKJ-09.1).
- The worker confirms a job message to RabbitMQ after its working file has it.
- For a run that is not in `worker_runs`, core answers a question with "no" and a block with a stop. It needs no key for this.
- The first fields of a heartbeat are the same for each format number, so core can show the `problem`. A heartbeat with another number gets no answer and moves no downtime.

**The contracts:**

- **The transport SPI:** each operation gets the engine of the run, because core selects the worker (decision 82).
- **The places** (`core.dispatch`): a place and its engine, or the reason of the wait.
- **The workers for a run** (`core.workers`): each worker that can take a run, with its public key.
- **The open runs of a worker** (declared by `core.workers`): their number, and their end at a remove.
- **The protection for a worker** (`core.secrets`): the published name `secrets::worker-messages` is only for `core.dispatch` and `core.workers`.
- **The saved run** (`execution.engine`): the intake saves a job message, and an answer starts it. The `local` transport does the 2 steps together.

**The collection `worker_runs`** is data of the installation (decision 20). The run ID is the document ID. A document holds the tenant ID, the worker ID, the place and the copy of the key. Core writes it before the turn and deletes it after the run record has the end state. After its first minute, the watch deletes a document whose run is not open on this worker.

**The run record.** 3 new stored fields: the worker ID, the number of the question with a "yes", and the number of the last block. No response shows them. `workerReachable` is `null` without an open run on a worker.

- The "yes" needs an added worker, and an open run on it without a stop. The first one also needs a time before the latest start time, and a later one a time in the longest downtime.
- Without a "yes", only the latest start time or a stop ends a run on a worker.
- With a "yes", the sign of life is the last heartbeat of the worker. The watch writes it for all open runs of a worker together.

**The endpoints.** No endpoint is new, and the permissions stay ([workers spec](../workers/spec.md)). The 2 reads get the fields of the spec. The 409 of `DELETE /api/workers/{id}` has the field `openRuns`. The query parameter `failOpenRuns=true` is the confirmation of the admin.

The remove deletes the worker entry first. The watch fails each run whose worker is not added.

**The settings.** No setting and no bootstrap property is new.

**The scripts.** The worker always uses QuickJS. In the cloud mode, nobody can add a worker (decision 22), so decision 80 holds.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WKJ-01, WKJ-02 | Full-application tests of core with 2 real worker sides and RabbitMQ |
| WKJ-03 | Full-application tests with another format number, and with a working file that cannot write |
| WKJ-04, WKJ-06 | Full-application tests with a held request and a held answer. Unit tests of the worker side |
| WKJ-05 | Full-application tests with the relay before RabbitMQ and a second start of core |
| WKJ-07, WKJ-08 | Full-application tests with the moved clock |
| WKJ-09 | Unit tests of each message. 1 full-application test reads all bytes that RabbitMQ gets. |

More tests:

- **The turn:** after a crash of core at each write, the run has an end and its place is free at the latest start time.
- **The lost data:** a worker with an empty or an old data directory leaves no open run.
- **The lost database:** the worker ends its run first.
- **The change of the settings:** an open run completes in core, also after a restart.
- **The stop and the "yes" at the same time:** only 1 write changes the run.
- **The module `worker`:** 1 full-application test with RabbitMQ.
- **The logs:** no line has a value of a run.

## Risks

| Risk | How the plan handles it |
|---|---|
| RabbitMQ does not confirm a job message. | The run starts, or it fails at its latest start time. |
| RabbitMQ refuses a message above its limit and closes the channel. The default of RabbitMQ 4 is 16 MB. | Each job message has its own channel. A test with a low limit reads the real answer. |
| The states of 80,000 nodes are above this limit. | A block has 1 MB or less. |
| Many runs send many blocks. | A run sends 1 block each 2 seconds or less often. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done, with the 2 real jars.
- Architecture 6.9 and CONTRIBUTING 8 have `worker_runs`, the limited name `secrets::worker-messages`, and the module `worker` in the rule on QuickJS.
- The task that changes a behaviour also corrects the closed specs:

| Task | Spec and clause |
|---|---|
| The reason of a wait | workflows-run-start: `transport-not-available`. workflows-run-limits: the places, the turn with a broker connection, the reason in the run record |
| The execution on a worker | workers: "No run goes to a worker" |
| The last task | "Out of scope" of the workers spec and of the specs of a run |
