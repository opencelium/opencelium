# Workflows: the LOOP node in a run: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): run a loop 1 round after the other
- **Criteria:** WLO-01, WLO-03, WLO-04, WLO-05, WLO-06, WLO-07, WLO-08. **Status:** done

## Task 2: feat(execution): name the round of an error in a loop
- **Criteria:** WLO-03, WLO-06, WLO-07, for `round` in an error. **Status:** done

## Task 3: feat(execution): open more than 1 round of a loop at a time
- **Criteria:** WLO-02, and WLO-06 for an open request in another round. **Status:** done

## Task 4: feat(execution): use a script as the items of a loop
- **Criteria:** WLO-04, WLO-05, for a script as `items`. **Status:** done
