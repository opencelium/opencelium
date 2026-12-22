# Workflows: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): check the nodes of a workflow without a save
- **Criteria:** WFL-02 (the test of the check endpoint; the save is in task 3)
- **Read:** plan: Modules and packages, decisions 1, 5, Interfaces and contracts, Risks; architecture: 3.2, 6.1, decisions 19, 23, 43, 61, 62
- **Function:** The check endpoint examines the fields of each node and the limits of a draft. It names each error of 1 request, and core keeps nothing.
- **Tests:** WorkflowBodyTest (unit, `core.workflow.shared`); NodeRulesTest (unit, `core.workflow.rules`); WorkflowCheckIntegrationTest (full application, `core.workflow.check`)
- **Hand test:** 1. Log in and keep the session JWT. 2. Send the example of the spec to `POST /api/workflows/check`; expect no error. 3. Remove `url` from a node and add an unknown field to another node; send it again. 4. Expect 200 with 2 errors, each with its alias and its path. 5. Write 1 alias 2 times in `nodes`; expect 400.
- **Size:** approximately 900 lines; above 700 lines, the reviewer decides. The model, the JSON reader, the errors and the rules have no use without the check endpoint.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): check the order of a workflow
- **Criteria:** WFL-04
- **Read:** plan: decision 1, Interfaces and contracts (the codes of the check); architecture: 6.1, decision 61
- **Function:** The check endpoint compares `order` with the nodes and their types. It also gives a warning for an IF, a LOOP or a branch of a Parallel without a node.
- **Tests:** OrderRulesTest (unit, `core.workflow.rules`); WorkflowCheckIntegrationTest (full application, `core.workflow.check`)
- **Hand test:** 1. Send the example of the spec without the entry of `request_1` in `order`; expect an error for `request_1`. 2. Write `loop_1` 2 times in `order`; expect an error. 3. Rename `body` of `loop_1` to `then`; expect an error. 4. Send the example with 1 more LOOP and an empty `body`; expect no error and a warning for this LOOP.
- **Size:** approximately 250 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): make and read a workflow
- **Criteria:** WFL-01, WFL-02 (the test of the save), WFL-03, WFL-09 (the test of the read)
- **Read:** plan: Modules and packages, decision 3, Interfaces and contracts, Risks, Definition of done; architecture: 3.4, 6.3, decisions 15, 16, 40, 41, 55, 56, 61, 62
- **Function:** An OpenCelium user makes a workflow and reads it again with each key and each value. A refused save keeps nothing.
- **Tests:** StoredDraftTest (unit, `core.workflow.store`); WorkflowMakeIntegrationTest, WorkflowReadIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. Send the example of the spec to `POST /api/workflows`; expect 201 and a workflow key. 2. Read it; expect the same nodes, order and layout. 3. Send the same name again; expect 409. 4. Make a workflow with the body keys `a.b`, `$set` and `_class`; expect the same keys in a read. 5. Read the first workflow as another OpenCelium user; expect 404.
- **Size:** approximately 800 lines; above 700 lines, the reviewer decides. The document, its stored form, the index and the errors have no use without the 2 endpoints.
- **Depends on:** task 2; task 4 of users-delete, for the response to a deleted sender
- **Status:** open

