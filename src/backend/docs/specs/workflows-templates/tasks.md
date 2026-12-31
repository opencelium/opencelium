# Workflow templates: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): make a workflow template from a workflow
- **Criteria:** WFT-01, WFT-02, WFT-09 for the read. **Status:** done

## Task 2: feat(core): make a workflow from a workflow template
- **Criteria:** WFT-04, WFT-05. **Status:** done

## Task 3: feat(core): download a workflow template as a file
- **Criteria:** WFT-03, WFT-06 for the 2 downloads. **Status:** done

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
- **Status:** in work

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
