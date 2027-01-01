# Workflow templates: the share: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): share a workflow template
- **Criteria:** WTA-01, WTA-02, WTA-03
- **Read:** architecture: 3.4, 6.7, decisions 23, 40, 41, 55, 60, 67, 70
- **Function:** An OpenCelium user shares a workflow template, and the read and the list show the access level of the sender. The PR changes the access text, the read form, the list and the delete of more than 1 in the workflows-templates spec. It also changes the block "Workflow templates" of architecture section 3.4 and the open decision on the raw request node.
- **Tests:** WorkflowTemplateShareIntegrationTest (full application); WorkflowTemplateAccessControllerTest (slice); WorkflowTemplateDeleteIntegrationTest, WorkflowTemplateListIntegrationTest, WorkflowTemplateViewIntegrationTest and WorkflowTemplateMoveIntegrationTest (full application, more tests), all in `core.workflow.template`
- **Hand test:** 1. Share a workflow template with a second OpenCelium user at `view`. 2. Use it as that OpenCelium user; expect a new workflow. 3. Change its name as that OpenCelium user; expect 403. 4. Set `edit` and change the name again; expect 200. 5. Set `none` and read it as that OpenCelium user; expect 404.
- **Size:** approximately 280 lines
- **Depends on:** nothing
- **Status:** in work
