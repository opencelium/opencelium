# Workflows settings: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

No setting has an effect on a run in this feature, because core cannot start a run. The hand tests use the endpoints of the workflows and the settings API.

## Task 1: feat(core): keep the settings of a workflow
- **Criteria:** WFS-01, WFS-02, WFS-06. **Status:** done

## Task 2: feat(core): show the applied settings of a workflow
- **Criteria:** WFS-07, WFS-08, WFS-09. **Status:** done

## Task 3: feat(core): refuse a workflow setting above an admin limit
- **Criteria:** WFS-03, WFS-04, WFS-05. **Status:** done
