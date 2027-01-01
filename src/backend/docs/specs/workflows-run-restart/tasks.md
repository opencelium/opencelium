# Workflows: the continuation of a run after a restart: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): keep the open runs in a working file
- **Criteria:** WRR-09
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the files in the data directory, the reports), Test strategy (the order of the disk for a job message, the logs, the helper for 2 core instances), Risks, Definition of done, decisions 4, 5, 6, 7; engine document: 3, 14, 16; architecture: 3.3, 4.1, 6.4, 6.8, 6.9, decisions 3, 13, 73, 74
- **Function:** The data directory holds the encrypted data of each open run until the end of the run, and a second process with this directory stops. Until task 2, a start deletes this data, and the open runs fail as in the workflows-run spec. The root build file sets the version of the SQLite library for all modules. The PR corrects architecture sections 3.3, 4.1, 6.4, 6.8 and 6.9, and CONTRIBUTING sections 8 and 9.1.
- **Tests:** `WorkingFolderTest`, `WorkingFileTest`, `WorkingFileWriteTest`, `WorkingFileBytesTest`, `SavedValueCipherTest`, `SavedResultTest`, `SavedStepsTest`, `RunIntakeTest`, `SqliteVersionTest`, `BuildRulesTest` (unit); `WorkingFileIntegrationTest`, `RunValueLogTest` (full application)
- **Hand test:**
  1. Start `oc-app.jar` in a container that permits no program in `/tmp`.
  2. Start a workflow. Node 1 gets a ticket, and the test server holds the request of node 2.
  3. Read the working file as another system user, and start a second core with the same data directory.
  4. As root, search all files of the folder for the title of the ticket, also after the run.
  5. The log has no native-access warning. The host refuses the read, core 2 stops, and no file has the title.
- **Size:** approximately 750 lines, above 700 lines, the reviewer decides. Without the write thread, the encryption or the steps, a person cannot examine the file.
- **Depends on:** no task of this list. Tasks 3 and 4 of workflows-run-split and tasks 2, 3 and 4 of connectors-limits must be on `next`, because they change the same code.
- **Status:** in work

## Task 2: feat(core): continue an open run after a restart
- **Criteria:** WRR-01 for a run without an open LOOP, WRR-02 for a node without `retry`, `continue` and `split`, WRR-03, WRR-06 for the start of core
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the contracts of the engine, the answer of core, the steps of an open request, the reports, the run record), Test strategy (the order of the disk for a `POST`, the skip, 2 errors, the stop, the logs), decisions 2, 3, 8; engine document: 3, 4, 10, 14; architecture: 3.4, 6.8, decisions 4, 72, 74, 75, 82
- **Function:** An open run continues with its next node after a planned stop or a crash, and the application log does not name it as lost. Until task 3, a run in an open LOOP fails with `process-ended`, and each lost request that is not a `GET` fails its run. Until task 4, the longest downtime is the time in the workflows-run spec. The PR corrects architecture sections 3.4 and 6.8, CONTRIBUTING section 9.1, and these specs: workflows-run, workflows-request, and workflows-run-retry for a planned stop.
- **Tests:** `SavedRunsTest`, `RunContinuationTest`, `FlowContinuationTest`, `ExecutionDataContinuationTest`, `OpenRequestTest`, `OpenRunsStopTest`, `LastStatesTest`, `RunPlacesTest` (unit); `RunRestartIntegrationTest`, `RunRestartStopIntegrationTest`, `RunShutdownIntegrationTest`, `RunCrashIntegrationTest`, `RunKilledProcessTest` (full application)
- **Hand test:**
  1. Make a workflow with 3 nodes. The test server answers the `GET` of node 2 after 60 seconds.
  2. Start the workflow, stop core as planned during node 2, and start core.
  3. Start the workflow again, kill the process of core during node 2, and start core.
  4. Change node 2 to a `POST`, and do step 3 again.
  5. Runs 1 and 2 complete with `restarts` 1, and node 1 executes 1 time. Run 3 shows `request-lost`.
