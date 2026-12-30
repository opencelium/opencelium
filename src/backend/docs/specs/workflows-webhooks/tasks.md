# Workflows: the webhooks: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep a webhook of a workflow
- **Criteria:** WWH-01
- **Read:** plan: Modules and packages, Interfaces and contracts (the endpoints, the access key, the collections), Test strategy, Risks; architecture: 3.4, 6.3, 6.5, 6.9, decisions 15, 16, 20, 21, 41, 57, 83, 84
- **Function:** An OpenCelium user makes a webhook for a workflow, gets its access key 1 time, and reads the webhook. No call is possible before task 2, and `parameters` comes with task 4. The PR adds the webhooks to architecture sections 3.4 and 6.9.
- **Tests:** `WebhookFieldsTest`, `AccessKeyTest` (unit); `WebhookMakeIntegrationTest`, `WebhookAccessIntegrationTest`, `WebhookTenantsIntegrationTest`, `BuildRulesTest` (full application and build rule)
- **Hand test:**
  1. Make a webhook for a workflow, and read it.
  2. Read it as an OpenCelium user with `view`, and then without access.
  3. Make a webhook as the OpenCelium user with `view`.
  4. Search the collection `webhooks` for the access key with `mongosh`.
  5. Only the first response shows the access key. The other requests give 200, 404, 403 and no document.
- **Size:** approximately 550 lines. The stored webhook has no caller without the 2 endpoints.
- **Depends on:** task 8 of the workflows-schedules feature, and the refactoring PR that moves the shared rules into `trigger.shared`
- **Status:** in work

## Task 2: feat(core): start a run with a call of a webhook
- **Criteria:** WWH-04, WWH-05, WWH-06, WWH-07. The tests of `refused` are in task 6, and the test of the body limit is in task 3.
- **Read:** plan: Approach, Interfaces and contracts, Test strategy, Risks, decisions 1, 2, 4; engine document: 2; workflows-run-limits spec; architecture: 3.4, 6.7, 6.9, decisions 15, 18, 19, 43, 70, 82, 84
- **Function:** A system starts a run with the link and the key, or with the link only. The run record names the webhook, and no log line has the access key. The nodes get no data of the call before task 3.
- **Tests:** `WebhookCallIntegrationTest`, `WebhookCallMethodsTest`, `WebhookCallLogTest`, `WebhookCallRefusalIntegrationTest`, `WebhookCloudTest`, `OpenEndpointsTest`, `OpenEndpointMultipartTest`, `FeatureBoundariesTest` (full application and build rule); `RunTurnTest` (unit)
- **Hand test:**
  1. Make a webhook, send a call with its access key, and read the run record.
  2. Send the call with an incorrect access key, and then with `PUT`.
  3. Make a webhook with `link-only`, and open its link in a browser.
  4. Set the second start of the workflow to `skip`, and send 2 calls together.
  5. The calls give 200, 404, 405, 200, and then 200 with 409. No log line has an access key.
- **Size:** approximately 650 lines. An open endpoint without a start has no visible result.
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): give the data of a call to the nodes of a run
- **Criteria:** WWH-08, WWH-07 for the body limit
- **Read:** plan: Interfaces and contracts (the published types, the life of the start data, the collections, the settings), Test strategy, Risks, decisions 1, 3; engine document: 2; workflows-run-start and execution-data specs; architecture: 6.4, 6.5, 6.9, decisions 14, 21, 33, 69, 73, 78, 83
- **Function:** A node reads the query, the headers and the body of the call. The settings API changes the body limit. The PR corrects decisions 14 and 33, architecture sections 6.4, 6.5 and 6.9, and the engine document.
- **Tests:** `StartDataCipherTest`, `JobMessageFormTest`, `RunExecutionTest` (unit); `StartDataIntegrationTest`, `StartDataLifeIntegrationTest`, `StartDataRestartTest`, `WebhookBodyIntegrationTest`, `FeatureBoundariesTest` (full application and build rule)
- **Hand test:**
  1. Make a workflow whose request sends `{#webhook.body.$.ticket.id}` to a test server.
  2. Send a call with a JSON body, and read the request at the test server.
  3. Set `runs.max-parallel` to 1, start a long run, send a call, and read `run_start_data` with `mongosh`.
  4. Send a body of 2 MB.
  5. The server gets the ticket ID. The document is not readable, and it is absent after the turn. The last call gives 413.
