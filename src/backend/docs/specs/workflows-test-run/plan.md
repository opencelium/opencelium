# Workflows: the test run: the plan

## Approach
The start examines the content with the rules of a save. Then it keeps the content as the draft of the run log, under the run ID, and writes a usual run record. The run waits in the run queue. At its turn, core makes the job message from this content, with the tester as the owner. From there, the path of each other run applies, in core and on a worker. Each block of the run log names the rounds that it has. Thus core opens only the blocks of 1 round, and the browser asks again at an interval. A worker sends its run log in parts through the path of its states. The delete of a test run uses the delete of the run log feature, with its own rule.

## Modules and packages

| Package | Change |
|---|---|
| `common.transport` | The rounds of a block, the 2 messages of a run log, the limit for a body |
| `execution.logging` | The rounds of a block, the limit for a body |
| `execution.worker` | The run log of a run on a worker, in parts |
| `worker` | The wiring turns the run log on |
| `core.trigger.request` | The endpoint of the start, the sample data |
| `core.workflow.check` | The check of the content for a test run |
| `core.dispatch.queue`, `core.dispatch.job` | The start and the turn of a test run |
| `core.dispatch.watch` | The look at the lock state of the testers |
| `core.dispatch.worker` | The parts from a worker |
| `core.monitoring.record` | The new fields, the access to a run |
| `core.monitoring.log` | The content, the reads of the steps |
| `core.monitoring.life` | The life of a test run |
| `core.authz` | The rule "tester" |

`core.trigger` has the endpoint, because it has each other start. `core.workflow` cannot have it: `core.dispatch` uses `core.workflow`, and the reverse gives a cycle.

**The order.** The start needs task 5 of the [run log tasks](../workflows-run-log/tasks.md), and the life needs task 7. The run log of a worker needs task 5 of the [workers-runs tasks](../workers-runs/tasks.md).

## Decisions

1. **The place of the content.** Options: (a) the collection `run_log_drafts`, with the run ID as the document ID. (b) a new collection of `core.dispatch`. (c) the run record. Recommended: (a). The download shows the same content as `draft` until the end of the life. With (b), core keeps it 2 times, or the log collector needs a contract to `core.dispatch`. With (c), each write and each look of the watch moves up to 5 MB.
   Held by: test TST-09.2, and a test of the `draft` in the download after an examination.
2. **The key of the saved workflow.** Options: (a) in its own field, and the run record has no workflow key. (b) in the field of the workflow key, with a filter in each search. Recommended: (a). The second start, the limit of 1 workflow, the last run and the examination search by the workflow key. They then leave each test run out. The turn changes: it accepts a run without this key. With (b), 1 search without the filter shows a test run to other OpenCelium users.
   Held by: test TST-04.2, TST-08, and a test that deletes the saved workflow.
3. **The steps of 1 round.** Options: (a) each block of facts has an indexed list of the rounds of its reports. (b) 1 document for each step. (c) a read of all blocks. Recommended: (a). 30,000 steps with (b) need approximately 9 MB, and the compressed facts need less than 1 MB (assumption). With (c), each look of the browser opens the full run log.
   Held by: a test that counts the read blocks for 1 of 10,000 rounds.
4. **The stop after a lock.** Options: (a) the watch of the open runs reads the lock state of the testers each 30 seconds (assumption). (b) the user feature calls a contract at a lock and at a delete. Recommended: (a). It also works after a restart and for a tester with a delete mark, and the user feature needs no new contract. The run record keeps the reason of the stop. Core writes or calculates each end of this run as `failed` with it, also after a restart. Thus the engine and the transport SPI have only 1 kind of stop.
   Held by: test TST-08.3, with the lock in another core instance and with a restart.
5. **The complete bodies.** Options: (a) the job message has its own limit for a body, and a test run has none. (b) the job message has the mark of a test run. Recommended: (a). The engine then has no rule for a test run, and core adds `test` to `run-started` in the download, as it does with the `draft`.
   Held by: test TST-06, with a field that reads the body.
6. **The run log of a worker.** Options: (a) own messages with own confirmations. (b) the block of the states also holds the reports. Recommended: (a). A large body then does not hold the states of the nodes. The price: 1 more kind of message. Only the end state waits for the last block of the run log (spec).
   Held by: test TST-07, and a test with a body of 20 MB on a worker.

## Interfaces and contracts

**The content of a test run** (`workflow::tests`, a new published name of `core.workflow`).

- The check gets the body and the tester. It gives the content and the field `sample`, or the response of a refused save. It examines each node as a new node, and it uses `key` for the workflow limits and for the settings.
- The turn gets from the content what it gets from a saved workflow. The tester is the owner, and the key, the name and the revision number can be missing.
- The workflow feature handles the start as 1 of its workflow requests.

**The start data.** `core.trigger` makes the start data from `sample` with the rules of a call. It waits in `run_start_data`, as for a webhook. The run record tells if it exists, because `startedBy` is an OpenCelium user.

