# Workflows: the run log: the plan

## Approach
The engine makes each report before a secret gets into the request, and writes it together with its step into the working file. 1 virtual thread for each run gives the reports from this file to core in blocks. Core writes each block as tenant documents and confirms it through the transport, and only then the engine deletes these reports. Thus a crash or a database that does not answer loses no report, and no step waits for the database. Core encrypts the data with the key of the run log. Each hour, an examination of each tenant deletes the old runs and the old data.

## Modules and packages

| Package | Change |
|---|---|
| `common.transport` | The contract for the blocks, the confirmation of a block, the new fields of the job message |
| `execution.logging` (new) | The reports with their facts and their data, the limits, the blocks |
| `execution.node`, `execution.authentication` | The contract for each request, and the values that each field reads |
| `execution.secrets` | The encryption of a report with the key of the run |
| `execution.script` | The printed text and the error text of a script |
| `execution.engine` | The reports of the flow, the confirmation of a block |
| `execution.state` | The reports in the working file |
| `core.monitoring.record` (new) | The run record |
| `core.monitoring.log` (new) | The log collector: the blocks, the drafts, the download |
| `core.monitoring.life` (new) | The hourly examination |
| `core.tenant.due` (new) | The timer and the list of the due tenants |
| `core.secrets.run` | The key of a run log, the encryption of the data |
| `core.dispatch` | The mark of a test run, the limits, the draft at the turn |
| `core.workflow`, `core.connector`, `core.variables` | The draft, the names, the revision numbers |
| `core.trigger` | The body of the start, the schedules and the webhooks that exist |

The 2 deployment shapes make the reports, so they are in `execution`. Only core has a database. The wiring of the host application turns the run log on, without a property or a setting. A worker leaves it off (out of scope), so the download of its run is empty.

In `core.monitoring`, `life` uses `log` and `record`, and `log` uses `record`. `record` declares a contract for the first run of a tenant. `life` implements it and keeps `run_log_tenants`.

**The order.** 1 `refactor` PR comes before task 1 and moves the run record to `core.monitoring.record` (design guide rule 12). The `refactor` PR in the [workers-runs tasks](../workers-runs/tasks.md) changes the same classes, so 1 of them waits. A second one comes before task 7. It moves the timer of the schedules from `core.trigger.due` to `core.tenant.due`, and each feature keeps its own collection.

## Decisions

1. **The source of the request in a report.** Options: (a) the filled node, before a secret gets into the request. (b) the request that goes out, with a search for each secret value. Recommended: (a). The search in (b) does not find a secret in another form, for example in Base64 or percent-encoded.
   Held by: test WLG-04, with each kind of secret at each place and in each form.
2. **The draft of a run.** Options: (a) core keeps it at the turn and adds it to `run-started` in the download. (b) the job message holds it, and the engine gives it back in a report. Recommended: (a). A draft can have 15 MB, and the engine has no use for its layout. With (b), each run sends it 2 times.
   Held by: test WLG-05.2, and a test of 2 runs with 1 revision number.
3. **The write of a report** into the working file. Options: (a) in the same write as its step. (b) from a queue in memory, each second. Recommended: (a). After a crash, the run log and the saved steps agree. With (b), the log can miss steps. The price: larger writes.
   Held by: test WLG-01.4 with a killed process.
4. **A large value.** A document of MongoDB has 16 MB or less, and a body of a test run can have more. Options: (a) core divides the data of a block into parts of 1 MB and encrypts each part in its own document. (b) GridFS, the file storage of MongoDB. Recommended: (a). GridFS does not go through the tenant-document access (decision 15).
   Held by: build, the rule for the tenant documents, and test WLG-06.1 with a body of 20 MB.
5. **The delete of the data.** Options: (a) the run record holds the encrypted key of the run log. 1 write removes this key and sets `logData` to `deleted`. Then core deletes the blocks. (b) core deletes the blocks first. Recommended: (a). After 1 write, nobody can read the data, also after a crash. With (b), a download can show a part of the data as complete.
   Held by: a test that stops core between the 2 steps.
6. **The tenants of the examination.** Options to find them: (a) a new list, `run_log_tenants`, with the next time of each tenant. (b) the list `run_queues`. Recommended: (a), with the timer of the schedules. 1 conditional write gives a tenant to 1 core instance. With (b), each look into the run queue asks more databases.
   Held by: a test with 2 tenants and 2 core instances.
7. **The runs of a deleted workflow.** Options to delete them: (a) the examination: it finds each run without a workflow. (b) the delete of the workflow, at once. Recommended: (a). 1 path then covers each run, also after a crash. With (b), 1 request deletes up to 500 MB, and 1 more contract is necessary. The price: the encrypted data stays until the next examination, but each read gives 404.
   Held by: test WLG-09.

## Interfaces and contracts

**The job message.** It gets these fields:

- the mark of a test run, and the first 3 limits of the spec
- the key, the name and the revision number of the workflow
- the name of each connector, and the revision number of each global variable

The format number stays 1, because no released engine knows the form (decision 78). The working file gets a new format number (decision 74).

**The contracts, by responsibility:**

