# Workflow templates: the legacy logic: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

After each task, a part that only a later task converts has a stop script. Thus no task gives a workflow that sends an incorrect value. Each task also changes the sample files and the expected files of its parts.

## Task 1: feat(core): convert the conditions of an old template file
- **Criteria:** WTG-01, WTG-02, WTG-03. **Status:** done

## Task 2: feat(core): convert the scripts of an old template file
- **Criteria:** WTG-06, WTG-07, WTG-08.1. **Status:** done

## Task 3: feat(core): convert the other loops of an old template file
- **Criteria:** WTG-04, WTG-05, WTG-08. **Status:** done
