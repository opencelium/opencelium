# Workflows: the schedules: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): show the next times of a cron rule
- **Criteria:** SCH-02, SCH-03 for the preview, SCH-09 for the calculated times. **Status:** done

## Task 2: feat(core): keep a schedule of a workflow
- **Criteria:** SCH-01 for the make and the read, SCH-03 for the make. **Status:** done

## Task 3: feat(core): list the schedules of the workflows
- **Criteria:** SCH-01 for the list, SCH-02 for the list. **Status:** done

## Task 4: feat(core): change, switch and delete schedules
- **Criteria:** SCH-04 without the runs, SCH-03 for a change. **Status:** done

## Task 5: feat(core): switch schedules off when a workflow gets a new owner
- **Criteria:** SCH-05. **Status:** done

## Task 6: feat(core): start a run at the time of a schedule
- **Criteria:** SCH-06 without `lastRun` and `failedInSequence`, SCH-08, SCH-09, SCH-04 for the runs. **Status:** done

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
- **Status:** in work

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
