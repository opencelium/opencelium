# Workflows: the run: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

A run that needs a function of an open task stays `waiting`, and it sends nothing.

## Task 1: feat(execution): fail a run with a mistake before its first request
- **Criteria:** WRN-01
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the reports, the run record), Risks; architecture: 3.3, 3.4, decisions 15, 61, 68, 69, 72, 73, 75; execution-engine-arch: section 3
- **Function:** The run record of a workflow with mistakes shows all of them and the state of each node. A correct run stays `waiting`.
- **Tests:** RunPreparationTest, RunIntakeTest (unit, `execution.engine`); RunPreparationIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Save a workflow with a `request` node that has an XML body, and with a LOOP node. 2. Start it. 3. Read the run record; expect `failed`, the 2 errors with their aliases, and `not-started` for each node. 4. Start a correct workflow; expect `waiting`.
- **Size:** approximately 600 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(execution): run the request nodes of a workflow in sequence
- **Criteria:** WRN-02, WRN-05 (1 branch), WRN-08 (no value in a response or a log line), WRN-09 (an internal error)
- **Read:** plan: Approach, Interfaces and contracts (the reports, the run record, an internal error), Test strategy, Risks; architecture: 3.3, 6.8, decisions 64, 69, 72, 73, 75; execution-engine-arch: sections 4, 5, 9
- **Function:** A workflow with `request` nodes runs from its first node to its last node. After its end, the run record shows the end state, each node and the errors.
- **Tests:** FlowTest, RunExecutionTest (unit, `execution.engine`); RunSequenceIntegrationTest, RunValueLogTest (full application, `core.dispatch`)
- **Hand test:** 1. Start a local HTTP server that shows each request. 2. Run 2 `request` nodes, the second one with a value of the first one; expect that value at the server. 3. Read the run record; expect `completed` and 2 times `done`. 4. Let the first node get 404; expect `failed`, and `not-started` for the second node.
- **Size:** approximately 650 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): run the operation nodes with their connectors
- **Criteria:** WRN-02 (an `operation` node, a global variable), WRN-08 (no credential in a response or a log line)
- **Read:** plan: Interfaces and contracts, Risks (the open tasks, a secret in memory); architecture: 3.3, 6.5, decisions 39, 50, 52, 53, 62, 64, 73, 76
- **Function:** A run uses the connector of each `operation` node, with its authentication steps, its paging and its secrets. It also uses the global variables of the workflow.
- **Tests:** RunConnectorsTest (unit, `execution.engine`); RunOperationIntegrationTest, RunVariablesIntegrationTest, RunSecretLogTest (full application, `core.dispatch`)
- **Hand test:** 1. Run an `operation` node whose connector has an authentication step; expect the step and then the request. 2. Use a secret global variable in a header; expect its value at the server. 3. Search the run record and the application log for the 2 credentials; expect nothing. 4. Read a list with 3 pages; expect 3 requests.
- **Size:** approximately 500 lines
- **Depends on:** task 2, and tasks 5 and 6 of workflows-run-start
- **Status:** open

## Task 4: feat(execution): run the branches of an if and a parallel node
- **Criteria:** WRN-03, WRN-04, WRN-05 (an open request of another branch)
- **Read:** plan: Approach, decision 4, Interfaces and contracts (the reports), Test strategy; architecture: 3.3, decisions 8, 61, 68, 71, 72; execution-engine-arch: sections 4, 7, 13
- **Function:** A run follows the branch of an IF node, and it executes the branches of a Parallel node at the same time. An error in 1 branch starts the stop procedure for all branches.
- **Tests:** FlowIfTest, FlowParallelTest, StopProcedureTest (unit, `execution.engine`); RunBranchesIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Run an IF with a false condition; expect the branch `else` and `not-started` in `then`. 2. Run 2 parallel requests of 5 seconds; expect an end after approximately 5 seconds. 3. Let 1 of them get 404 at once; expect `done` for the other one and `failed` for the run.
- **Size:** approximately 450 lines
- **Depends on:** task 2
- **Status:** open

## Task 5: feat(core): stop a run
- **Criteria:** WRN-06 (1 core instance), WRN-07
- **Read:** plan: Modules and packages, decision 2, Interfaces and contracts (the endpoints, the transport SPI, the run record); architecture: 3.2, 3.4, 6.2, 6.7, decisions 4, 19, 23, 41, 56, 60, 70, 72, 73
- **Function:** An OpenCelium user with `execute` stops a run. The run record shows the username of the sender and the end state.
- **Tests:** RunStopTest (unit, `execution.engine`); NodeActionStopTest (unit, `execution.node`); RunStopIntegrationTest, RunStopAccessIntegrationTest (full application, `core.trigger`)
- **Hand test:** 1. Run a node of 20 seconds with a node after it, and stop the run; expect 202. 2. Read the run after the 20 seconds; expect `stopped`, `done` and `not-started`. 3. Stop it again; expect 409. 4. Stop a run with only `view`; expect 403. 5. Stop a run during a list; expect no next page.
- **Size:** approximately 600 lines
- **Depends on:** tasks 3, 4
- **Status:** open

## Task 6: feat(core): show the state of each node during a run
- **Criteria:** WRN-08, WRN-06 (a second core instance)
- **Read:** plan: Approach, Modules and packages, decision 1, Interfaces and contracts (the run record), Risks (the blocked watch, the many nodes); architecture: 3.4, 6.3, 6.6, decisions 11, 15, 16, 75
- **Function:** A read during a run shows the nodes that ended and the open nodes. A stop also works through another core instance.
- **Tests:** OpenRunsTest (unit, `core.monitoring`); RunStateIntegrationTest, RunSizeIntegrationTest (full application, `core.monitoring`); RunStopInstancesTest (full application, `core.dispatch`)
- **Hand test:** 1. Run 3 nodes of 10 seconds each. 2. Read the run each 5 seconds; expect `running` and the change of each node. 3. Start a second core on the same database with another port. 4. Start a run on the first core and stop it through the second one; expect `stopped`.
- **Size:** approximately 500 lines
- **Depends on:** task 5
- **Status:** open

## Task 7: feat(core): fail a run after the loss of its process or its database
- **Criteria:** WRN-09
- **Read:** plan: decision 3, Interfaces and contracts (the stop of the open runs of a process, the run record, the planned stop), Risks; architecture: 3.4, 6.6, decisions 11, 72, 74, 75; execution-engine-arch: section 14
- **Function:** After a planned stop, a crash or a lost database, the run record shows the reason. No open run stays `running` for all time.
- **Tests:** OpenRunsStopTest (unit, `execution.engine`); RunSignOfLifeTest (unit, `core.monitoring`); RunShutdownIntegrationTest, RunCrashIntegrationTest, RunDatabaseLossTest (full application, `core.dispatch`)
- **Hand test:** 1. Stop core with Ctrl+C during a request of 10 seconds. 2. Start core and read the run; expect `failed` with `process-ended`. 3. End core with `kill -9` during a request and start it again. 4. Read the run after 6 minutes; expect the same code, also at the open node.
- **Size:** approximately 500 lines
- **Depends on:** task 6
- **Status:** open
