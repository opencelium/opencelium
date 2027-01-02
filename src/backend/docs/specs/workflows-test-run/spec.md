# Workflows: the test run

## User story
As an OpenCelium user, I want to test a workflow before I save it, so that I see how its data flows.

## Context
A run executes only a saved workflow. Its schedules then also execute a change that nobody tested. In the file of the run log, a round of a LOOP is difficult to find. Sections 3.4, 5.3, 6.5 and 6.7 of the architecture document apply, and sections 2, 10, 11 and 16 of the [engine document](../../execution-engine-arch.md).

## Scope
A **test run** executes the workflow that the workflow editor shows, without a save. The **tester** is the OpenCelium user who starts it. The browser shows the steps of 1 round with their data, also during a run.

```http
POST /api/test-runs                                       the start of a test run
GET  /api/runs/{run}/steps                                the steps outside each LOOP
GET  /api/runs/{run}/steps?loop=loop_1&round=19           the steps of 1 round
GET  /api/runs/{run}/steps/{alias}?round=19               1 step
GET  /api/runs/{run}/steps/{alias}/requests/{n}?round=19  1 request of a step
```

**The start.** The body is the body of the check endpoint (workflows spec) with the optional field `sample`:

```json
{
  "key": "4d1e90",
  "name": "Sync tickets to CMDB",
  "settings": {},
  "draft": { "nodes": {}, "order": [] },
  "sample": { "query": { "host": "srv1" }, "header": { "X-Event": "new" }, "body": { "ticket": { "id": 4711 } } }
}
```

- Core examines the body as the check endpoint does. An error gives 400 with the response of a refused save, and no run starts.
- A connector or a global variable that the tester cannot use is an error at each node, also at a node without a change.
- `name` can be missing, and a name in use is no error (assumption).
- `key` is the key of a saved workflow, and it needs `edit` on that workflow. A global variable with a workflow limit needs it. The test run changes nothing in the saved workflow.
- `sample` is the **sample data**: the start data of the run, with the references and the size limit of a webhook call (workflows-webhooks spec). Without it, nobody can test a workflow with a webhook before the first call.
- The start needs the role `MEMBER` or `ADMIN`, and it is 1 workflow request of the tester (workflows spec). Core reads the tester from the database, as at each start (workflows-run-start spec).
- A tester has 5 test runs or less that wait or are open (assumption), because a program can send many starts. The next start gets 429 with `too-many-test-runs`.

The response has the status code 201 and the run record. `test` is `true`, `workflow.revision` is `null`, and without `key` also `workflow.key` is `null`. For each other run, `test` is `false`. The report `run-started` also has `test`.

**The run.** A test run sends real requests. The rules of each other run apply, also on a worker, with these differences:

- The run uses the access levels of the tester on the connectors and the global variables of its nodes. In the checks at the turn (workflows-run-start spec), the tester is also the owner.
- It executes the content of its start.
- Nobody else can stop it. Thus, after a lock or the delete of the tester, it fails with `sender-locked` 1 minute later or earlier (assumption). The report `run-ended` of its run log keeps `stopped`.
- `secondStart` does not apply to it, and it does not count for the second start of another run.
- It counts in the limits of the run queue, except in the limit for 1 workflow. It also counts for the execution quota.
- Its run log keeps each body complete. The reason: a cut body can hide the cause of an incorrect value. `runs.max-log-value-kb` applies to each other value, for example to a field and to the printed text of a script. The other limits for 1 run and the protection of a secret apply (workflows-run-log spec).

**The steps.** A **step** is 1 execution of 1 node, with all its requests. The reads give the steps of each run, from its run log.

```json
{ "steps": [
  { "node": "if_1", "round": [19], "state": "done", "startedAt": "2030-01-02T02:00:01.130Z", "ms": 1, "branch": "then" },
  { "node": "createCI_1", "round": [19], "state": "done", "startedAt": "2030-01-02T02:00:01.131Z", "ms": 86, "statusCode": 201, "requests": 1 },
  { "node": "loop_2", "round": [19], "state": "running", "startedAt": "2030-01-02T02:00:01.220Z", "rounds": { "total": 40, "ended": 12 } } ] }
```

- `round` holds the number of each LOOP around the node, from the outer to the inner LOOP. The first round is 0. For a LOOP in a LOOP, the query has `loop=loop_2&round=19,3`.
- The list has the steps in the sequence of their start. A node that did not start is not in the list, for example in the other branch of an IF.
- A LOOP in the round is 1 step with the number of its rounds. Its own query gives its steps.
- A round that did not start gives an empty list. A step or a request that does not exist gets 404. An incorrect `loop` or `round` gets 400 (assumption).

**1 step.** The read of a step also gives its errors, its `fields` and its `requests`. `fields` is the field of the same name in `node-ended` (workflows-run-log spec). A LOOP has its list, and a script has its printed text. `requests` has the number, the try, the page, the status code and the duration of each request. The read of 1 request adds the full request and response, because a body can be large. Without the data, each read gives the facts and the `noData` of the download.