## Task 4: feat(core): check the references of a workflow
- **Criteria:** WFL-05
- **Read:** plan: Modules and packages, decision 1, Interfaces and contracts, Risks, Definition of done; architecture: 3.3, decisions 37, 38, 61
- **Function:** The check endpoint and each save examine where a reference points, and which node or round its reader can read.
- **Tests:** WorkflowReferenceTest, ReaderRuleTest (unit, `execution.reference`); ReferenceRulesTest (unit, `core.workflow.rules`); WorkflowCheckIntegrationTest (full application, `core.workflow.check`)
- **Hand test:** 1. Send the example of the spec to the check endpoint; expect no error. 2. Change `getTickets_1` in `items` to `getTicket_9`; expect an error for `loop_1`. 3. Refer to `createCI_1` in `getTickets_1`; expect an error. 4. Refer to `{#loop_1.item.$.id}` in a node after the LOOP; expect an error. 5. Make this workflow; expect 400.
- **Size:** approximately 550 lines. The reader and its rule in `execution` have only this user, so a split leaves a class without a caller.
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): check the connector and the credentials of a node
- **Criteria:** WFL-06 (item 3: the test of the read; the test of the change is in task 7)
- **Read:** plan: Modules and packages, Interfaces and contracts (the published operation), Risks, Definition of done; architecture: 3.4, decisions 36, 41, 48, 62
- **Function:** A save refuses a node with a connector that the sender cannot use, a clear-text credential and an incorrect request URL. The read gives a warning for such a connector.
- **Tests:** RequestRulesTest (unit, `core.workflow.rules`); UsableConnectorsIntegrationTest (full application, `core.connector.nodes`); WorkflowConnectorIntegrationTest (full application, `core.workflow.store`); FeatureBoundariesTest (unit, `core`)
- **Hand test:** 1. Give OpenCelium user B `view` on a connector. As B, make a workflow with it; expect 400. 2. Give B `execute`; expect 201. 3. Set the header `Authorization` to `Bearer abc`; expect an error. Set it to `{token}`; expect no error. 4. Remove the ACL entry of B. As B, read the workflow; expect a warning.
- **Size:** approximately 400 lines
- **Depends on:** task 3
- **Status:** open

## Task 6: feat(core): list, delete and move workflows
- **Criteria:** WFL-08, WFL-09 (the test of the list, the delete and the new owner)
- **Read:** plan: decision 6, Interfaces and contracts, Definition of done; architecture: 3.4, decisions 41, 60
- **Function:** The list shows the workflows of the sender, and the owner can delete a workflow. After the delete of an OpenCelium user, the new owner has the workflows.
- **Tests:** WorkflowListIntegrationTest, WorkflowDeleteIntegrationTest, WorkflowMoveIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. Make 2 workflows as OpenCelium user B; expect both in the list of B. 2. As the tenant admin, read the list with `all=true`; expect both with their owner. 3. Delete 1 workflow as B; expect 204, then 404 in a read. 4. As the admin, delete B with a new owner; expect the other workflow in the list of the new owner.
- **Size:** approximately 350 lines
- **Depends on:** task 3; the refactoring PR of plan decision 6
- **Status:** open

## Task 7: feat(core): change a full workflow
- **Criteria:** WFL-06 (item 3: the test of the change), WFL-07 (the test of `PUT`), WFL-09 (the test of `PUT`)
- **Read:** plan: Modules and packages, Interfaces and contracts, Risks; architecture: decisions 40, 41, 61, 62
- **Function:** The owner replaces a workflow with `PUT`. The check endpoint accepts a workflow key. Both compare the nodes with the stored workflow.
- **Tests:** NodeComparisonTest (unit, `core.workflow.rules`); WorkflowChangeIntegrationTest, WorkflowChangeRaceIntegrationTest (full application, `core.workflow.edit`)
- **Hand test:** 1. Read a workflow. Send it with a new name and its `ETag` to `PUT`; expect 200 and a new `ETag`. 2. Send it again with the old `ETag`; expect 412. Send it without `If-Match`; expect 428. 3. Remove the access of the owner to 1 connector. Change another node; expect 200 and a warning. 4. Change the node of that connector; expect 400.
- **Size:** approximately 400 lines
- **Depends on:** task 5
- **Status:** open

## Task 8: feat(core): change parts of a workflow with a JSON Patch
- **Criteria:** WFL-07 (the test of `PATCH`), WFL-09 (the test of `PATCH`)
- **Read:** plan: decisions 4, 5, Interfaces and contracts, Risks; architecture: decisions 40, 43, 61
- **Function:** The owner changes 1 value, 1 node or the order of a workflow with a small request. A patch that fails changes nothing.
- **Tests:** JsonPointerTest, JsonPatchTest (unit, `core.workflow.edit`); WorkflowPatchIntegrationTest (full application, `core.workflow.edit`)
- **Hand test:** 1. Replace `/draft/nodes/getTickets_1/request/query/state` with `PATCH`; expect 200 and only this change in a read. 2. Send a correct operation and then a `test` with a wrong value; expect 409 and no change. 3. Send the operation `copy`; expect 400. 4. Send the header `Content-Type: application/json`; expect 415.
- **Size:** approximately 450 lines. The JSON Patch code has only this user, so a split leaves a class without a caller.
- **Depends on:** task 7
- **Status:** open
