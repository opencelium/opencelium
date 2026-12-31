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
- **Criteria:** WFT-06, WFT-07. **Status:** done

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
- **Status:** in work
