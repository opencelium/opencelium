# Invokers edit: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): delete 1 invoker or a list of invokers
- **Criteria:** IVE-08, IVE-09. **Status:** done

## Task 2: feat(core): give the revision number of an invoker in the etag header
- **Criteria:** IVE-04 (the read and sub-item 1). **Status:** done

## Task 3: feat(core): change the full invoker with the if-match header
- **Criteria:** IVE-01, IVE-04 (sub-item 2), IVE-05, IVE-06, IVE-07, IVE-09 (the change of the full invoker). **Status:** done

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
- **Status:** in work
