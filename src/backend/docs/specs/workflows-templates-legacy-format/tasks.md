# Workflow templates: the legacy format: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

After each task, a part that only a later task converts has a stop script. Thus no task gives a workflow that sends an incorrect value.

## Task 1: feat(core): convert the steps of an old template file
- **Criteria:** WTL-01, WTL-02 without WTL-02.3, WTL-03 for a step without an equal part, WTL-05. **Status:** done

## Task 2: feat(core): convert the requests of an old template file
- **Criteria:** WTL-02.3, WTL-03 for a part that a save refuses, WTL-04, WTL-06. **Status:** done

## Task 3: feat(core): convert the references of an old template file
- **Criteria:** WTL-07. **Status:** done

## Task 4: feat(core): convert the field bindings of an old template file
- **Criteria:** WTL-02.4, WTL-07.3, WTL-08, WTL-09. **Status:** done
