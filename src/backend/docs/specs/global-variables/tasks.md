# Global variables: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Tasks 1 to 5 use no part of the workflow feature. Tasks 6 to 8 also change `core.workflow`.
A body field that a later task adds is an unknown field until that task, and it gets 400.

## Task 1: feat(core): make and read a global variable
- **Criteria:** GLV-01
- **Read:** plan: Modules and packages, decision 3, Interfaces and contracts; architecture: 3.4, 6.3, 6.7, decisions 40, 41, 55, 63
- **Function:** An OpenCelium user makes a global variable with a name, a value and a description, and reads it again. Another OpenCelium user gets 404.
- **Tests:** GlobalVariableMakeTest, GlobalVariableReadTest (full application, `core.variables.store`); FieldRulesTest, BodyReaderTest (unit, `core.variables.shared`); StoredJsonTest (unit, `core.tenant.json`)
- **Hand test:** 1. Send the make with the name `defaultTeam` and the value `Support`; expect 201. 2. Read it; expect the value and the header `ETag`. 3. Read it as another OpenCelium user; expect 404. 4. As that OpenCelium user, send the make with the name `DEFAULTTEAM`; expect 409.
- **Size:** approximately 900 lines; above 700 lines, the reviewer decides. The document, the index, the stored form of a JSON value, the errors and the API descriptions have no use without the 2 endpoints.
- **Depends on:** task 4 of users-delete, for the deleted sender only. If `core.workflow.store` has the stored form already, a refactoring PR first moves it to `core.tenant.json`.
- **Status:** in work

## Task 2: feat(core): list and delete global variables
- **Criteria:** GLV-08 (the list, with the access level of the owner and of the tenant admin; task 5 tests the ACL entries)
- **Read:** plan: Modules and packages, Interfaces and contracts; architecture: 3.4, 6.7, decisions 40, 41, 63
- **Function:** An OpenCelium user lists its global variables and deletes one. The tenant admin lists each global variable of the tenant with `all=true`.
- **Tests:** GlobalVariableListTest (full application, `core.variables.store`); GlobalVariableDeleteTest (full application, `core.variables.edit`)
- **Hand test:** 1. Make 3 global variables, 1 of them with a value of 2 KB. 2. Send the list; expect the order of the names and no large value. 3. Delete 1 global variable; expect 204. 4. Read it; expect 404. 5. As the tenant admin, send `all=true`; expect the 2 others.
- **Size:** approximately 350 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): change a global variable
- **Criteria:** GLV-03
- **Read:** plan: Interfaces and contracts; architecture: 3.4, decisions 23, 40, 63
- **Function:** The owner changes 1 field or more of a global variable with the revision number of its last read. The other fields stay the same.
- **Tests:** GlobalVariableChangeTest (full application, `core.variables.edit`); ChangeBodyTest (unit, `core.variables.edit`)
- **Hand test:** 1. Read a global variable and keep its `ETag`. 2. Send a new `value` with that `If-Match`; expect 200. 3. Send it again with the old `ETag`; expect 412. 4. Send it without `If-Match`; expect 428. 5. Read it; expect the new value and the old description.
- **Size:** approximately 450 lines
- **Depends on:** task 1
- **Status:** open

## Task 4: feat(core): keep a secret global variable in the secret storage
- **Criteria:** GLV-02
- **Read:** plan: Interfaces and contracts; architecture: 6.4, 6.5, decisions 13, 33, 45, 46, 64
- **Function:** A global variable with `secret` and `addresses` keeps its value in the secret storage. Each response shows `****`.
- **Tests:** SecretGlobalVariableTest (full application, `core.variables.store`); SecretChangeTest (full application, `core.variables.edit`); AddressRulesTest (unit, `core.variables.shared`)
- **Hand test:** 1. Make a secret global variable with 1 address; expect `****` in the response. 2. Look in `global_variables`; expect no value. 3. Add an address without `value`; expect 400. 4. Send the address with `value`; expect 200. 5. Search the application log for the 2 values; expect no result.
- **Size:** approximately 450 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): share a global variable and move it to a new owner
- **Criteria:** GLV-08 (items 1 to 3; task 6 tests the save of a workflow), GLV-09
- **Read:** plan: Modules and packages, Interfaces and contracts; architecture: 3.4, 6.7, decisions 41, 48, 60, 63
- **Function:** The owner gives an access level to another OpenCelium user or to each OpenCelium user of the tenant. The delete of an OpenCelium user gives its global variables to the new owner.
- **Tests:** GlobalVariableAccessTest, GlobalVariableShareRaceTest (full application, `core.variables.access`); GlobalVariableMoveTest (full application, `core.variables.store`)
- **Hand test:** 1. As A, share a global variable with B and the level `execute`. 2. As B, send the list; expect `execute` in `access`. 3. As B, send a change; expect 403. 4. As the tenant admin, delete A with C as the new owner. 5. As C, read the global variable; expect 200 and the same value.
- **Size:** approximately 400 lines
- **Depends on:** tasks 2, 3
- **Status:** open

