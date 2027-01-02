# Workflows: the continuation of a run after a restart: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): keep the open runs in a working file
- **Criteria:** WRR-09. **Status:** done

## Task 2: feat(core): continue an open run after a restart
- **Criteria:** WRR-01, WRR-02, WRR-03, WRR-06. **Status:** done

## Task 3: feat(execution): continue a run inside a loop, a split or a retry
- **Criteria:** WRR-01 for an open LOOP, WRR-02 for `retry`, `continue` and `split`, WRR-09 for the calculated values. **Status:** done

## Task 4: feat(core): fail a run after its longest downtime
- **Criteria:** WRR-04, WRR-05, WRR-06 for another core instance. **Status:** done

## Task 5: feat(execution): fail a run that cannot continue
- **Criteria:** WRR-07, WRR-08. **Status:** done
