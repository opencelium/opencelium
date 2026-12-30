# Workflows: the pause of all schedules: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): pause all schedules of a tenant
- **Criteria:** WSP-01, WSP-02, WSP-03
- **Read:** architecture: 3.4, 6.4, decisions 15, 41, 51, 66
- **Function:** An admin pauses all schedules of the tenant with 1 setting, and a read of a schedule shows the pause. The PR adds the field `paused` to the workflows-schedules spec and the setting to architecture sections 3.4 and 6.4.
- **Tests:** SchedulePauseIntegrationTest (full application, `core.trigger.due`); SchedulePauseReadIntegrationTest (full application, `core.trigger.schedule`); DueSchedulesTest (unit); ScheduleCloudTest and ScheduleDowntimeTest (full application, 1 more test each)
- **Hand test:** 1. Make a schedule for each 10 seconds; expect runs. 2. Set `workflows.schedules-paused` to `true`; expect no new run. 3. Read the schedule; expect `paused` with `true` and no `nextRunAt`. 4. Start the workflow by hand; expect 1 run. 5. Set `false` after 1 minute; expect the next run at its usual time and no late run.
- **Size:** approximately 150 lines
- **Depends on:** nothing
- **Status:** in work
