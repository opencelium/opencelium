# Workflows: the run log: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): download the steps of a run as a file
- **Criteria:** WLG-05 without 2 and 3, WLG-01.1 for a node
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the blocks, the confirmation, the tenant of a block, the collections, the endpoints), decision 3; engine document: 10, 14; architecture: 3.2, 3.3, 3.4, 6.2, 6.3, decisions 15, 41, 73, 74, 75
- **Function:** An OpenCelium user with `view` downloads the run log with the start and the end of the run and of each node. Until task 2, it has no request, no round report and no wait. Until task 3, it has no data.
- **Tests:** `RunLogTest`, `ReportBlocksTest`, `WorkingFileReportsTest`, `RunIntakeTest` (unit); `RunLogIntegrationTest`, `RunLogAccessIntegrationTest`, `RunLogDownloadErrorTest`, `RunLogRestartIntegrationTest` (full application)
- **Hand test:**
  1. Start a workflow with a LOOP and a node that fails. Download the log with `GET /api/runs/{run}/log`.
  2. Start a long run. Download its log during the run.
  3. Stop core during this run, and start core again. Download the log after the end.
  4. Download a log as an OpenCelium user without access to the workflow.
  5. Each step has 1 line, and each number exists 1 time. The failed node has its `message`. Step 4 gets 404.
- **Size:** approximately 900 lines: above 700 lines, the reviewer decides. The reports, the working file and core are 1 path, and a part of it has no visible result.
- **Depends on:** a `refactor` PR outside this list that moves the run record to `core.monitoring.record`
- **Status:** open

## Task 2: feat(execution): show each request and round in the run log
- **Criteria:** WLG-01.1 for a request and a round, WLG-01.2
- **Read:** plan: Interfaces and contracts (a request, a block), Risks, decision 3; engine document: 5, 8, 10, 14; architecture: 3.3, decisions 52, 74, 75
- **Function:** The run log shows each request with its try, its page and its number, also an authentication step. It also shows each round, each wait, each stop and each restart. A request that was open at a crash gets its end.
- **Tests:** `NodeRequestReportTest`, `NodeRepeatContinuationTest`, `AuthenticationRunTest`, `FlowTest` (unit); `RunLogRequestsIntegrationTest`, `RunLogWaitIntegrationTest`, `RunLostRequestIntegrationTest` (full application)
- **Hand test:**
  1. Start a workflow with a LOOP, a list with 3 pages, a divided list and a node with `retry`.
  2. Let the test server answer 1 request with 401 and 1 request with 500.
  3. Kill the process of core during a `POST`. Start core again.
  4. Stop a run.
  5. The log shows each request of the test server 1 time, each round and the stop. The open `POST` has `request-lost`.
- **Size:** approximately 450 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): keep the requests and responses of a run encrypted
- **Criteria:** WLG-04 for a request and a response, WLG-05.3, WLG-01.4
- **Read:** plan: Interfaces and contracts (the key of a run log, the collections, the run record, the notes in the data), Test strategy, Definition of done, decisions 1, 4; engine document: 10, 16; architecture: 3.4, 6.5, 6.9, decisions 13, 14, 15, 24, 73
- **Function:** With `edit`, the download also shows each request and each response, without a secret. The PR corrects architecture 6.9 and CONTRIBUTING 8 with `secrets::run-log`. No release is possible between tasks 3 and 8, because the data have no limit and no end.
- **Tests:** `RunLogCipherTest`, `LoggedRequestTest`, `FeatureBoundariesTest` (unit); `RunLogSecretsIntegrationTest`, `RunLogDataIntegrationTest`, `RunLogProxyIntegrationTest`, `RunLogNotReadableTest`, `RunKilledProcessTest` (full application)
- **Hand test:**
  1. Start a workflow whose connector has an authentication step and a token in a header. Download its log with `edit`.
  2. Download the same log with only `view`.
  3. Open `run_log_facts`, `run_log_data` and the run record in MongoDB.
  4. Search the application log for a value of a response.
  5. Step 1 shows each body and `{token}`. Step 2 shows only facts. Steps 3 and 4 show no value.
- **Size:** approximately 600 lines. A store of data without the encryption is not safe, so a split is not possible.
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): show the values that each node used
- **Criteria:** WLG-01 with 3, WLG-04 for each other value
- **Read:** plan: Interfaces and contracts (the job message, the values of a field, the printed text), Risks, decision 1; engine document: 2, 6, 7, 10, 12, 15; architecture: 3.2, 3.3, decisions 64, 65, 69, 73, 78
- **Function:** With `edit`, the log shows for each field its text, the values that it read, each missing value with its reason, and its result. It also shows the printed text of a script, the start data, the global variables and the names of the connectors.
- **Tests:** `NodeFieldReportTest`, `NodeValueTest`, `QuickJsRunTest`, `JobMessageFormTest` (unit); `RunLogValuesIntegrationTest`, `RunLogScriptIntegrationTest`, `RunLogStartDataIntegrationTest`, `RunLogSecretsIntegrationTest` (full application)
- **Hand test:**
  1. Make a workflow with a webhook, a secret global variable, an IF, a LOOP and a script with `console.log`.
  2. In 1 field, read a place that does not exist, with `?`. Call the webhook, and download the log.
  3. Change the secret global variable. Call the webhook again, and download the log.
  4. Each field shows its values and its result, and the missing value shows its reason.
  5. The script shows its printed text. The secret global variable shows only its revision number, which is different in step 3.
