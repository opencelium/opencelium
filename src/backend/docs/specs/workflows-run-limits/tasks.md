# Workflows: the limits of the runs: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

"The other specs" of the plan names the text of the closed specs that each PR changes.
Before task 3, 1 mechanical PR moves the classes of `core.dispatch` into the packages of the plan. It is not in this list.

## Task 1: feat(core): start a second run in parallel by default
- **Criteria:** WRL-06 (the default), WFS-09 of workflows-settings
- **Read:** plan: Interfaces and contracts (the endpoints, the other specs); architecture: 3.4 (workflow settings), decision 43
- **Function:** The read of a workflow shows 1 value for the second start. The PR changes the workflows-settings spec.
- **Tests:** AppliedSettingsTest (unit, `core.workflow.settings`); AppliedSettingsIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. Make a workflow without settings and read it; expect `parallel` as 1 text in `appliedSettings`. 2. Save it with `skip`; expect `skip` as 1 text.
- **Size:** approximately 120 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(execution): fail a run after its longest run time
- **Criteria:** WRL-08
- **Read:** plan: decision 6, Interfaces and contracts (the reports, the other specs); execution-engine-arch: sections 4, 13; architecture: decisions 72, 73
- **Function:** A run that takes too long stops, and its run record tells the limit. The PR changes the workflows-run spec.
- **Tests:** LongestRunTimeTest (unit, `execution.engine.flow`); LongestRunTimeIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Give a workflow a longest run time of 5 seconds. 2. Run 2 nodes in sequence, each with a request of 10 seconds. 3. Read the run after 15 seconds; expect `run-too-long`, `done` for the first node and `not-started` for the second one.
- **Size:** approximately 180 lines
- **Depends on:** tasks 4 to 7 of workflows-run
- **Status:** open

## Task 3: feat(core): examine a run at its turn and not at its start
- **Criteria:** WRL-01, WRL-03, WRL-05 (a stop before the turn)
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, Risks; architecture: 3.4, 6.2, 6.3, decisions 4, 15, 16, 19, 22, 56, 60, 70, 73, 82; workflows-run-start spec: Scope
- **Function:** Each start gives a waiting run at once, and a later read shows the result of the checks. A locked sender fails its waiting run. The PR changes the specs workflows-run-start and workflows-run.
- **Tests:** RunTurnTest (unit, `core.dispatch.queue`); RunTurnIntegrationTest, RunTurnStopIntegrationTest (full application, `core.dispatch.queue`); RunSenderIntegrationTest (full application, `core.dispatch.job`); RunIntakeTest (unit, `execution.engine.intake`)
- **Hand test:** 1. Start a correct workflow; expect 201, `waiting` and no revision number. 2. Read the run; expect `completed` and the revision number. 3. Take `execute` on a connector from an owner without the role `ADMIN`, and start again; expect 201. 4. Read that run; expect `failed` with `connector-not-usable`.
- **Size:** approximately 650 lines. Above the target, because a start without a turn gives a run that never starts.
- **Depends on:** tasks 4 to 7 of workflows-run
- **Status:** open

## Task 4: feat(core): limit the open runs of a core process
- **Criteria:** WRL-02, WRL-05
- **Read:** plan: decisions 4, 7, Interfaces and contracts (the settings), Test strategy (the memory), Risks; architecture: 6.4, 6.8, decisions 13, 20, 24, 82
- **Function:** A run without a free place waits, also after a restart, and an admin changes the number of places at runtime.
- **Tests:** RunPlacesTest (unit), RunQueueIntegrationTest, RunQueueInstancesTest, FiftyOpenRunsTest (full application), all in `core.dispatch.queue`; RunLimitSettingsIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Set `runs.max-parallel` to 1 and start 3 runs of 10 seconds; expect 1 run with `running`. 2. Set it to 2; expect 2 runs with `running`. 3. Stop core and start it; expect that the waiting run starts. 4. Run 20 and then 50 runs with a response of 1 MB; write the memory into the PR text.
- **Size:** approximately 300 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): limit the waiting runs of a tenant and a workflow
- **Criteria:** WRL-04
- **Read:** plan: Interfaces and contracts (the endpoints, the start, the settings); architecture: 6.4, decisions 13, 19, 20, 24, 43
- **Function:** A start into a full run queue gets an error that names the setting, and core keeps no run record.
- **Tests:** WaitingRunLimitsIntegrationTest (full application, `core.trigger`); RunLimitSettingsIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Set `runs.max-parallel` to 1 and `runs.max-waiting-per-workflow` to 2. 2. Start a workflow of 30 seconds 4 times; expect 429 for the last start. 3. Start another workflow; expect 201.
- **Size:** approximately 150 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(core): start a run with wait after the open run
- **Criteria:** WRL-06
- **Read:** plan: decisions 1, 3, 5, Modules and packages, Interfaces and contracts (the run record), Risks; architecture: 3.4, 6.3, 6.6, 6.9, decisions 11, 15, 16, 25, 83; design guide: rule 3
- **Function:** With `wait`, only 1 run of a workflow is open, also with 2 core instances and after a crash.
- **Tests:** SecondStartWaitIntegrationTest, SecondStartWaitInstancesTest (full application, `core.dispatch.queue`); CalculatedEndIntegrationTest (full application, `core.monitoring`); TenantIndexesIntegrationTest (full application, `core.tenant`)
- **Hand test:** 1. Save a workflow of 10 seconds with `wait` and start it 2 times; expect 1 run with `running`. 2. Start another workflow; expect that it runs immediately. 3. Start the first workflow 2 times and end core with `kill -9`. 4. Start core; after 6 minutes, expect `process-ended` and the start of the second run.
- **Size:** approximately 400 lines
- **Depends on:** tasks 1, 4
- **Status:** open

## Task 7: feat(core): refuse a start with skip during an open run
- **Criteria:** WRL-07
- **Read:** plan: decisions 1, 5, Interfaces and contracts (the endpoints, the start), Risks (the second start); architecture: decisions 19, 43, 83
- **Function:** With `skip`, a start gets an error while a run of the workflow waits or is open.
- **Tests:** SecondStartSkipIntegrationTest (full application, `core.trigger`); SecondStartSkipInstancesTest (full application, `core.dispatch.queue`)
- **Hand test:** 1. Save a workflow of 10 seconds with `skip` and start it. 2. Start it again; expect 409 with `run-skipped`. 3. Start it after the end of the first run; expect 201.
- **Size:** approximately 150 lines
- **Depends on:** task 6
- **Status:** open

## Task 8: feat(core): limit the open runs of a cloud tenant
- **Criteria:** WRL-09
- **Read:** plan: decisions 1, 2, 3, Interfaces and contracts (the collection `run_queues`), Risks, Definition of done; architecture: 6.3, 6.4, 6.9, decisions 11, 15, 20, 25, 83
- **Function:** In the cloud mode, a tenant at its limit waits while another tenant runs. Each deployment mode finds its waiting runs through the collection `run_queues`.
- **Tests:** TenantSequenceTest (unit), RunQueuesIntegrationTest, TenantLimitCloudTest, TenantLimitInstancesTest (full application), all in `core.dispatch.queue`; BuildRulesTest (unit, `core`)
- **Hand test:** 1. In the self-host mode, set `runs.max-parallel` to 1 and start 2 runs. 2. Read `run_queues` with `mongosh`; expect 1 document for `self-host-tenant`. 3. Read it after the last run; expect no document. 4. Run TenantLimitCloudTest with Gradle; expect a green result.
- **Size:** approximately 350 lines
- **Depends on:** task 6
- **Status:** open
