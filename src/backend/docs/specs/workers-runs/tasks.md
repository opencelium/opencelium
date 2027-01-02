# Workers: the runs on a worker: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): show why a run waits for a worker
- **Criteria:** WKJ-02.2, WKJ-02.3
- **Read:** plan: Modules and packages, Interfaces and contracts (the places, the run record), Definition of done, decision 5; architecture: 3.4, 5.3, 6.9, decisions 4, 36, 82
- **Function:** With a broker connection, a run waits, and its run record shows the reason. Until task 2, no run goes to a worker, so each worker has 0 places. The PR corrects the specs in the first row of the table in the plan, section Definition of done.
- **Tests:** `RunPlacesTest`, `RunQueueTest` (unit); `WaitReasonIntegrationTest`, `WaitReasonEndIntegrationTest`, `RunTransportIntegrationTest`, `WorkersEndpointTest` (full application)
- **Hand test:**
  1. Set a broker connection to a host that does not answer. Start a workflow, and read the run.
  2. Set the address of a RabbitMQ. Read the run.
  3. Start a worker and add it. Read the run and the worker list.
  4. Set `runs.max-wait-minutes` to 1. Start the workflow, and read the run after 1 minute.
  5. The reasons are `broker-not-reachable`, `no-worker` and `no-free-place`. Run 2 shows `start-too-late`, and its message names the reason.
- **Size:** approximately 500 lines. The reason and the end with this reason use 1 contract for the places.
- **Depends on:** task 6 of `workers`, task 5 of `workflows-run-restart`
- **Status:** in work

## Task 2: feat(core): send the job message of a run to a worker
- **Criteria:** WKJ-01.1, WKJ-01.3, WKJ-02 without the end of a run, WKJ-09.2, WKJ-09.3 for a job message
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the names on the broker, the messages, the contracts, `worker_runs`), Test strategy (the turn), Risks, decisions 3, 4; engine document: 2; architecture: 3.3, 3.4, 6.2, 6.3, 6.5, 6.9, decisions 4, 14, 20, 73, 77, 82, 86, 87
- **Function:** Core selects the worker with the most free places, and the job message waits in the queue of that worker. Until task 3, no worker reads it. The worker list shows `places` and `openRuns`. The PR corrects architecture 6.9 with `worker_runs`.
- **Tests:** `WorkerChoiceTest`, `JobMessageSealTest`, `BuildRulesTest` (unit); `WorkerPlacesIntegrationTest`, `WorkerPlacesInstancesTest`, `RunKeyCopyIntegrationTest`, `RunTurnCrashIntegrationTest`, `BrokerMessageLimitTest`, `RunTransportIntegrationTest` (full application)
- **Hand test:**
  1. Add 2 workers, and set `runs.max-parallel` to 1. Start a workflow 3 times.
  2. Read the worker list and the 3 runs.
  3. In the management page of RabbitMQ, open the 2 queues `opencelium.jobs.*`.
  4. Read 1 message with the option that keeps it in the queue.
  5. Each queue has 1 message, which shows only IDs. Each worker has `openRuns` 1. Run 3 shows `no-free-place`.
- **Size:** approximately 650 lines. The place, the seal and the send are the steps of 1 turn.
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(worker): execute a run after the answer of core
- **Criteria:** WKJ-01 without the run record, WKJ-06.2, WKJ-09 for a question and an answer
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the names on the broker, the messages, the saved run, the run record, the scripts), Test strategy, decision 2; engine document: 2, 3, 14, 16; architecture: 3.3, 3.5, 6.2, 6.9, decisions 3, 9, 73, 74, 77, 80, 87
- **Function:** A worker takes its job message, asks core, and executes the run after a "yes", also with scripts. Until task 4, the run record keeps `waiting`, and the run keeps its place. Until task 5, a worker does not continue a saved run after its restart, and it gets no stop. Until task 6, a worker without core continues its runs. Thus no release is possible between tasks 3 and 6. The PR corrects the clause "No run goes to a worker" of the workers spec. It also corrects architecture 6.9 and CONTRIBUTING 8: the rule on QuickJS and `secrets::worker-messages`.
- **Tests:** `WorkerMessageTest`, `RunQuestionTest`, `RunIntakeTest`, `WorkerRunsTest`, `BuildRulesTest` (unit); `RunOnAWorkerIntegrationTest`, `RunQuestionIntegrationTest`, `SecondDeliveryIntegrationTest`, `FalseAnswerIntegrationTest`, `WorkerEngineTest` (full application)
- **Hand test:**
  1. Start core and 2 workers from the real jars, and add the workers.
  2. Start 2 times a workflow with a script and a `POST` to a test server.
  3. Read the application log of core.
  4. The test server gets 1 request for each run. The log names a different worker for each run.
- **Size:** approximately 900 lines: above 700 lines, the reviewer decides. Without the question, a job message that comes a second time gives a second run, so a split leaves an unsafe worker.
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(core): show the states of a run on a worker
- **Criteria:** WKJ-01.2, WKJ-02.1, WKJ-05, WKJ-09 for a block and for a refused job message
- **Read:** plan: Interfaces and contracts (the names on the broker, the messages, `worker_runs`, the run record), Test strategy, Risks, decisions 1, 2; engine document: 10, 14; architecture: 3.3, 3.4, 6.2, decisions 73, 74, 75, 87
- **Function:** The run record shows each node and the end of a run on a worker, and the end gives the place to the next run. A job message that the worker refuses also ends its run.
- **Tests:** `StateBlockTest`, `StateSenderTest`, `BlockCipherTest` (unit); `WorkerStatesIntegrationTest`, `WorkerStatesInstancesTest`, `WorkerStatesLossTest`, `FalseBlockIntegrationTest`, `WorkerRefusalIntegrationTest`, `WorkerMessageBytesTest`, `RunValueLogTest` (full application)
- **Hand test:**
  1. Set `runs.max-parallel` to 1. Start 2 times a workflow with a LOOP of 15 minutes.
  2. Read run 1 each 5 seconds.
  3. Stop RabbitMQ for 10 minutes, and start it again.
  4. Stop core for 1 minute, and start it again.
  5. Run 1 shows each round and `completed`. Then run 2 starts. The test server gets each request 1 time.
