# Workflows: the run log

## User story
As an OpenCelium user, I want to see each step of a run with its data, so that I can find the cause of an incorrect result.

## Context
The run record shows that a node failed, but not its request or its response. No rule deletes an old run, so the database only becomes larger. Sections 3.3, 3.4, 6.4 and 6.5 of the architecture document apply, and sections 1, 10, 14 and 16 of the [engine document](../../execution-engine-arch.md).

## Scope
The engine makes 1 **report** for each step of a run. The reports of a run are its **run log**.

```http
POST /api/workflows/{key}/runs    the start of a run, also of a test run
GET  /api/runs/{run}/log          the download of the run log
```

The download is 1 file with 1 JSON line for each report:

```json
{"no":1,"time":"2030-01-02T02:00:01.120Z","type":"run-started","workflow":"4d1e90","revision":7,"test":true}
{"no":2,"time":"2030-01-02T02:00:01.131Z","type":"node-started","node":"createCI_1","round":[3]}
{"no":3,"time":"2030-01-02T02:00:01.215Z","type":"request-ended","node":"createCI_1","round":[3],"ms":84,"statusCode":201,"rq":{"method":"POST","url":"https://cmdb.example.com/objects","header":{"Authorization":"{token}"},"body":{"Title":"Ticket 4711"}},"rs":{"header":{},"body":{"id":9001}}}
{"no":4,"time":"2030-01-02T02:00:01.216Z","type":"node-ended","node":"createCI_1","round":[3],"state":"done","ms":85,"fields":{"/request/body/Title":{"text":"{#loop_1.item.$.title}","values":{"{#loop_1.item.$.title}":"Ticket 4711"},"result":"Ticket 4711"}}}
```

The names are assumptions (assumption). A report has **facts** and can have **data**:

| `type` | Facts | Data |
|---|---|---|
| `run-started` | The workflow, its revision number, the trigger, `test` | The start data of a webhook, and the global variables that the workflow reads |
| `run-continued` | The number of restarts | None |
| `node-started` | None | None |
| `node-waits` | The reason: the connector, a free place or a repeat. Only for a wait of 1 second or more (assumption). | None |
| `request-ended` | The status code, the error code, the duration, and the number of the try, of the page and of the request of a divided list | The request and the response |
| `rounds-known` | The number of the rounds of a LOOP | The list |
| `round-ended` | None | None |
| `node-ended` | The state, the error code, the duration, the branch of an IF | For each field with a reference, an expression or a script: its text, the values that it read, and its result. For a script: also its printed text and its error text. |
| `run-stops` | The reason | None |
| `run-ended` | The state, the duration | None |

- `no` starts at 1 in each run, and each number exists 1 time, also after a restart. `node` and `round` name the place.
- A node that an IF does not reach has no report, because the IF names its branch.
- Each request that goes out has its own `request-ended`, also a repeat after the status code 401 or after a crash. A failed request that does not go out has one too, without a response.
- An authentication step has a `request-ended` with `authentication`, without data, because its response holds a token.
- The facts hold no value of the run, as the run record (workflows-run spec).
- During a run, the download gives the reports until that moment, 2 seconds later or earlier (assumption).
- A run that the engine did not start has an empty run log.

**The data.** The run log holds the data in these cases:

| Run | Data |
|---|---|
| A test run, or a run with `fullLog.enabled` (workflows-settings spec) | Each node |
| Each other run | Only each failed node, with each request that failed after its last try |

**The test run.** The body `{"test": true}` starts a test run. It gets the same checks at its turn, also for a stop script (workflows-templates-legacy-repair spec).

- It needs `edit` on the workflow, because its log shows the data.
- It executes the saved workflow and sends real requests.
- `secondStart` does not apply to it, and it does not count for the second start of another run (assumption). All other rules of a start and of a run apply.

**The secrets.** A place with a secret shows the text of the workflow, for example `{token}` or `{#global.token}`. This applies to each protected or private item, and to each value with the secret mark. The response of a failed `http` request through a proxy with a proxy username has no data, because the proxy can repeat its password there. No setting changes these rules.

**The limits.** They protect the database and the disk, and they are installation settings. Each value is 1 or more, without an upper limit (assumption, also the names).

| Setting | Meaning | Default |
|---|---|---|
| `runs.max-log-value-kb` | The largest body or other value in the data. The log keeps its first part. | `100` |
| `runs.max-log-size-mb` | The data of 1 run log, before the compression | `100` |
| `runs.max-waiting-logs-mb` | The data of all runs of 1 process that wait for the database | `1000` |
| `runs.keep-days` | The life of a run after its end | `30` |

- A test run keeps each body complete, and the other limits apply.
- A cut value has a note with its full size.
- Above `runs.max-log-size-mb` or `runs.max-waiting-logs-mb`, a report has only its facts, and `noData` names the reason. The facts have no limit.
- The node that fails the run always keeps its data, also above these 2 limits.
- A changed `runs.keep-days` applies to all runs. Each other changed limit applies to later turns only.

**The log never stops a run.** The data exchange is more important than its log.

