# Workflows: the run log

## User story
As an OpenCelium user, I want to see each step of a run with its data, so that I can find the cause of an incorrect result.

## Context
The run record shows that a node failed, but not its request or its response. A run can also complete and send an incorrect value to an external system. No rule deletes an old run, so the database only becomes larger. Sections 3.3, 3.4, 6.4 and 6.5 of the architecture document apply, and sections 1, 10, 14 and 16 of the [engine document](../../execution-engine-arch.md).

## Scope
The engine makes 1 **report** for each step of a run. The reports of a run are its **run log**.

```http
POST /api/workflows/{key}/runs    the start of a run, also of a test run
GET  /api/runs/{run}/log          the download of the run log
```

The download is 1 file with 1 JSON line for each report:

```json
{"no":1,"time":"2030-01-02T02:00:01.120Z","type":"run-started","workflow":"4d1e90","name":"Sync tickets to CMDB","revision":7,"draft":{},"test":true,"globals":{"defaultTeam":{"revision":3,"value":"Support"}}}
{"no":2,"time":"2030-01-02T02:00:01.130Z","type":"node-started","node":"createCI_1","round":[3],"connector":"CMDB"}
{"no":3,"time":"2030-01-02T02:00:01.131Z","type":"request-started","node":"createCI_1","round":[3],"rq":{"method":"POST","url":"https://cmdb.example.com/objects","header":{"Authorization":"{token}"},"body":{"Title":"Ticket 4711","Email":null}}}
{"no":4,"time":"2030-01-02T02:00:01.215Z","type":"request-ended","node":"createCI_1","round":[3],"ms":84,"statusCode":201,"rs":{"header":{},"body":{"id":9001}}}
{"no":5,"time":"2030-01-02T02:00:01.216Z","type":"node-ended","node":"createCI_1","round":[3],"state":"done","ms":86,"fields":{"/request/body/Title":{"text":"{#loop_1.item.$.title}","values":{"{#loop_1.item.$.title}":"Ticket 4711"},"result":"Ticket 4711"},"/request/body/Email":{"text":"{#loop_1.item.$.email?}","missing":{"{#loop_1.item.$.email?}":"no-place"},"result":null}}}
```

The names are assumptions (assumption). A report has **facts** and can have **data**:

| `type` | Facts | Data |
|---|---|---|
| `run-started` | The key and the name of the workflow, its `draft` and its revision number at the turn of the run, the trigger, `test` | The start data of a webhook, and the global variables that the workflow reads, each with its revision number |
| `run-continued` | The number of restarts | None |
| `node-started` | None | For an `operation` node: the name of its connector |
| `node-waits` | The reason: the connector, a free place or a repeat. Only for a wait of 1 second or more (assumption). | None |
| `request-started` | The number of the try, of the page and of the request of a divided list | The request |
| `request-ended` | The same 3 numbers, the status code, the error code, the duration | The response |
| `rounds-known` | The number of the rounds of a LOOP | The list |
| `round-ended` | None | None |
| `node-ended` | The state, the errors, the duration, the branch of an IF | For each field with a reference, an expression or a script: its text, the values that it read, the reason of each missing value, and its result. For a script: also its printed text and its error text. |
| `run-stops` | The reason | None |
| `run-ended` | The state, the duration, the errors that no `node-ended` has | None |

- `no` starts at 1 in each run, and each number exists 1 time, also after a restart. `node` and `round` name the place.
- A node that an IF does not reach has no report, because the IF names its branch.
- Each request has its own `request-started` and `request-ended`, also a repeat after the status code 401 or after a crash. A failed request that does not go out has them too, without a response.
- The engine saves `request-started` before the request goes out. Thus the log shows an open request, also after a crash. A request that was open at a crash gets a `request-ended` with `request-lost`, also when the engine sends it again (assumption).
- An authentication step has the 2 reports with `authentication`, without data, because its response holds a token.
- An error has the form of the spec that gives it, for example with `path`, `reason` and `message`. The reason: the run record holds only 100 errors.
- A missing value has its reason in `missing` (execution-data spec), also with `?` or `orElse`. The reason: such a node continues and can send an incorrect value.
- The `draft` stays the same after a change of the workflow. Thus an old log agrees with its workflow.
- A secret global variable has only its revision number. Thus an OpenCelium user sees that the variable, and possibly its value, changed between 2 runs.
- The facts hold no value of the run, as the run record (workflows-run spec). The texts of the `draft` are no values of the run.
- During a run, the download gives the reports until that moment, 2 seconds later or earlier (assumption).
- A run that the engine did not start has an empty run log.

