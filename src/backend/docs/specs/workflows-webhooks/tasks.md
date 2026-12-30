# Workflows: the webhooks: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep a webhook of a workflow
- **Criteria:** WWH-01. **Status:** done

## Task 2: feat(core): start a run with a call of a webhook
- **Criteria:** WWH-04, WWH-05, WWH-06, WWH-07. **Status:** done

## Task 3: feat(core): give the data of a call to the nodes of a run
- **Criteria:** WWH-08, WWH-07 for the body limit. **Status:** done

## Task 4: feat(core): refuse a call without its expected parameters
- **Criteria:** WWH-09. **Status:** done

## Task 5: feat(core): change and delete webhooks
- **Criteria:** WWH-02, WWH-03. **Status:** done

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
- **Status:** in work
