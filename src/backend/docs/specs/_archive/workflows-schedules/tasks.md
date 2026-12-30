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
- **Criteria:** SCH-06 for more than 1 tenant. **Status:** done

## Task 8: feat(core): show the last run and the skipped starts of a schedule
- **Criteria:** SCH-07, SCH-06 for `lastRun` and `failedInSequence`. **Status:** done