**The data.** The run log of each run holds the data of each node. The reason: the cause of an incorrect value can be in an earlier step, also in a run that completes.

**The test run.** The body `{"test": true}` starts a test run. It gets the same checks at its turn, also for a stop script (workflows-templates-legacy-repair spec).

- It needs `edit` on the workflow, because a test run has no use without the data of its log.
- It executes the saved workflow and sends real requests.
- `secondStart` does not apply to it, and it does not count for the second start of another run (assumption). All other rules of a start and of a run apply.

**The secrets.** A place with a secret shows the text of the workflow, for example `{token}` or `{#global.token}`. This applies to each protected or private item, and to each value with the secret mark. The response of a failed `http` request through a proxy with a proxy username has no data, because the proxy can repeat its password there. No setting changes these rules.

**The limits.** They protect the database and the disk, and they are installation settings. Each value is 1 or more, without an upper limit (assumption, also the names).

| Setting | Meaning | Default |
|---|---|---|
| `runs.max-log-value-kb` | The largest body or other value in the data. The log keeps its first part. | `100` |
| `runs.max-log-size-mb` | The data of 1 run log, before the compression | `100` |
| `runs.max-waiting-logs-mb` | The data of all runs of 1 process that wait for the database | `1000` |
| `runs.max-workflow-logs-mb` | The data of all run logs of 1 workflow in the database, after the compression | `500` |

- A test run keeps each body complete, and the other limits apply.
- A cut value has a note with its full size.
- Above `runs.max-log-size-mb` or `runs.max-waiting-logs-mb`, a report has only its facts, and `noData` names the reason. The facts have no limit.
- The node that fails the run always keeps its data, also above these 2 limits. If its `request-started` has no data, its `request-ended` also has the request.
- A changed `runs.max-workflow-logs-mb` applies to all runs. Each other changed limit applies to later turns only.

**The log never stops a run.** The data exchange is more important than its log.

- If the database does not answer, the reports wait in the working file (workflows-run-restart spec). Core stores them later, also after the end of the run.
- After a defect in the work of the log, the report has only its facts and a `noData`.
- If the engine cannot write the working file, the workflows-run-restart spec fails the run.

**The storage.** Core keeps the run log in the database of the tenant. It encrypts the data, because they can hold personal data. Only the DEK of the tenant opens them (decision 14). The facts stay readable for the filters of a run history. Core keeps the `draft` of 1 revision number 1 time for all its runs, and deletes it with the last of them. If core cannot decrypt the data, a download gives the facts and a `noData` (assumption).

**The life of a run.** A **run with an error** has an end state. This state is not `completed`, or the run has at least 1 failed node. A stopped run is thus a run with an error (assumption). The workflows-settings spec has `runs.keep-days` and `keepLogDataDays`. Core examines these rules each hour (assumption):

- After `runs.keep-days`, core deletes the run record and the run log. The newest run of each workflow, schedule and webhook that exists stays, without its data. This also applies when it is 1 of the 3 or 5 runs below. Thus `lastRun` always has a value.
- Each run keeps its data for `keepLogDataDays` after its end. With `0`, core deletes the data at the first examination after the end.
- The 3 newest runs with an error of a workflow keep their data for the life of the run. A run without data does not count.
- The 5 newest test runs of a workflow keep their data for the life of the run. A test run does not count as 1 of the 3 runs.
- Above `runs.max-workflow-logs-mb`, core deletes the data of the run with the oldest end first. An open run keeps its data. The data of these 3 and 5 runs count too, but core does not delete them.
- Without its data, a run keeps its facts.
- A changed `keepLogDataDays` applies to all runs of the workflow.
- `failedInSequence` of a schedule counts only the runs that core keeps.
- The delete of a workflow deletes all its runs and their logs. An open run continues, and a waiting run does not start. Core deletes them after their end.
- After a move to a new owner, the runs stay with the workflow.

**The run record.** The field `test` tells if the run is a test run. `logData` is `all` or `deleted`.

