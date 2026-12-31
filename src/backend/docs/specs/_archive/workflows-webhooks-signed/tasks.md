# Workflows: the signed calls of a webhook: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep a webhook with signed calls
- **Criteria:** WWS-01, WWS-02 without its third item. **Status:** done

## Task 2: feat(core): start a run with a signed call
- **Criteria:** WWS-05, WWS-06 without its third item, WWS-07. **Status:** done

## Task 3: feat(core): change a webhook to signed calls and back
- **Criteria:** WWS-03, WWS-04, and the third items of WWS-02 and WWS-06. **Status:** done
