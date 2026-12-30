# Workflows: the signed calls of a webhook: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep a webhook with signed calls
- **Criteria:** WWS-01, WWS-02 without its third item. **Status:** done

## Task 2: feat(core): start a run with a signed call
- **Criteria:** WWS-05, WWS-06 without its third item, WWS-07
- **Read:** plan: Modules and packages, decision 1, Interfaces and contracts (the endpoints, the published types, the call), Test strategy, Risks; architecture: 3.4, 6.9, decisions 21, 34, 84
- **Function:** A call with a correct signature starts a run, and each other call gets the response of an unknown webhook. The nodes read the data of the call without its signature. The PR also corrects decisions 21 and 34, architecture 6.9 and CONTRIBUTING section 8.
- **Tests:** `CallSignaturesTest`, `StartDataReaderTest` (unit), `WebhookSignedCallIntegrationTest`, `WebhookSignedRefusalIntegrationTest`, `WebhookSignedDataIntegrationTest`, `WebhookSignedCloudTest` (full application), `FeatureBoundariesTest` with the new group
- **Hand test:**
  1. Make a `signed` webhook with the 3 fields of GitHub and your own `signatureKey`.
  2. Calculate the signature of a body with `openssl dgst -sha256 -hmac`, and send the call.
  3. Send the same signature with another body, and then a call without the header.
  4. Send a call to a webhook with the 3 fields of Shopify and a `base64` signature.
  5. The first and the last call get 200 with a run, and the other 2 calls get 404.
- **Size:** approximately 300 lines
- **Depends on:** task 1
- **Status:** in work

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
- **Status:** open