**The access to a run** (`core.monitoring`). 1 operation gives the access of an OpenCelium user to a run, for the read, the stop, the download and the steps. For a test run, it asks the rule "tester" of the access control (decision 22). For each other run, it asks the workflow feature.

**The run record.** It gets the mark `test` and the key of the saved workflow. It also gets 2 fields that no response shows: the mark of the sample data, and the reason of a stop by core. An index on the tester and the end has only test runs. It finds the open, the waiting and the newest ended test runs of 1 tester.

**A block of the run log.**

- It names each round of its reports: the LOOP and the numbers of `round`. A report outside each LOOP has its own entry.
- It has the number of the rounds that ended in it, for each execution of a LOOP. The sum gives `rounds` of a LOOP that is open.
- These values are facts, so they are readable in the database.
- Core writes the facts of a block after its data, in the 2 shapes.

**The messages of a worker.** They use the exchange `opencelium.runs` and the form of the workers-runs plan.

| Message | Protection | It goes out again |
|---|---|---|
| Part of the data | The key of the run | Until its confirmation |
| Block of facts | The key of the run | Until its confirmation |

The worker divides the data of a block. Each part is 1 document of `run_log_data`, so `common.transport` has its size. The facts go out after the confirmation of all parts. Thus a read never finds a block without its data, also with 2 core instances. Core writes each part 1 time, by its run, its first number and its part. The `worker_runs` collection gives the tenant of each message. For a run that core ended, the answer is a stop.

**The life.** After a start, and at each examination, `core.monitoring.life` selects the test runs to delete. The delete of 1 run also deletes its content. The username lookup of the user feature tells if a tester is deleted. At an examination, core also deletes each content that is older than 1 hour and has no run record. The rule of the run log plan for old drafts leaves each content out.

**The endpoints:**

| Endpoint | Permission | Errors |
|---|---|---|
| `POST /api/test-runs` | The rule "member", and `edit` for `key` | The errors of the check endpoint, and 429 with `too-many-waiting` or `too-many-test-runs` |
| `GET /api/runs/{run}/steps` | `view`, for a test run the tester | 400 with `invalid-step-query`, 404 with `run-not-found` |
| `GET /api/runs/{run}/steps/{alias}` | The same. The data needs `edit`. | Also 404 with `step-not-found` |
| `GET /api/runs/{run}/steps/{alias}/requests/{n}` | `edit`, for a test run the tester | Also 404 with `request-not-found` |

Each response has `Cache-Control: no-store`. Core decrypts and sends 1 part at a time, so a large body is never complete in its memory. After an error in the middle, it breaks the HTTP connection.

**The settings.** No setting and no bootstrap property is new. The limits of the spec are fixed values. The working file gets a new format number (decision 74).

## Test strategy

| Criteria | Kind of test |
|---|---|
| TST-01, TST-03 | Full-application tests with the fake external system |
| TST-02 | Full-application tests, also with a shared workflow and with `key` |
| TST-04 | Full-application tests with held requests. A unit test of the limit |
| TST-05 | Unit tests of the rounds of a block. Full-application tests with a LOOP in a LOOP, `concurrency` 50 and an IF |
| TST-06 | Full-application tests with bodies of 200 KB and 20 MB, with each kind of secret |
| TST-07 | Full-application tests with a held request, and with a real worker side and the relay before RabbitMQ |
| TST-08 | Full-application tests with a tenant admin, a shared workflow and 2 core instances |
| TST-09 | Unit tests of the selection. Full-application tests with the moved clock that read all collections |

More tests:

- **The checks at the turn:** the tester loses `execute`, or gets a lock, while the run waits.
- **The stop script:** WLR-06.2.
- **The restart:** a test run continues, and its log keeps the complete bodies.
- **The parts:** 2 core instances get the parts of 1 block, and 1 part comes 2 times.
- **The bytes:** RabbitMQ and the database hold no readable value of a test run, except the facts and the content. The content is readable in the database, as the draft of a saved workflow.
- **The logs:** no application log line holds the content or the sample data.

## Risks

| Risk | How the plan handles it |
|---|---|
| Core stops between the writes of a start. | The content and the sample data come before the run record. The examination deletes the content, and the database deletes the sample data at its end time. |
| A complete body needs 3 times its size in the engine: the value, the report and its encryption. | The report loses its data after a lack of memory. Another run can fail (accepted risk of the spec). |
| The data of 1 test run holds the other runs of a worker. | A run sends its next part after the confirmation of the last one. The messages of the other runs go between them. The steps of the run come later (accepted risk of the spec). |
| 2 starts at the same time exceed the limit of 5. | The start is a workflow request, so 1 core instance does them in sequence. 2 core instances can exceed it (accepted risk of the spec). |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done, for the worker with the 2 real jars.
- The architecture document and the writing guide are updated when the plan changes them.
- CONTRIBUTING 8 and architecture 6.9 have each limited published name that a task adds.
- The plan of the run log has no sentence on a worker without a run log.
- The OpenAPI texts name the access of a test run at the read, the stop and the download.