**The access.** The download needs `view` on the workflow and gives the facts. With `edit` and higher, it also gives the data. It is the 1 response that holds values of a run. The rules of the workflows-run-start spec for a read of a run record apply. No application log line holds a report.

**Accepted risks.**

- An OpenCelium user with `edit` and without `execute` on a connector can see its name, its requests and its responses. This also applies to the start data of a webhook, and to a global variable without an access level on it. No setting of an admin prevents this, because each OpenCelium user is responsible for the logs of a workflow.
- Core keeps the data of each run, also personal data, without a choice of an OpenCelium user. With a `keepLogDataDays` of `0`, the data stay until the first examination after the run. The data of the 3 runs with an error stay longer.
- Each run writes its data, also when core deletes them a short time later. This is more work for the database and for the disk.
- A workflow with much data can lose the data of a run before the end of `keepLogDataDays`. Between 2 examinations, the data can be above `runs.max-workflow-logs-mb`. The data of the 3 and 5 runs and of the open runs can stay above it. Each other run then loses its data at the first examination after its end.
- A cut body can hide the cause of an incorrect value. A test run keeps each body complete.
- The log keeps an old `draft` for the life of its runs, and without an end for a run that stays. An OpenCelium user with `view` can thus read a text that was removed from the workflow, for example a clear-text credential.
- A response can hold a credential or personal data. Only the masking rules (workflows-run-log-masking spec) hide them.
- After a move, the new owner sees the data of earlier runs.
- A test run can write the same data as an open run at the same time.
- After the delete of a workflow, nobody can get its logs back. The same applies to a lower `runs.keep-days`, for all workflows, and to a lower `keepLogDataDays`.
- After a long failure of the database, some steps have no data.
- A LOOP with many rounds makes many facts, and they stay for the life of the run.
- After a power failure, the last reports before it can be missing.
- Without the root key, nobody can read the data of old logs.

## Acceptance criteria

### The reports

- **WLG-01** Given a LOOP, when a run ends, then its log must hold each step with its data.
  1. A LOOP step has its round.
  2. Each request has its own report, also a repeat.
  3. A field has each value or its reason.
  4. An open request shows its body.

### The test run

- **WLG-03** Given `edit` on a workflow, when an OpenCelium user starts a test run, then its log must hold the data.
  1. A `keepLogDataDays` of `0` gives the same result.
  2. With only `execute`, the status code is 403.
  3. A workflow with a stop script gives a `failed` test run.

### The protection

- **WLG-04** Given a workflow with secrets, when a test run ends, then its log must show no secret.
  1. The header shows `{token}`.
  2. An authentication step has no data.
  3. The database holds no readable body.
  4. No application log line holds a value of the run.
- **WLG-05** Given only `view` on the workflow, when an OpenCelium user downloads the log, then it must hold only facts.
  1. A failed node has its `message`.
  2. After a change, the old `draft` stays.
  3. With `edit`, it also holds the data.
  4. Without access, the status code is 404.

### The limits

- **WLG-06** Given a run without `test`, when a body has 200 KB, then the log must hold its first 100 KB.
  1. A test run holds the full body.
  2. Above `runs.max-log-size-mb`, a report has only facts and a `noData`.
  3. The node that fails the run has its data.
- **WLG-07** Given a database that does not answer for 10 minutes, when a run executes, then the run must complete.
  1. The log later holds each step 1 time.
  2. Above `runs.max-waiting-logs-mb`, a new report has only facts.

### The life of a run

- **WLG-08** Given 3 runs older than `runs.keep-days`, when core deletes old runs, then only the newest run must stay.
  1. The newest run of each schedule and webhook stays.
  2. The run that stays has no data.
- **WLG-10** Given a completed run older than `keepLogDataDays`, when core deletes old data, then its log must hold only facts.
  1. The 3 newest runs with an error keep their data.
  2. The 5 newest test runs keep their data.
  3. Above `runs.max-workflow-logs-mb`, the oldest run loses its data first.
- **WLG-09** Given a workflow with runs, when an OpenCelium user deletes it, then core must delete its runs and logs.
  1. An open run completes first.
  2. A move to a new owner keeps them.

## Out of scope
- The masking rules of a workflow.
- The run history, the live view, the debugger, and the read of 1 step.
- The search for a run with a value of its data.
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
