# Icons: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): set, read and remove the icon of an opencelium user
- **Criteria:** ICO-02 (the size case only), ICO-03, ICO-04, ICO-09
- **Read:** plan: Approach, Modules and packages, decisions 2, 3, 4, 6, Interfaces and contracts, Risks; architecture: 3.4, 6.3, 6.9, decisions 15, 16, 19, 22, 23, 36, 41
- **Function:** An OpenCelium user sets, reads and removes the own icon at `/api/icons/users/me`, and each OpenCelium user of the tenant reads it. `GET /api/auth/me` gives the fingerprint, and the architecture document gets record 42 and the icons block.
- **Tests:** `IconImagesTest` (unit), `IconKindsTest` (unit), `UserIconAccessTest` (unit), `ResourceAccessTest` (unit, extended), `IconUploadIntegrationTest` (full application), `CurrentUserEndpointTest` (extended)
- **Hand test:** 1. Start core on a scratch MongoDB and log in as the admin. 2. Send a 2000 × 1000 PNG with `PUT /api/icons/users/me`. 3. `GET /api/icons/users/me` and `GET /api/auth/me`. 4. Send a GIF, then a 6 MB file. 5. Expected: a 256 × 128 PNG, the same fingerprint in both, then 415 and 413.
- **Size:** approximately 500 lines. Above 400 lines, because the plan names no seam inside the first slice: the endpoint, the storage and the clean copy have no caller without each other.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): turn, strip and subsample the image of an icon
- **Criteria:** ICO-02
- **Read:** plan: decisions 1, 5, Test strategy, Risks; architecture: 3.4
- **Function:** A phone photo shows upright in its icon, and the kept PNG holds no metadata of the upload. A large upload decodes at a reduced size, and core writes no file to a disk.
- **Tests:** `ExifOrientationTest` (unit), `IconImagesTest` (unit, extended), `IconUploadIntegrationTest` (full application, extended)
- **Hand test:** 1. Take a JPEG phone photo with an EXIF orientation of 6 and a GPS position. 2. Send it with `PUT /api/icons/users/me`. 3. Save the response of `GET /api/icons/users/me` to a file. 4. Run `exiftool` on the file and open it. 5. Expected: the photo shows upright, and `exiftool` shows no EXIF and no GPS data.
- **Size:** approximately 250 lines
- **Depends on:** 1
- **Status:** open

## Task 3: feat(core): set, read and remove the icon of an invoker
- **Criteria:** ICO-01, ICO-05, ICO-06, ICO-07, ICO-08
- **Read:** plan: Modules and packages, decision 2, Interfaces and contracts, Risks; architecture: 3.4, decisions 40, 41
- **Function:** An OpenCelium user with the access level of the spec sets, reads and removes the icon of an invoker at `/api/icons/invokers/{key}`. The invoker list and the invoker read show the fingerprint, and the delete of an invoker deletes its icon.
- **Tests:** `InvokerIconAccessTest` (unit), `InvokerIconIntegrationTest` (full application), `InvokerListIntegrationTest` (full application, extended), `InvokerReadIntegrationTest` (full application, extended)
- **Hand test:** 1. Upload an invoker and send a PNG with `PUT /api/icons/invokers/{key}`. 2. `GET /api/invokers` shows the fingerprint in `icon`. 3. Share the invoker at `view` with user B; B sends a PNG. 4. Delete the invoker and `GET /api/icons/invokers/{key}`. 5. Expected: B gets 403, and the last read gets 404.
- **Size:** approximately 300 lines
- **Depends on:** 1
- **Status:** open