**The live view.** During a run, a read shows a step 2 seconds later or earlier, and on a worker 5 seconds (assumption). The browser asks at a fixed interval, and core pushes no data (decision 75).

**The debugger.** The debugger of the browser goes from step to step and from round to round with these reads. Its pause stops only the browser, because a run has no pause (decision 74).

**The run log of a run on a worker.** The worker sends the run log to core during the run. Its content, its limits and its reads are the same as for a run in core.

- When RabbitMQ or core does not answer, the run continues. The worker sends the reports later, also after a restart.
- The end state of the run comes to core after its last report. If core ends the run itself, later reports are lost.
- A report can be larger than the largest message of RabbitMQ. The worker then sends it in parts.
- RabbitMQ gets no readable value (decision 87).

**The life of a test run.** These are fixed values, because a test run is not for later:

- Core deletes a test run 1 day after its end, with its run record, its content, its sample data and its run log.
- After each start, core keeps the 5 newest ended test runs of the tester.
- The rules of the workflows-run-log spec for the life of a run do not apply, for example `runs.max-workflow-logs-mb`. A test run does not count in them.
- The delete or the move of a workflow has no effect on its test runs.
- The hourly examination (workflows-run-log spec) applies the rule of 1 day. It also deletes the ended test runs of a deleted tester.

**The access.** Only the tester reads, stops and downloads a test run. Each other OpenCelium user gets 404, also a tenant admin, because nobody shared the content. For each other run, `view` on the workflow gives the steps without `fields` and without data. `edit` gives all. The read of 1 request with only `view` gets 403.

No application log line holds the content of a test run. The sample data waits encrypted (workflows-webhooks spec).

**Accepted risks.**

- A test run changes data in the external systems, possibly at the same time as an open run.
- An OpenCelium user with `edit` on a shared workflow and without `execute` on a connector cannot test it. With the access levels of the owner, a changed node can send the data of the connector to an address of the tester.
- A complete body uses memory outside the memory budget, so a test run with very large bodies can fail another run.
- 1 tester can keep the data of 10 test runs, each up to `runs.max-log-size-mb`. Starts through 2 core instances at the same time can exceed the limit of 5 open test runs.
- On a worker, the steps after a large body can come later than 5 seconds.
- Nobody except the tester can stop a test run, also when it does damage. Only a lock of the tester or the longest run time ends it.
- An OpenCelium user who loses the run ID cannot find the test run again.
- A tester who loses `edit` on the saved workflow keeps its waiting test runs.

## Acceptance criteria

### The start

- **TST-01** Given an unsaved workflow, when an OpenCelium user starts a test run, then its external system must get the requests.
  1. The workflow list stays the same.
  2. The run record shows `test`.
  3. A saved workflow with this `key` keeps its revision number.
- **TST-02** Given a mistake in the draft, when a test run starts, then the status code must be 400.
  1. The response names each error.
  2. No run starts.
  3. A connector without `execute` gives the same result, also in a shared workflow.
- **TST-03** Given sample data, when a test run executes, then a node must send the value of its `{#webhook...}` reference.
  1. After the turn, only the run log holds the sample data.
- **TST-04** Given 5 open test runs of a tester, when this tester starts another, then the status code must be 429.
  1. Another OpenCelium user gets 201.
  2. With `skip` and an open test run, the saved workflow starts.

### The steps

- **TST-05** Given a LOOP with 100 rounds, when the tester reads round 19, then the response must show only its steps.
  1. A node of the other branch is not in the list.
  2. A LOOP in this round shows the number of its rounds.
- **TST-06** Given a body of 200 KB, when the tester reads its request, then the response must show the full body.
  1. The header shows `{token}`.
  2. For another run, an OpenCelium user with only `view` gets 403.
- **TST-07** Given an open run, when a node ends, then a read must show its step 2 seconds later or earlier.
  1. A run on a worker has the same steps after 5 seconds.
  2. After 10 minutes without RabbitMQ, its run log has each step 1 time.

### The access and the life

- **TST-08** Given a test run, when another OpenCelium user reads it, then the status code must be 404.
  1. A tenant admin gets the same response.
  2. A stop and a download give the same response.
  3. After a lock of the tester, the open run shows `sender-locked`.
- **TST-09** Given 6 ended test runs, when the tester starts another, then core must delete the oldest one.
  1. 1 day after its end, a test run gives 404.
  2. The database then holds no data of it.

## Out of scope
- A test of 1 node alone, and a start in the middle of a workflow.
- A test run without real requests.
- A list of the test runs, and a share of a test run.
- The run history, and the draft of an old run for the browser.
- The masking rules of a workflow.
- The signal of the live view.
- The screens of the frontend.

## Decisions that apply
Decisions 4, 7, 13, 14, 15, 16, 19, 22, 23, 33, 41, 43, 55 and 56. Decisions 60 to 65, 69, 70, 72, 73, 74, 75, 78, 82, 85, 87 and 89.

No new record is necessary. The feature changes a clause of decisions 70 and 75: the access levels of a test run, and the access to it.

## Open questions
None.
