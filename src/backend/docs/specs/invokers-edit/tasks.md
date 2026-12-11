# Invokers edit: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): delete 1 invoker or a list of invokers
- **Criteria:** IVE-08, IVE-09 (the delete; the test of a change is in tasks 3 and 4)
- **Read:** plan: Modules and packages, Interfaces and contracts; architecture: 3.4, decisions 7, 15, 16, 19, 23
- **Function:** An owner deletes 1 invoker or a list of invokers through the REST API, and a deleted invoker is gone from the list and the read. The PR adds the delete to the block "Invoker storage" of the architecture document.
- **Tests:** `edit.DeleteRequestTest` (unit), `edit.InvokerDeleteIntegrationTest` (full application)
- **Hand test:**
  1. Log in as the admin and upload 3 invoker files.
  2. Send `DELETE /api/invokers/{key}` with the first invoker key: 204.
  3. Send `GET /api/invokers/{key}` with that invoker key: 404.
  4. Send `POST /api/invokers/delete` with the 2 other invoker keys and 1 unknown invoker key: 404 names it.
  5. Send the same delete without the unknown invoker key: 204, and the list is empty.
- **Size:** approximately 180 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): give the revision number of an invoker in the etag header
- **Criteria:** IVE-04 (the read and sub-item 1; the test of sub-item 2 is in task 3)
- **Read:** plan: Interfaces and contracts, decision 3; architecture: section 7, decisions 19, 37
- **Function:** The read of an invoker gives its revision number in the header `ETag`, and a replace through the upload changes it. The PR adds the record of plan decisions 3 and 5 to section 7, and the technical name "strong `ETag`" to the writing guide.
- **Tests:** `store.InvokerRevisionIntegrationTest` (full application)
- **Hand test:**
  1. Log in as the admin and upload 1 invoker file.
  2. Send `GET /api/invokers/{key}` with `curl -i`: the header `ETag` is `"1"`.
  3. Upload the same file again with `replace=true`.
  4. Read the invoker again: the header `ETag` is `"2"`.
- **Size:** approximately 40 lines
- **Depends on:** nothing
- **Status:** open

## Task 3: feat(core): change the full invoker with the if-match header
- **Criteria:** IVE-01, IVE-04 (sub-item 2), IVE-05, IVE-06, IVE-07, IVE-09 (the change of the full invoker)
- **Read:** plan: Approach, Modules and packages, decisions 1, 2, 5, Interfaces and contracts, Risks; architecture: 3.4, decisions 19, 23, 24, 37
- **Function:** An owner sends the JSON form of a read back with changes, and the response gives the changed invoker and the next revision number. An old revision number, no header `If-Match`, a check error, a name in use and a large body get their error responses.
- **Tests:** `json.InvokerJsonReaderTest` (unit), `json.JsonPathsTest` (unit), `edit.IfMatchTest` (unit), `edit.InvokerChangeIntegrationTest` (full application), `edit.InvokerChangeLimitsIntegrationTest` (full application)
- **Hand test:**
  1. Read 1 invoker with `curl -i`, and keep the body and the header `ETag`.
  2. Change the description in the body, and send `PUT` with `If-Match`: 200 and the next `ETag`.
  3. Send the same `PUT` again with the old `If-Match`: 412.
  4. Send the `PUT` without `If-Match`: 428.
  5. Give 2 operations the same ID, and send it with the new `If-Match`: 400 with the JSONPath.
- **Size:** approximately 560 lines. Above 400: the seams of the plan are the parts `json`, `check`, `edit` and `store`. The JSON reader and the check of a tree have no caller without the change endpoint (CONTRIBUTING 5.3, point 2).
- **Depends on:** tasks 1 and 2
- **Status:** open

## Task 4: feat(core): change 1 operation or some parts of an invoker
- **Criteria:** IVE-02, IVE-03, IVE-09 (these 2 changes)
- **Read:** plan: Approach, decision 4, Interfaces and contracts; architecture: decisions 19, 23
- **Function:** An owner changes 1 operation, or the name, the description, the hint, the license text and the tags, without the full invoker. The changes use the revision number and the check of task 3.
- **Tests:** `edit.JsonFormMergeTest` (unit), `edit.InvokerPartChangeIntegrationTest` (full application)
- **Hand test:**
  1. Read 1 invoker with `curl -i`, and keep the header `ETag` and the JSON form of 1 operation.
  2. Change the operation name, and send `PUT /api/invokers/{key}/operations/{id}` with `If-Match`: 200.
  3. Send `PATCH` with `{"description": null, "tags": ["crm"]}` and the new `If-Match`: 200.
  4. Read the invoker: the operation name and the tags are new, and the description is gone.
  5. Send `PATCH` with `{"operations": []}` and the new `If-Match`: 400.
- **Size:** approximately 220 lines
- **Depends on:** task 3
- **Status:** open
