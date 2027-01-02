# Workflow templates: the repair of an old template file: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Each task also changes the expected sample files of its parts.

## Task 1: feat(core): name each part of an old template file to repair
- **Criteria:** WLR-01, WLR-02, WLR-08. **Status:** done

## Task 2: feat(core): start no run before the repair of each part
- **Criteria:** WLR-06, WLR-07. The test of WLR-06.2 is in the feature workflows-test-run. **Status:** done

## Task 3: feat(core): give each part to repair its exact cause
- **Criteria:** WLR-03. **Status:** done

## Task 4: feat(core): name the nodes and the missing fields in a stop script
- **Criteria:** WLR-04, WLR-05. **Status:** done