- If the database does not answer, the reports wait in the working file (workflows-run-restart spec). Core stores them later, also after the end of the run.
- After a defect in the work of the log, the report has only its facts and a `noData`.
- If the engine cannot write the working file, the workflows-run-restart spec fails the run.

**The storage.** Core keeps the run log in the database of the tenant. It encrypts the data, because they can hold personal data. Only the DEK of the tenant opens them (decision 14). The facts stay readable for the filters of a run history. If core cannot decrypt the data, a download gives the facts and a `noData` (assumption).

**The life of a run.** Core examines these rules each hour (assumption):

- After `runs.keep-days`, core deletes the run record and the run log. The newest run of each workflow, schedule and webhook that exists stays, without its data. Thus `lastRun` always has a value.
- `keepSuccessful` and `keepFailed` give the number of runs that keep their data. A `completed` run counts as successful, and each other run counts as failed (assumption). Each run with data counts, also with only failed nodes.
- The 5 newest test runs of a workflow keep their data. They count apart.
- An older run keeps only its facts.
- `failedInSequence` of a schedule counts only the runs that core keeps.
- The delete of a workflow deletes all its runs and their logs. An open run continues, and a waiting run does not start. Core deletes them after their end.
- After a move to a new owner, the runs stay with the workflow.

**The run record.** The field `test` tells if the run is a test run. `logData` is `all`, `failed-nodes` or `deleted`.

**The access.** The download needs `view` on the workflow and gives the facts. With `edit` and higher, it also gives the data. It is the 1 response that holds values of a run. The rules of the workflows-run-start spec for a read of a run record apply. No application log line holds a report.

**Accepted risks.**

- An OpenCelium user with `edit` and without `execute` on a connector can see its requests and responses. This also applies to the start data of a webhook, and to a global variable without an access level on it. No setting of an admin prevents this, because each OpenCelium user is responsible for the logs of a workflow.
- A response can hold a credential or personal data. Only the masking rules (workflows-run-log-masking spec) hide them.
- After a move, the new owner sees the data of earlier runs.
- A test run can write the same data as an open run at the same time.
- After the delete of a workflow, nobody can get its logs back. The same applies to a lower `runs.keep-days`, for all workflows.
- After a long failure of the database, some steps have no data.
- A LOOP with many rounds makes many facts, and they stay for the life of the run.
- After a power failure, the last reports before it can be missing.
- Without the root key, nobody can read the data of old logs.

## Acceptance criteria

### The reports

- **WLG-01** Given a workflow without a full log, when a run ends, then its log must hold each step.
  1. A step in a LOOP has its round.
  2. Only a failed node has data.
  3. During the run, the log has the steps until then.
- **WLG-02** Given a full log, when a run ends, then its log must hold each request and its response.
  1. Each try, each page and each request of a divided list has a report.
  2. A field has its text, values and result.
  3. A script has its printed text.

### The test run

- **WLG-03** Given `edit` on a workflow, when an OpenCelium user starts a test run, then its log must hold the data.
  1. `fullLog.enabled` with `false` gives the same result.
  2. With only `execute`, the status code is 403.
  3. A workflow with a stop script gives a `failed` test run.

### The protection

- **WLG-04** Given a workflow with secrets, when a test run ends, then its log must show no secret.
  1. The header shows `{token}`.
  2. An authentication step has no data.
  3. The database holds no readable body.
  4. No application log line holds a value of the run.
- **WLG-05** Given only `view` on the workflow, when an OpenCelium user downloads the log, then it must hold only facts.
  1. With `edit`, it also holds the data.
  2. Without access, the status code is 404.

### The limits

- **WLG-06** Given a full log, when a body has 200 KB, then the log must hold its first 100 KB.
  1. A test run holds the full body.
  2. Above `runs.max-log-size-mb`, a report has only facts and a `noData`.
  3. The node that fails the run has its data.
- **WLG-07** Given a database that does not answer for 10 minutes, when a run executes, then the run must complete.
  1. The log later holds each step 1 time.
  2. Above `runs.max-waiting-logs-mb`, a new report has only facts.

### The life of a run

- **WLG-08** Given 3 runs older than `runs.keep-days`, when core deletes old runs, then only the newest run must stay.
  1. The newest run of each schedule and webhook stays.
  2. Of 4 newer failed runs, the oldest loses its data.
  3. Of 6 newer test runs, the oldest loses its data.
- **WLG-09** Given a workflow with runs, when an OpenCelium user deletes it, then core must delete its runs and logs.
  1. An open run completes first.
  2. A move to a new owner keeps them.

## Out of scope
- The masking rules of a workflow.
- The run history, the live view, the debugger, and the read of 1 step.
- The log of a run on a worker.
- An external log tool.
- The audit of a download or of a delete.
- The start data of a test run, and the released version.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 13, 14, 15, 16, 19, 20, 21, 24, 33, 41, 43, 60, 64, 69, 70, 71, 73, 74, 75, 76, 78 and 82.

No new record is necessary.

The feature closes the open decision "The run log" of the engine document.

## Open questions
None.