- **Size:** approximately 650 lines. A copy that no node reads has no visible result, so the storage and the job message stay together.
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(core): refuse a call without its expected parameters
- **Criteria:** WWH-09
- **Read:** plan: Interfaces and contracts (the check of the expected parameters), Test strategy, Risks; execution-data spec; architecture: 6.9, decisions 19, 37, 43, 69
- **Function:** An OpenCelium user gives a webhook its expected parameters. An incorrect call gets a response that names each incorrect parameter, and starts no run.
- **Tests:** `ParameterFieldsTest`, `ParameterCheckTest` (unit); `WebhookParametersIntegrationTest`, `WebhookParameterLimitsIntegrationTest` (full application)
- **Hand test:**
  1. Make a webhook that must have the number `$.ticket.id` in its body.
  2. Send a call with the number, then without it, and then with a text.
  3. Send a call with the number and 1 more field.
  4. The first and the last call give 200. The other calls give 400, and `errors` names `body.$.ticket.id`.
- **Size:** approximately 350 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): change and delete webhooks
- **Criteria:** WWH-02, WWH-03
- **Read:** plan: Interfaces and contracts (the endpoints, the published types, the collections), Test strategy, Risks; workflows-schedules spec; architecture: decisions 19, 23, 36, 40, 57, 60, 84
- **Function:** An OpenCelium user with `edit` changes a webhook, switches it, gives it a new access key, and deletes it. A move of the workflow switches its webhooks off, and a delete of the workflow deletes them.
- **Tests:** `WebhookChangeIntegrationTest`, `WebhookNewAccessKeyIntegrationTest`, `WebhookDeleteIntegrationTest`, `WebhookOwnerMoveIntegrationTest`, `WebhookWorkflowDeleteIntegrationTest`, `WebhookLogIntegrationTest` (full application)
- **Hand test:**
  1. Change `callForm` 2 times, and send a call after each change with the same access key.
  2. Ask for a new access key, and send a call with the old one and with the new one.
  3. Delete the owner of the workflow as the admin, and send a call.
  4. Switch the webhook on, send a call, and then delete the workflow.
  5. The old access key and the call after the move give 404. The other calls give 200. The webhook is absent at the end.
- **Size:** approximately 450 lines. The change and the delete share the examination of the access and the application log line.
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(core): list the webhooks with their last run
- **Criteria:** WWH-04, WWH-06 and WWH-07 for `refused`, WWH-01 for the list
- **Read:** plan: Interfaces and contracts (the endpoints, the published types, the collections), Test strategy; workflows-schedules spec; architecture: decisions 15, 41, 56, 75, 82
- **Function:** The list gives the webhooks of each workflow that the OpenCelium user can see, or of 1 workflow. A read and the list show the last run, and the count of the refused calls with the last reason.
- **Tests:** `WebhookListIntegrationTest`, `WebhookListAllIntegrationTest`, `WebhookLastRunIntegrationTest`, `WebhookRefusedIntegrationTest` (full application)
- **Hand test:**
  1. Make 2 webhooks for a workflow and 1 for another workflow.
  2. Send a call to the first webhook, and then a call without its expected parameter.
  3. Switch the webhook off, and send 1 call with the correct access key and 1 with an incorrect one.
  4. Read the list as an OpenCelium user with `view` on the first workflow, and with `all=true` as the admin.
  5. The lists have 2 and 3 webhooks. The first webhook shows its last run and 2 refused calls.
- **Size:** approximately 350 lines
- **Depends on:** task 5
- **Status:** open