- **A request** (declared by `execution.authentication`, which `execution.node` uses). It tells about each request before and after it goes out, also about an authentication step. It gives no secret.
- **The values of a field.** The report gets each answer at the 1 place that asks for it. A field of an element form also has the number of its element.
- **The printed text.** The script engine keeps only its first part, up to `runs.max-log-value-kb`, because a script can print without an end.
- **The blocks** (`common.transport`). A block has the run ID, its first and its last number, the facts and the data. The call never waits for the database.
- **The confirmation of a block** (the transport SPI). Core also confirms a block of a deleted run. The engine deletes the saved data of a run after the confirmation of its end and of its last block.
- **The tenant of a block.** Core keeps it until the last confirmation (decision 73). After a restart, it comes from the saved job message, which core signed.
- **The life of the runs** (`workflow::run-life`). It gives `runs.keep-days`, and the applied `keepLogDataDays` of each workflow key. A deleted workflow has no entry.
- **The triggers that exist** (declared by `core.monitoring`). `core.trigger` tells which schedules and webhooks exist.
- **The key of a run log** (`core.secrets`). The published name `secrets::run-log` is only for `core.monitoring`.

**A block** goes out 1 second after its first report, or earlier when it has 1 MB. The next block of a run waits for the confirmation. Thus the numbers have no gap, and core ignores each number that it has. A larger report is 1 block.

`node-waits` comes after 1 second of the wait. It can come before `node-started`.

**The collections:**

| Collection | Content |
|---|---|
| `run_log_facts` | 1 document for each block: the numbers, the compression method, the facts |
| `run_log_data` | 1 document for each part of a block: the same with the ciphertext |
| `run_log_drafts` | 1 compressed draft for each workflow key and revision number |
| `run_log_tenants` | Data of the installation: the tenant ID and the time of the next examination. Core writes it before the first run record of a tenant. |

The encryption authenticates the tenant ID, the run ID, the numbers and the part. The size of a run is the sum of its parts.

**The run record.** It gets `test`, `logData` and the encrypted key, which no response shows. Each search for the second start leaves a test run out.

**The notes in the data.** A note is never in the value itself, so a response of an external system cannot look like one. The field `cut` of the same object names each cut value with its full size in bytes. `noData` has 1 of these codes:

| Code | Case |
|---|---|
| `log-size` | Above `runs.max-log-size-mb` |
| `waiting-size` | Above `runs.max-waiting-logs-mb` |
| `proxy-response` | The response can be from a proxy with a proxy username. |
| `log-defect` | A defect in the work of the log |
| `not-readable` | Core cannot decrypt the data. |

**The endpoints:**

| Endpoint | Permission | Contract |
|---|---|---|
| `POST /api/workflows/{key}/runs` | `execute`, for a test run `edit` | The body is optional. A body other than `{"test": true}` or `{"test": false}` gets 400 with `invalid-run-body`. |
| `GET /api/runs/{run}/log` | `view`, for the data `edit` | The media type `application/x-ndjson`, as a file, with `Cache-Control: no-store`. The errors are those of the read of a run record. |

Core holds only 1 block of a download in memory. After an error in the middle, it breaks the HTTP connection. Thus no part looks like the full file.

**The settings.** The 4 settings are runtime settings (architecture 6.4). They give no access, and core can reach the database without them. `core.dispatch` declares the first 3, and `core.monitoring.life` declares `runs.max-workflow-logs-mb`.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WLG-01 | Unit tests of each report. Full-application tests with a LOOP, pages, `retry`, `split` and a 401. A killed process |
| WLG-03, WLG-05 | Full-application tests |
| WLG-04 | Full-application tests that read all bytes of the database, the working file and the application log at its lowest level. The test proxy repeats its password. |
| WLG-06 | Unit tests of each limit. 1 full-application test with a body of 20 MB |
| WLG-07 | Full-application tests with the relay before MongoDB, also with a restart of core |
| WLG-08, WLG-09, WLG-10 | Unit tests of the rules. Full-application tests with the moved clock |

More tests:

- **A repeated block with more reports:** core stores each number 1 time.
- **A defect in a report:** the run does not change.
- **The download:** an error in the middle breaks the HTTP connection.

## Risks

| Risk | How the plan handles it |
|---|---|
| The full bodies of a test run fill the memory. | The report loses its data. The memory budget does not count it, so another run can fail at the same moment (accepted risk). |
| 1 thread writes the working file for all runs, so the full body of a test run holds each other run. | A write of 10 MB takes approximately 50 ms (assumption, accepted risk). |
| Many fields of 1 node read 1 large value. | The engine counts the size while it makes the report, and stops at the limit. |
| A node with `retry` or `split` reads no value again after a crash. | The working file keeps the fields of the report with the calculated values. |
| Core starts again, and blocks of an ended run wait. | The engine opens the saved job message again, sends these blocks and then deletes the saved data. |
| The examination deletes a draft while a run with its revision number starts. | Each turn writes its time into the draft. The delete applies only when this time is older than 1 hour. |
| A block comes after the delete of the data. | Core reads `logData` first and keeps only the facts. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Architecture 6.9 and CONTRIBUTING 8 have `run_log_tenants` and the limited name `secrets::run-log`.
- The OpenAPI texts name the test run and `logData`.