- **Size:** approximately 650 lines. The fields and the start of the run use 1 form for a value and for a secret.
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): start a test run with complete bodies in its log
- **Criteria:** WLG-03 without 1, WLG-05.2, WLG-06 with 1, WLG-04 for a test run
- **Read:** plan: Interfaces and contracts (the job message, the run record, the notes in the data, the endpoints, the settings), Test strategy, Definition of done, decisions 2, 4; engine document: 2, 10; architecture: 3.4, 6.4, decisions 7, 19, 20, 21, 78, 82
- **Function:** An OpenCelium user with `edit` starts a test run, and the run record shows `test`. Its log keeps each body complete, and the log of each other run cuts a large body. Each log shows the `draft` that the run executed.
- **Tests:** `CutValueTest`, `SecondStartRuleTest`, `RunTurnTest` (unit); `RunStartIntegrationTest`, `TestRunIntegrationTest`, `TestRunSecondStartTest`, `RunLogDraftIntegrationTest`, `RunLogSizeIntegrationTest`, `RunLogSecretsIntegrationTest` (full application)
- **Hand test:**
  1. Start a workflow with a response of 200 KB. Download its log.
  2. Start the workflow with the body `{"test": true}`. Read the run record, and download the log.
  3. Change the workflow. Download the 2 logs again.
  4. Start a test run with only `execute`.
  5. Log 1 has a note with the full size, and log 2 has the full body. The 2 logs keep the old `draft`. Step 4 gets 403.
- **Size:** approximately 600 lines. The start, the limit and the draft change the same turn of a run.
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(execution): keep the run log when the database does not answer
- **Criteria:** WLG-07, WLG-06.2, WLG-06.3
- **Read:** plan: Interfaces and contracts (the confirmation, the tenant of a block, the notes in the data, the settings), Test strategy, Risks, decision 3; engine document: 10, 13, 14; architecture: 3.3, 6.2, 6.4, decisions 20, 73, 74, 75
- **Function:** A run completes when the database does not answer, and its log later has each step, also after a restart of core. Above a limit, or after a defect in the log, a report shows only its facts and the reason.
- **Tests:** `RunLogLimitsTest`, `RunLogDefectTest`, `WaitingBlocksTest` (unit); `RunLogDatabaseLossTest`, `RunLogDatabaseLossRestartTest`, `RunLogLimitsIntegrationTest` (full application)
- **Hand test:**
  1. Start a run with a long LOOP. Stop MongoDB for 10 minutes, and start it again.
  2. Start the run again. Stop MongoDB until the LOOP is done. Then stop core, and start MongoDB and core.
  3. Set `runs.max-log-size-mb` to 1. Start a workflow with more data whose last node fails.
  4. The 2 runs complete, and each log has each step 1 time.
  5. In the log of step 3, the last node has its data. Some earlier reports have only facts and `log-size`.
- **Size:** approximately 400 lines
- **Depends on:** task 5
- **Status:** open

## Task 7: feat(core): delete old runs and the runs of a deleted workflow
- **Criteria:** WLG-08, WLG-09
- **Read:** plan: Modules and packages, Interfaces and contracts (the life of the runs, the triggers that exist, the collections, the run record), Risks, Definition of done, decisions 5, 6, 7; architecture: 3.4, 6.3, 6.4, 6.9, decisions 15, 33, 36, 43, 60
- **Function:** Each hour, core deletes the old runs of each tenant and the runs of a deleted workflow. The run record shows `logData`. The PR text gives the time of an examination with 100,000 old runs. The PR corrects architecture 6.9 and CONTRIBUTING 8 with `run_log_tenants`.
- **Tests:** `OldRunsTest`, `BuildRulesTest`, `FeatureBoundariesTest` (unit); `OldRunsIntegrationTest`, `OldRunsOfTriggersTest`, `DeletedWorkflowRunsTest`, `RunLifeInstancesTest`, `RunLifeCloudTest`, `RunDataDeleteCrashTest`, `OldRunsLoadTest` (full application)
- **Hand test:**
  1. Start workflow A 3 times. In MongoDB, change the end of these runs to 40 days before.
  2. Start workflow B with a long LOOP. Delete workflow B during the run, and read the run.
  3. After the end of the run, set the next time in `run_log_tenants` to the past.
  4. Read the runs of the 2 workflows after 1 minute.
  5. Only the newest run of A stays, with `logData` `deleted`. The runs of B give 404, and MongoDB has no document of them.
- **Size:** approximately 400 lines. The 2 criteria use 1 examination and 1 delete.
- **Depends on:** task 5, and a `refactor` PR outside this list that moves the timer of the schedules to `core.tenant.due`
- **Status:** open

## Task 8: feat(core): delete the old data of the runs of a workflow
- **Criteria:** WLG-10, WLG-03.1
- **Read:** plan: Interfaces and contracts (the life of the runs, the run record, the settings), Risks, decision 5; architecture: 3.4, 6.4, 6.5, decisions 14, 19, 20, 33
- **Function:** Each hour, core also deletes the data of the runs that their workflow does not keep longer. The facts stay.
- **Tests:** `OldRunDataTest` (unit); `OldRunDataIntegrationTest`, `KeptRunDataIntegrationTest`, `RunDataSizeIntegrationTest`, `TestRunIntegrationTest` (full application)
- **Hand test:**
  1. Set `keepLogDataDays` of a workflow to 0. Start 4 runs that fail, then 1 test run, then 1 run that completes.
  2. Set the next time in `run_log_tenants` to the past. Read the 6 runs after 1 minute.
  3. Set `keepLogDataDays` to 7 and `runs.max-workflow-logs-mb` to 1. Start 3 runs with more data, and do step 2 again.
  4. In step 2, 3 failed runs and the test run show `all`. The other 2 runs show `deleted` and keep their facts.
  5. In step 3, the run with the oldest end loses its data first.
- **Size:** approximately 350 lines
- **Depends on:** task 7
- **Status:** open
