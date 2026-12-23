# Global variables: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Tasks 1 to 5 use no part of the workflow feature. Tasks 6 to 8 also change `core.workflow`.
A body field that a later task adds is an unknown field until that task, and it gets 400.

## Task 1: feat(core): make and read a global variable
- **Criteria:** GLV-01. **Status:** done

## Task 2: feat(core): list and delete global variables
- **Criteria:** GLV-08 (the list). **Status:** done

## Task 3: feat(core): change a global variable
- **Criteria:** GLV-03. **Status:** done

## Task 4: feat(core): keep a secret global variable in the secret storage
- **Criteria:** GLV-02. **Status:** done

## Task 5: feat(core): share a global variable and move it to a new owner
- **Criteria:** GLV-08 (items 1 to 3), GLV-09. **Status:** done

## Task 6: feat(core): check the global variables at the save of a workflow
- **Criteria:** GLV-05, GLV-08 (the save with `execute`). **Status:** done

## Task 7: feat(core): refuse a change that breaks a workflow
- **Criteria:** GLV-04, GLV-06. **Status:** done

## Task 8: feat(core): use a secret global variable in the header of a request node
- **Criteria:** GLV-07. **Status:** done
