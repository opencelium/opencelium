# Workflows: the signed calls of a webhook: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep a webhook with signed calls
- **Criteria:** WWS-01, WWS-02 without its third item. **Status:** done

## Task 2: feat(core): start a run with a signed call
- **Criteria:** WWS-05, WWS-06 without its third item, WWS-07. **Status:** done

## Task 3: feat(core): change a webhook to signed calls and back
- **Criteria:** WWS-03, WWS-04, and the third items of WWS-02 and WWS-06
- **Read:** plan: Interfaces and contracts (the endpoints, the signature key, the order of the writes, the call), Test strategy, Risks; architecture: decisions 40, 45, 46, 57
- **Function:** An OpenCelium user with `edit` changes the call form and the signature of a webhook, and gives it a new signature key. An accidental change needs 1 change back.
- **Tests:** `WebhookNewSignatureKeyIntegrationTest`, `WebhookSignedChangeIntegrationTest`, `WebhookSignedChangeRaceIntegrationTest`, `WebhookSignedLogIntegrationTest` (full application)
- **Hand test:**
  1. Give a `link-only` webhook a new signature key of your own, and then change it to `signed` with `signature`.
  2. Send a signed call.
  3. Change it to `link-only`, send the signed call again, and read the webhook.
  4. Change it back, ask for a new signature key, and send calls with the old one and the new one.
  5. The first call and the last call get 200. The other calls get 404, and `refused` shows `wrong-call-form`.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** in work
