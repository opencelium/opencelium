# Workflows: the schedules: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): show the next times of a cron rule
- **Criteria:** SCH-02, SCH-03 for the preview, SCH-09 for the calculated times. The test of the list is in task 3, and the tests of a run are in task 6.
- **Read:** plan: Modules and packages, Interfaces and contracts, Test strategy, decisions 2, 5, 7; architecture: 3.4, 6.9, decisions 19, 22, 23, 36, 43
- **Function:** The preview endpoint gives the next times of a cron rule in the time zone of a workflow. It also shows the times in the night of a time change.
- **Tests:** `CronRuleTest`, `CronRuleNightTest` (unit); `SchedulePreviewIntegrationTest`, `FeatureBoundariesTest` (full application and build rule)
- **Hand test:**
  1. Save a workflow with the time zone `Europe/Berlin`.
  2. Ask for the preview of `0 30 2 * * *`, and then of a rule for only the day of the next time change.
  3. Ask for the preview of `0 30 2 * *` and of `@daily`.
  4. The first rule gives 5 times. The first time of the second rule agrees with SCH-09. The others get 400.
- **Size:** approximately 600 lines. The cron part has no caller without the preview, so the 2 parts stay together.
- **Depends on:** the refactoring PR that moves the 2 endpoints of `core.trigger` into `trigger.request`
- **Status:** in work

## Task 2: feat(core): keep a schedule of a workflow
- **Criteria:** SCH-01, SCH-03 for the make
- **Read:** plan: Interfaces and contracts, Test strategy, decision 5; architecture: 3.4, 6.6, decisions 15, 16, 41, 56, 70, 83
- **Function:** An OpenCelium user makes a schedule for a workflow and reads it with its next time. A schedule starts no run before task 6. The PR adds the schedules to architecture section 3.4.
- **Tests:** `ScheduleFieldsTest` (unit); `ScheduleMakeIntegrationTest`, `ScheduleAccessIntegrationTest` (full application)
- **Hand test:**
  1. Make a schedule for 02:30 each day, and read it.
  2. Read it as an OpenCelium user with `view`, and then without access.
  3. Make a schedule as the OpenCelium user with `view`.
  4. The reads give 200 with the next time, and then 404. The make gives 403.
- **Size:** approximately 600 lines. The stored schedule has no caller without the 2 endpoints.
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): list the schedules of the workflows
- **Criteria:** SCH-01 for the list, SCH-02 for the list
- **Read:** plan: Interfaces and contracts; architecture: decisions 15, 41, 56
- **Function:** The list gives the schedules of each workflow that the OpenCelium user can see, or of 1 workflow. A tenant admin gets all schedules of the tenant.
- **Tests:** `ScheduleListIntegrationTest`, `ScheduleListAllIntegrationTest` (full application)
- **Hand test:**
  1. Make 2 schedules for a workflow, and 1 for another workflow.
  2. Give another OpenCelium user `view` on the first workflow.
  3. Read the list as this OpenCelium user, and then with `all=true` as the admin.
  4. The first list has 2 schedules, and the second list has 3.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(core): change, switch and delete schedules
- **Criteria:** SCH-04, SCH-03 for a change. The test that no run starts is in task 6.
- **Read:** plan: Interfaces and contracts (the collections), Test strategy, Risks; architecture: decisions 19, 23, 40, 56
- **Function:** An OpenCelium user with `edit` changes a schedule, and switches or deletes 1 schedule or many. 1 application log line shows each such request.
- **Tests:** `ScheduleChangeIntegrationTest`, `ScheduleSwitchIntegrationTest`, `ScheduleDeleteIntegrationTest`, `ScheduleLogIntegrationTest` (full application); `ScheduleKeysTest` (unit)
- **Hand test:**
  1. Change the cron rule of a schedule, and read it.
  2. Switch 2 schedules off with 1 request, and read them.
  3. Delete these 2 schedules and an unknown schedule key with 1 request.
  4. Send the request again without the unknown schedule key.
  5. The next times change, and then they are `null`. The first delete gives 404, and the second one gives 204.
- **Size:** approximately 550 lines. The change, the switch and the delete share the examination of the access and the application log line.
- **Depends on:** task 2
- **Status:** open

