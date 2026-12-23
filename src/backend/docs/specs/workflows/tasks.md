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
- **Criteria:** WFL-06 (item 3: the test of the change), WFL-07 (the test of `PUT`), WFL-09 (the test of `PUT`)
- **Read:** plan: Modules and packages, Interfaces and contracts, Risks; architecture: decisions 40, 41, 61, 62
- **Function:** The owner replaces a workflow with `PUT`. The check endpoint accepts a workflow key. Both compare the nodes with the stored workflow.
- **Tests:** NodeComparisonTest (unit, `core.workflow.rules`); WorkflowChangeIntegrationTest, WorkflowChangeRaceIntegrationTest (full application, `core.workflow.edit`)
- **Hand test:** 1. Read a workflow. Send it with a new name and its `ETag` to `PUT`; expect 200 and a new `ETag`. 2. Send it again with the old `ETag`; expect 412. Send it without `If-Match`; expect 428. 3. Remove the access of the owner to 1 connector. Change another node; expect 200 and a warning. 4. Change the node of that connector; expect 400.
- **Size:** approximately 400 lines
- **Depends on:** task 5
- **Status:** in work

## Task 8: feat(core): change parts of a workflow with a JSON Patch
- **Criteria:** WFL-07 (the test of `PATCH`), WFL-09 (the test of `PATCH`)
- **Read:** plan: decisions 4, 5, Interfaces and contracts, Risks; architecture: decisions 40, 43, 61
- **Function:** The owner changes 1 value, 1 node or the order of a workflow with a small request. A patch that fails changes nothing.
- **Tests:** JsonPointerTest, JsonPatchTest (unit, `core.workflow.edit`); WorkflowPatchIntegrationTest (full application, `core.workflow.edit`)
- **Hand test:** 1. Replace `/draft/nodes/getTickets_1/request/query/state` with `PATCH`; expect 200 and only this change in a read. 2. Send a correct operation and then a `test` with a wrong value; expect 409 and no change. 3. Send the operation `copy`; expect 400. 4. Send the header `Content-Type: application/json`; expect 415.
- **Size:** approximately 450 lines. The JSON Patch code has only this user, so a split leaves a class without a caller.
- **Depends on:** task 7
- **Status:** open
