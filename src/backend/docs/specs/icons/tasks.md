# Icons: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): set, read and remove the icon of an opencelium user
- **Criteria:** ICO-02 (the size case only), ICO-03, ICO-04, ICO-09. **Status:** done

## Task 2: feat(core): turn, strip and subsample the image of an icon
- **Criteria:** ICO-02. **Status:** done

## Task 2a: feat(core): limit the parallel decodes of icon uploads
- **Criteria:** ICO-04 (the wait case)
- **Read:** plan: decision 5, Interfaces and contracts (the error codes), Risks
- **Function:** Many parallel icon uploads cannot use all the memory of core. Core decodes only a limited number of uploads at the same time, and an upload that waits too long gets 503 `icons-busy`; the old icon stays.
- **Tests:** `IconImagesTest` (unit, extended), `IconUploadIntegrationTest` (full application, extended)
- **Hand test:** 1. Make a progressive JPEG of 4096 × 4096 pixels with 30 scans. 2. Send it 20 times at the same time with `PUT /api/icons/users/me`. 3. Expected: some responses are 200, the others 503 `icons-busy`, and core grows by less than 300 MB of memory.
- **Size:** approximately 80 lines
- **Depends on:** 2
- **Status:** in work

## Task 3: feat(core): set, read and remove the icon of an invoker
- **Criteria:** ICO-01, ICO-05, ICO-06, ICO-07, ICO-08
- **Read:** plan: Modules and packages, decision 2, Interfaces and contracts, Risks; architecture: 3.4, decisions 40, 41
- **Function:** An OpenCelium user with the access level of the spec sets, reads and removes the icon of an invoker at `/api/icons/invokers/{key}`. The invoker list and the invoker read show the fingerprint, and the delete of an invoker deletes its icon.
- **Tests:** `InvokerIconAccessTest` (unit), `InvokerIconIntegrationTest` (full application), `InvokerListIntegrationTest` (full application, extended), `InvokerReadIntegrationTest` (full application, extended)
- **Hand test:** 1. Upload an invoker and send a PNG with `PUT /api/icons/invokers/{key}`. 2. `GET /api/invokers` shows the fingerprint in `icon`. 3. Share the invoker at `view` with user B; B sends a PNG. 4. Delete the invoker and `GET /api/icons/invokers/{key}`. 5. Expected: B gets 403, and the last read gets 404.
- **Size:** approximately 300 lines
- **Depends on:** 1
- **Status:** open