- **Size:** approximately 800 lines, above 700 lines, the reviewer decides. Without the skip, the answer of core or the open request, a request can go out 2 times.
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): continue a run inside a loop, a split or a retry
- **Criteria:** WRR-01 for an open LOOP, WRR-02 for `retry`, `continue` and `split`, WRR-09 for the calculated values
- **Read:** plan: Interfaces and contracts (the steps of an open request, the reports), Test strategy (the skip, the logs), decisions 3, 4; engine document: 4, 5, 6, 8, 14; architecture: 3.3, decisions 39, 69, 72, 74, 76
- **Function:** A run continues in the middle of a LOOP, of a divided list and of the tries of a node. The PR corrects these specs: workflows-run-loop and workflows-run-retry.
- **Tests:** `FlowLoopContinuationTest`, `FlowContinuationTest`, `ExecutionDataContinuationTest`, `NodeRepeatContinuationTest`, `NodeSplitContinuationTest`, `OpenRequestTest`, `WorkingFileBytesTest` (unit); `RunLoopRestartIntegrationTest`, `RunLostRequestIntegrationTest`, `RunKilledProcessTest` (full application)
- **Hand test:**
  1. Start `oc-app.jar` in a virtual machine, and a test server that counts the requests on the host.
  2. Start a LOOP of 1,000 rounds with a `POST` and `retry`, and then a node with `split`.
  3. Kill the process of the virtual machine in the LOOP and in the divided list. Start it again each time.
  4. Remove `retry`, set `onError` to `continue`, and do step 3 again.
  5. The 2 runs complete. The server gets each element 1 time, except the elements of an open request.
- **Size:** approximately 450 lines. A LOOP and a node with `split` or `retry` use the same saved steps, and the tests are the same.
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(core): fail a run after its longest downtime
- **Criteria:** WRR-04, WRR-05, WRR-06 for another core instance
- **Read:** plan: Modules and packages, Interfaces and contracts (the files in the data directory, the answer of core, the run record, the used run time, the settings), Test strategy, decision 1; engine document: 3, 10, 14; architecture: 3.4, 4.1, 6.4, decisions 12, 24, 74, 82
- **Function:** An admin sets the longest downtime, and an open run waits this long for its process or for the database. A run that the engine did not accept before the end of its process gets `process-ended`. The PR corrects architecture sections 3.4, 4.1 and 6.4, and these specs: workflows-run and workflows-run-limits.
- **Tests:** `ProcessIdTest`, `LongestRunTimeTest`, `RunSignOfLifeTest`, `RunServiceCalculatedEndTest`, `StartedRunTest` (unit); `RunDowntimeIntegrationTest`, `RunDowntimeInstancesTest`, `RunDatabaseLossTest`, `RunProcessEndedIntegrationTest`, `TenantLimitCloudTest`, `RunLimitSettingsIntegrationTest` (full application)
- **Hand test:**
  1. Set `runs.max-downtime-hours` to 1. Start a LOOP that needs 15 minutes.
  2. Stop MongoDB for 10 minutes during the run, and start it again.
  3. Start the workflow again, kill the process of core, and start core after 10 minutes.
  4. Do step 3 again, but start core after 65 minutes.
  5. Runs 1 and 2 complete. Run 3 shows `downtime-too-long`, and the server gets no request of it after the start.
- **Size:** approximately 500 lines. The start of core, the other core instances and the stop procedure use 1 limit, so a split leaves 2 different limits.
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(execution): fail a run that cannot continue
- **Criteria:** WRR-07, WRR-08
- **Read:** plan: Interfaces and contracts (the contracts of the engine, the number of crashes, the format numbers, the settings), Test strategy (the full disk, 1 damaged value, the format), Definition of done, decision 1; engine document: 3, 14; architecture: 6.4, decisions 24, 74, 78
- **Function:** A run that cannot continue fails with its cause, and core also starts with a damaged working file. The PR corrects the specs in the row "The last task" of the plan, section Definition of done.
- **Tests:** `CrashMarkTest`, `WorkingFileFormatTest`, `WorkingFileDamageTest`, `WorkingFileFullDiskTest`, `SavedRunsTest`, `RunIntakeTest` (unit); `RunCrashCountIntegrationTest`, `RunSavedDataIntegrationTest`, `RunFullDiskIntegrationTest`, `RunLimitSettingsIntegrationTest` (full application)
- **Hand test:**
  1. Set `runs.max-crashes` to 2. Start a workflow, and kill the process of core 2 times during the run.
  2. Start the workflow again, kill the process, change bytes of the working file, and start core.
  3. Put the data directory on a disk of 50 MB, start the workflow, and fill the disk.
  4. Start the workflow again, and then delete the files that fill the disk.
  5. Run 1 shows `too-many-crashes`. Runs 2 and 3 show `saved-data-not-usable`. Run 4 waits, and then it completes.
- **Size:** approximately 350 lines
- **Depends on:** task 4
- **Status:** open
