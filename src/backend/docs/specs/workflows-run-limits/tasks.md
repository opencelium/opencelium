# Workflows: the limits of the runs: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

"The other specs" of the plan names the text of the closed specs that each PR changes.

## Task 1: feat(core): start a second run in parallel by default
- **Criteria:** WRL-06 (the default), WFS-09 of workflows-settings. **Status:** done

## Task 2: feat(execution): fail a run after its longest run time
- **Criteria:** WRL-08. **Status:** done

## Task 3: feat(core): examine a run at its turn and not at its start
- **Criteria:** WRL-01, WRL-03, WRL-05 (a stop before the turn). **Status:** done

## Task 4: feat(core): limit the open runs of a core process
- **Criteria:** WRL-02, WRL-05. **Status:** done

## Task 5: feat(core): limit the waiting runs of a tenant and a workflow
- **Criteria:** WRL-04. **Status:** done

## Task 6: feat(core): start a run with wait after the open run
- **Criteria:** WRL-06. **Status:** done

## Task 7: feat(core): refuse a start with skip during an open run
- **Criteria:** WRL-07. **Status:** done

## Task 8: feat(core): limit the open runs of a cloud tenant
- **Criteria:** WRL-09. **Status:** done
