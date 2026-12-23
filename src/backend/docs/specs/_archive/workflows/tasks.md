# Workflows: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): check the nodes of a workflow without a save
- **Criteria:** WFL-02. **Status:** done

## Task 2: feat(core): check the order of a workflow
- **Criteria:** WFL-04. **Status:** done

## Task 3: feat(core): make and read a workflow
- **Criteria:** WFL-01, WFL-02 (the test of the save), WFL-03, WFL-09 (the test of the read). **Status:** done

## Task 4: feat(core): check the references of a workflow
- **Criteria:** WFL-05. **Status:** done

## Task 5: feat(core): check the connector and the credentials of a node
- **Criteria:** WFL-06 (item 3: the test of the read). **Status:** done

## Task 6: feat(core): list, delete and move workflows
- **Criteria:** WFL-08, WFL-09 (the test of the list, the delete and the new owner). **Status:** done

## Task 7: feat(core): change a full workflow
- **Criteria:** WFL-06 (item 3: the test of the change), WFL-07 (the test of `PUT`), WFL-09 (the test of `PUT`). **Status:** done

## Task 8: feat(core): change parts of a workflow with a JSON Patch
- **Criteria:** WFL-07 (the test of `PATCH`), WFL-09 (the test of `PATCH`). **Status:** done
