# Workflows: a list in more than 1 request: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): send a list in more than 1 request
- **Criteria:** SPL-01, SPL-03, SPL-06 for a `list` without a place, SPL-09. **Status:** done

## Task 2: feat(execution): show the failed requests of a divided list
- **Criteria:** SPL-02, SPL-07, SPL-08 for `failed` without a request selector. **Status:** done

## Task 3: feat(execution): read each response of a divided list
- **Criteria:** SPL-08. **Status:** done

## Task 4: feat(execution): fill a list from the description of 1 element
- **Criteria:** SPL-04, SPL-05, SPL-06. **Status:** done
