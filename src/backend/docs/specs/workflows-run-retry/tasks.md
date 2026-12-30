# Workflows: the repeat of a failed request: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): give a node its own time limit
- **Criteria:** WRT-09, WRT-02 for `timeoutSeconds`. **Status:** done

## Task 2: feat(execution): repeat a failed request of a node
- **Criteria:** WRT-01, WRT-02 for `retry`, WRT-03, WRT-04, WRT-05, WRT-07. **Status:** done

## Task 3: feat(execution): end the wait of a node at a stop
- **Criteria:** WRT-08. **Status:** done

## Task 4: feat(execution): wait for the time of the header retry-after
- **Criteria:** WRT-06. **Status:** done
