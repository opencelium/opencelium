# Workflows access: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Task 1 comes before the share. Thus no OpenCelium user gets a shared workflow before core examines each node.
Task 1 changes the same rules as the tasks of workflows-expressions. Do not do 2 of these tasks at the same time.

## Task 1: feat(core): check a workflow change by another OpenCelium user
- **Criteria:** WFA-03, WFA-04, WFA-05, WFA-06, WFA-08 (the change, the delete and the check). **Status:** done

## Task 2: feat(core): share a workflow with other OpenCelium users
- **Criteria:** WFA-01, WFA-02, WFA-03 and WFA-04 (the share), WFA-07, WFA-08 (the read and the access endpoints), WFA-09. **Status:** done
