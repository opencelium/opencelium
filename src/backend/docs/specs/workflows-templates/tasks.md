# Workflow templates: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): make a workflow template from a workflow
- **Criteria:** WFT-01, WFT-02. WFT-09 for the read
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the endpoints, the error codes, the invoker names, the draft, the content, the stored document), Test strategy (the names, the size, the requests of 1 user, the logs), Risks, decisions 1, 2, 3; architecture: 3.4, 6.7, decisions 16, 40, 41, 44, 48, 55, 61, 62, 83
- **Function:** An OpenCelium user makes a workflow template from a workflow and reads it, with a named place for each connector. The PR adds the row of the workflow templates to architecture section 3.4. It also corrects the rows of the invoker storage, the connector storage and the workflow storage, and the pointer in decision 44.
- **Tests:** `ConnectorPlacesTest`, `TemplateDraftRulesTest`, `StoredDraftTest`, `JsonSizeTest`, `InvokerItemsTest` (unit); `WorkflowTemplateMakeIntegrationTest`, `WorkflowTemplateViewIntegrationTest`, `WorkflowTemplateLogTest`, `OneWorkflowRequestForEachUserTest` (full application)
- **Hand test:**
  1. Make 2 connectors of 1 invoker, and a workflow that uses the 2 connectors.
  2. Send `POST /api/workflow-templates` with a place name for the second connector only.
  3. Read the workflow template with its key.
  4. Send the request of step 2 again.
  5. The read shows the 2 places with the invoker name and no connector key. Step 4 gives 409.
- **Size:** approximately 600 lines. A make needs the storage, the examination, the places and the invoker names together, so a split leaves a part without a caller.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): make a workflow from a workflow template
- **Criteria:** WFT-04, WFT-05
- **Read:** plan: Approach, Interfaces and contracts (the endpoints, the error codes, the content), Test strategy (the order of the refusals, the size, the logs), Risks, decision 2; architecture: 3.4, 6.1, decisions 48, 55, 61, 62, 65
- **Function:** The owner gives a connector for each place and gets a new workflow. An incorrect place gets its own error.
- **Tests:** `PlaceConnectorsTest` (unit); `WorkflowTemplateUseIntegrationTest`, `WorkflowTemplateUseRefusalIntegrationTest`, `WorkflowTemplateLogTest` (full application)
- **Hand test:**
  1. Make a workflow template from a workflow with 2 connectors and a run limit.
  2. Use it with a connector for 1 place only.
  3. Use it with a connector for each place and a new workflow name.
  4. Read the new workflow, and start a run of it.
  5. Step 2 names the empty place. The new workflow has the 2 connectors and no settings, and its run ends.
- **Size:** approximately 250 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): download a workflow template as a file
- **Criteria:** WFT-03. WFT-06 for the 2 downloads
- **Read:** plan: Modules and packages, Interfaces and contracts (the endpoints, the error codes, the content, the search for typed credentials), Test strategy (the order of the refusals, the file name, the logs), Risks; architecture: 3.4, 6.3, decisions 41, 55, 70
- **Function:** An OpenCelium user downloads a template file from a workflow template or directly from a workflow. A warning names each typed credential. The PR adds the file name rule to the row of the multipart configuration in architecture section 3.4.
- **Tests:** `TypedCredentialRulesTest`, `DownloadFileNamesTest`, `TemplateFileTest` (unit); `WorkflowTemplateDownloadIntegrationTest`, `WorkflowTemplateCredentialIntegrationTest`, `WorkflowTemplateLogTest` (full application)
- **Hand test:**
  1. Write a value into the header `X-Api-Key` of a node, and make a workflow template from the workflow.
  2. Download the file of the workflow template.
  3. Send a direct download of the workflow, first without `acceptWarnings` and then with it.
  4. Replace the value with a reference, and send the direct download without `acceptWarnings`.
  5. Step 1 gives a warning. Only the first request of step 3 gets 400. The files have no connector key.
- **Size:** approximately 350 lines
- **Depends on:** task 1
- **Status:** open

## Task 4: feat(core): upload a template file
- **Criteria:** WFT-06, WFT-07
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the endpoints, the error codes, the content, the settings), Test strategy (the size, the logs), Risks, decisions 2, 3; architecture: 3.4, 6.3, decisions 13, 55, 61
- **Function:** An OpenCelium user uploads a template file of another person or installation and gets an own workflow template. The response names all errors of an incorrect file.
- **Tests:** `TemplateFileTest`, `TemplateFileRulesTest`, `StoredDraftTest` (unit); `WorkflowTemplateUploadIntegrationTest`, `WorkflowTemplateUploadRefusalIntegrationTest`, `WorkflowTemplateLogTest` (full application)
- **Hand test:**
  1. Download a template file as OpenCelium user A.
  2. Upload it as OpenCelium user B, and use the new workflow template with a connector of B.
  3. Add a place without a node and a reference to an unknown node, and upload the file.
  4. Write the number 2 into `format`, and upload the file.
  5. Step 2 gives a workflow. Step 3 names the 2 errors. Step 4 gives `unknown-template-format`.
- **Size:** approximately 250 lines
- **Depends on:** tasks 2, 3
- **Status:** open

## Task 5: feat(core): list, change and delete workflow templates
- **Criteria:** WFT-08, WFT-09
- **Read:** plan: Interfaces and contracts (the endpoints, the error codes, the stored document, the move to a new owner), Test strategy (the tenants, the requests of 1 user, the senders, the global variables, the delete of more than 1); architecture: 3.4, 6.7, decisions 40, 41, 60, 67, 85
- **Function:** The owner and the tenant admin see the workflow templates in a list, change their name and description, and delete 1 or more of them. After the delete of an owner, the new owner has the workflow templates.
- **Tests:** `TemplateKeysTest` (unit); `WorkflowTemplateControllerTest` (slice); `WorkflowTemplateChangeIntegrationTest`, `WorkflowTemplateDeleteIntegrationTest`, `WorkflowTemplateListIntegrationTest`, `WorkflowTemplateMoveIntegrationTest`, `OneWorkflowRequestForEachUserTest`, `WorkflowTemplateLogTest` (full application)
- **Hand test:**
  1. Make 3 workflow templates, and read the list as their owner, another OpenCelium user and the tenant admin.
  2. Change the name of 1 with `If-Match`, and send the same request again.
  3. Delete the 2 others in 1 request, first with an unknown template key and then without it.
  4. Delete the owner, and give a new owner.
  5. Step 2 gives 200 and 412, step 3 gives 404 and 204. Only the new owner and the admin see the last one.
- **Size:** approximately 480 lines. The change, the 2 deletes and the list use the same access rule and the same repository, and plan.md names no seam between them.
- **Depends on:** task 1
- **Status:** open