## Task 6: feat(core): check the global variables at the save of a workflow
- **Criteria:** GLV-05, GLV-08 (the save with `execute`)
- **Read:** plan: decisions 1, 4, Interfaces and contracts, Risks; architecture: 3.4, decisions 36, 39, 61, 62, 65
- **Function:** Core refuses a workflow with an unknown global variable, and it gives a warning for a path that finds nothing. Until task 8, each reference to a secret global variable gets an error. The workflows spec gets the term "global variable".
- **Tests:** GlobalVariableFactsTest (full application, `core.variables.facts`); GlobalVariableRulesTest (unit, `core.workflow.rules`); WorkflowGlobalVariableTest (full application, `core.workflow`); FeatureBoundariesTest (unit, `core`)
- **Hand test:** 1. Make the global variable `limit` with the value `{"max": 5}`. 2. Save a workflow with `{#global.limit.$.max}`; expect 201 and no warning. 3. Save it with `{#global.limit.$.min}`; expect a warning. 4. Save it with `{#global.unknown}`; expect 400. 5. As another OpenCelium user, save the first workflow; expect the same error as in step 4.
- **Size:** approximately 450 lines
- **Depends on:** tasks 4, 5; tasks 4 and 7 of workflows
- **Status:** open

## Task 7: feat(core): refuse a change that breaks a workflow
- **Criteria:** GLV-04, GLV-06
- **Read:** plan: decisions 1, 2, Interfaces and contracts, Risks; architecture: 3.4, decisions 23, 36, 47, 61, 63, 65
- **Function:** Core refuses the delete, a new name and a new workflow limit of a global variable when a workflow then has an incorrect reference. The field `workflows` limits a global variable to some workflows. Each save of a workflow writes the names of its global variables, so an older workflow needs 1 new save.
- **Tests:** GlobalVariableInUseTest, WorkflowLimitTest (full application, `core.variables.edit`); WorkflowUseTest (full application, `core.workflow.store`); GlobalVariableRulesTest (unit, `core.workflow.rules`)
- **Hand test:** 1. Save workflow W with `{#global.limit}`. 2. Delete `limit`; expect 409 with W in the response. 3. Set `workflows` to the workflow key of W; expect 200. 4. Save another workflow with `{#global.limit}`; expect 400. 5. Delete W, then delete `limit`; expect 204 each time.
- **Size:** approximately 500 lines
- **Depends on:** task 6; task 6 of workflows, for the delete of a workflow
- **Status:** open

## Task 8: feat(core): use a secret global variable in the header of a request node
- **Criteria:** GLV-07
- **Read:** plan: Interfaces and contracts; architecture: 3.3, 3.4, decisions 50, 62, 64, 65
- **Function:** A `request` node can have a secret global variable in a header when its address is an address of that global variable. Core refuses each other place, and each reference that reads that header. The workflows spec gets the answer to its open question 1.
- **Tests:** RequestNodeAddressTest (unit, `execution.request`); SecretPlaceRulesTest (unit, `core.workflow.rules`); WorkflowSecretTest (full application, `core.workflow`)
- **Hand test:** 1. Make the secret `chatToken` with the address `https://chat.example.com`. 2. Save a `request` node to that address with `Bearer {#global.chatToken}` in `Authorization`; expect 201. 3. Change the host of the node; expect 400. 4. Move the reference to the body; expect 400. 5. Read that header with `rq` in a later node; expect 400.
- **Size:** approximately 400 lines
- **Depends on:** tasks 4, 6; task 5 of workflows
- **Status:** open
