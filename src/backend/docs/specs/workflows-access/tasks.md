# Workflows access: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Task 1 comes before the share. Thus no OpenCelium user gets a shared workflow before core examines each node.
Task 1 changes the same rules as the tasks of workflows-expressions. Do not do 2 of these tasks at the same time.

## Task 1: feat(core): check a workflow change by another OpenCelium user
- **Criteria:** WFA-03, WFA-04, WFA-05, WFA-06, WFA-08 (the change, the delete and the check). The share part of WFA-03 and WFA-04 is in task 2.
- **Read:** plan: Modules and packages, Interfaces and contracts, Risks, decisions 2, 4; architecture: 3.4 (access control, workflow storage), decisions 40, 56, 60, 62, 65, 67, 70
- **Function:** Core examines a change by an OpenCelium user who is not the owner with the strict rule. The change, the check and the delete need their own access level. The task changes the workflows spec, the global-variables spec and section 3.4.
- **Tests:** OtherSenderRulesTest (unit, `core.workflow.rules`); ResourceAccessTest (unit, `core.authz`); SharedWorkflowChangeIntegrationTest, WorkflowChangeRaceIntegrationTest (full application, `core.workflow.edit`); SharedWorkflowDeleteIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. As a member, save a workflow with 2 `operation` nodes and 2 connectors, then delete 1 connector. 2. As tenant admin A, change the `url` of the other node; expect 400 and `connector-not-usable`. 3. Change only `layout`; expect 200 and a warning. 4. Send the change of step 2 as the member; expect 200. 5. As tenant admin B, remove the role `ADMIN` of A. Repeat step 3 with the old session JWT; expect 403.
- **Size:** approximately 280 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): share a workflow with other OpenCelium users
- **Criteria:** WFA-01, WFA-02, WFA-03 and WFA-04 (the share), WFA-07, WFA-08 (the read and the access endpoints), WFA-09
- **Read:** plan: Modules and packages, Interfaces and contracts, decision 3; architecture: 3.4 (share, workflow storage, global variables), decisions 36, 41, 43, 65, 67, 70
- **Function:** An OpenCelium user shares a workflow through the 2 access endpoints. The read and the list show the shared workflow with the access level. Its key can go into a workflow limit. The task changes the workflows spec and section 3.4.
- **Tests:** WorkflowAccessControllerTest (slice), WorkflowShareIntegrationTest (full application, `core.workflow.access`); SharedWorkflowReadIntegrationTest, WorkflowLimitAccessIntegrationTest (full application), StoredDraftTest (unit, `core.workflow.store`); AccessEntriesStoredSenderIntegrationTest (full application, `core.authz`)
- **Hand test:** 1. As the owner, share a workflow with `view`; expect 200 and the ACL entry. 2. As the other OpenCelium user, list the workflows; expect the workflow with `access` as `view`. 3. Change it; expect 403. 4. Add its key to the workflow limit of an own global variable; expect 200. 5. Set `none` as the owner; expect 404 for a read by the other OpenCelium user.
- **Size:** approximately 420 lines. It is above the target, because the read, the list and the share give 1 function only together.
- **Depends on:** task 1
- **Status:** open