- **Size:** approximately 800 lines: above 700 lines, the reviewer decides. A worker side without the core side has no visible result.
- **Depends on:** task 3, and a `refactor` PR outside this list that moves the collection of the states to `execution`
- **Status:** open

## Task 5: feat(core): stop or continue a run on a worker
- **Criteria:** WKJ-04, WKJ-06, WKJ-07.1, WKJ-09 for a stop and for the list of the saved runs
- **Read:** plan: Interfaces and contracts (the messages, the saved run, the run record), Test strategy (the stop and the "yes", the lost data); engine document: 2, 14; architecture: 3.4, decisions 73, 74, 77, 87
- **Function:** An OpenCelium user stops a run on a worker, also before its start. After a restart of the worker, its open runs continue, and an ended run sends nothing. A run whose data the worker lost fails.
- **Tests:** `RunQuestionTest`, `WorkerRunsTest`, `RunWatchTest` (unit); `WorkerStopIntegrationTest`, `WorkerStopAndAnswerTest`, `WorkerRestartIntegrationTest`, `WorkerLostDataIntegrationTest`, `FalseSavedRunListTest`, `OldMessageIntegrationTest` (full application)
- **Hand test:**
  1. Start a workflow with a long LOOP, and stop the run.
  2. Start the workflow again. Kill the process of the worker, and start the worker again.
  3. Do step 2 again, but stop core first, and start core 2 minutes after the worker.
  4. Start the workflow again. Stop the worker, delete its folder with the working file, and start the worker.
  5. The runs show `stopped`, `completed`, `completed` and `saved-data-not-usable`. Run 3 sends no request during the 2 minutes.
- **Size:** approximately 550 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(core): end the runs of a worker that does not answer
- **Criteria:** WKJ-07, WKJ-09 for the heartbeat of core
- **Read:** plan: Interfaces and contracts (the messages, the run record), Test strategy (the lost database); engine document: 14; architecture: 3.4, decisions 74, 82, 88
- **Function:** The run record shows that the worker is not reachable. Core and the worker end a run after its longest downtime, the worker first. After a new address of RabbitMQ or a new broker login, the open runs go on.
- **Tests:** `CoreHeartbeatTest`, `WorkerDowntimeTest`, `RunServiceCalculatedEndTest` (unit); `WorkerLossIntegrationTest`, `WorkerDowntimeIntegrationTest`, `WorkerLossStopTest`, `WorkerDatabaseLossTest`, `BrokerChangeIntegrationTest` (full application)
- **Hand test:**
  1. Set `runs.max-downtime-hours` to 1. Start 2 workflows with a LOOP of 2 hours on 1 worker.
  2. Kill the process of the worker, and read the 2 runs after 30 seconds.
  3. Stop run 1, and read it after 5 minutes.
  4. Start the worker after 65 minutes.
  5. Step 2 shows `workerReachable` `false`. Run 1 shows `stopped` with `worker-not-reachable`. Run 2 shows `downtime-too-long`. The worker sends no request.
- **Size:** approximately 600 lines. The 2 sides use 1 limit, so a split leaves 2 different limits.
- **Depends on:** task 5
- **Status:** open

## Task 7: feat(core): remove a worker with open runs
- **Criteria:** WKJ-08
- **Read:** plan: Interfaces and contracts (the contracts, the endpoints); architecture: 3.4, 6.9, decisions 19, 22, 36, 74
- **Function:** An admin confirms the remove of a worker with open runs, and these runs fail immediately.
- **Tests:** `WorkerRemoveIntegrationTest`, `WorkerRemoveCrashTest`, `WorkersEndpointTest` (full application)
- **Hand test:**
  1. Start 3 workflows with a long LOOP on 1 worker.
  2. Remove the worker with `DELETE /api/workers/{id}`.
  3. Send the same request with `failOpenRuns=true`. Read the 3 runs and the worker list.
  4. Step 2 gets 409 with the number 3. The runs show `worker-removed`, and the worker is `new`. The test server gets no new request.
- **Size:** approximately 250 lines
- **Depends on:** task 6
- **Status:** open

## Task 8: feat(core): give no run to a worker with a problem
- **Criteria:** WKJ-03
- **Read:** plan: Interfaces and contracts (the messages, the places), Definition of done; engine document: 2, 14; architecture: 3.4, decisions 73, 74, 78
- **Function:** The worker list shows the `problem` of a worker, and core gives it no run. The PR corrects the specs in the last row of the table in the plan, section Definition of done.
- **Tests:** `HeartbeatMessageTest`, `HeartbeatCheckTest`, `WorkerChoiceTest` (unit); `WorkerProblemIntegrationTest`, `WorkerUpgradeIntegrationTest`, `WorkerFullDiskIntegrationTest` (full application)
- **Hand test:**
  1. Build an `oc-worker.jar` with another format number. Start it with the data directory of the worker.
  2. Start a workflow. Read the run and the worker list.
  3. Stop this worker, and start the correct `oc-worker.jar`.
  4. Put the data directory of a second worker on a disk of 50 MB, and fill the disk.
  5. The list shows `core-upgrade-needed` and then `cannot-save`. The run shows `worker-not-ready`, and it completes after step 3.
- **Size:** approximately 350 lines
- **Depends on:** task 7
- **Status:** open