## Task 5: feat(core): switch schedules off when a workflow gets a new owner
- **Criteria:** SCH-05
- **Read:** plan: Interfaces and contracts (the contract for the schedules of a workflow), Risks, decision 5; architecture: decisions 36, 60
- **Function:** The delete of an OpenCelium user switches off the schedules of its workflows before they move. The delete of a workflow deletes its schedules.
- **Tests:** `ScheduleOwnerMoveIntegrationTest`, `ScheduleWorkflowDeleteIntegrationTest`, `WorkflowMoveIntegrationTest` (full application)
- **Hand test:**
  1. Make a workflow and a schedule as Ben.
  2. Delete Ben as the admin, and read the schedule as the admin.
  3. Switch the schedule on, and then delete the workflow.
  4. The first read shows the schedule off. A read after the delete of the workflow gives 404.
- **Size:** approximately 200 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(core): start a run at the time of a schedule
- **Criteria:** SCH-06, SCH-08, SCH-09, and SCH-04 for the runs. The tests of `lastRun` and `failedInSequence` are in task 8, and the tests of a cloud tenant are in task 7.
- **Read:** plan: Approach, Test strategy, Risks, Definition of done, decisions 1, 4, 5; engine document: 2; workflows-run-limits spec; architecture: 3.4, decisions 15, 70, 73, 82, 83
- **Function:** Each schedule of a self-host installation starts its workflow at its time, and the run record names the schedule. After a downtime, 1 late run starts. The PR text has the result of the load test with 500 schedules.
- **Tests:** `DueSchedulesTest`, `RunTurnTest` (unit); `ScheduleStartIntegrationTest`, `ScheduleInstancesTest`, `ScheduleDowntimeTest`, `ScheduleNightTest`, `FeatureBoundariesTest` (full application and build rule)
- **Hand test:**
  1. Make a schedule for each 10 seconds, wait 1 minute, and read a run record.
  2. Stop core for 1 minute, and start it again.
  3. Switch the schedule off, and wait 30 seconds.
  4. Approximately 6 runs start in the first minute, 1 late run starts after the restart, and none after the switch.
- **Size:** approximately 700 lines. If it is above 700 lines, the reviewer decides. The reason: a start without the timer has no visible result.
- **Depends on:** task 5
- **Status:** open

## Task 7: feat(core): start the schedules of each cloud tenant
- **Criteria:** SCH-06 for more than 1 tenant
- **Read:** plan: Test strategy, Risks, Definition of done, decision 3; architecture: 6.3, 6.6, 6.9, decisions 11, 15, 20, 25
- **Function:** The schedules of all tenants start, and a look goes only to the tenants with a due schedule. The schedules from before this PR also start.
- **Tests:** `ScheduleTimesTest` (unit); `ScheduleCloudTest`, `ScheduleTimesIntegrationTest`, `BuildRulesTest` (full application and build rule)
- **Hand test:**
  1. Make a schedule before the change, and start core with the change.
  2. Make a schedule with an earlier time, and read the collection `schedule_times` with `mongosh`.
  3. Wait until the 2 times pass.
  4. The collection has 1 entry with the earlier time, and the 2 schedules start.
  5. Do the test `ScheduleCloudTest`, because the cloud mode has no login for a hand test.
- **Size:** approximately 350 lines
- **Depends on:** task 6
- **Status:** open

## Task 8: feat(core): show the last run and the skipped starts of a schedule
- **Criteria:** SCH-07, SCH-06 for `lastRun` and `failedInSequence`
- **Read:** plan: Interfaces and contracts, Risks, decisions 4, 6; workflows-run-limits spec; architecture: decisions 75, 82
- **Function:** A read and the list show the last run of a schedule, its failed runs in sequence, and its skipped starts with the reason. The PR text has the result of the load test of the list.
- **Tests:** `RunsOfAScheduleTest` (unit); `ScheduleRunsIntegrationTest`, `ScheduleSkipIntegrationTest`, `ScheduleSkipInstancesTest` (full application)
- **Hand test:**
  1. Make a schedule for each 10 seconds for a workflow whose request fails, and read it after 3 runs.
  2. Repair the workflow, set its second start to `skip`, and let its request need 25 seconds.
  3. Read the schedule after 1 minute.
  4. The first read shows 3 failed runs. The last read shows a last run and a count of skipped starts.
- **Size:** approximately 450 lines. The 2 parts change the same read form.
- **Depends on:** task 7
- **Status:** open
