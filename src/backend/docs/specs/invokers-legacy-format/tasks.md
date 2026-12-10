# Invoker legacy format: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

ILF-03, ILF-04 and ILF-05 are in more than 1 task. Each task writes the tests of its own errors, its own warnings and its own rules of the items.

## Task 1: feat(core): convert the invoker part of an old file at the check
- **Criteria:** ILF-02, ILF-03, ILF-04, ILF-05 (the invoker parts, the items with `{a:b}`, a new item name in use)
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, decisions 1, 2, 4, 5; architecture: 3.4, decisions 37, 38
- **Function:** The check endpoint converts an old invoker file without operations. The check result has `"converted": true`, the converted invoker and the conversion warnings.
- **Tests:** InvokerPartConversionTest (unit) and WarningCodeTest (unit) in core.invoker.legacy and core.invoker; LegacyCheckEndpointTest (slice) in core.invoker.check.
- **Hand test:**
  1. Start core with a scratch MongoDB and log in as the admin.
  2. Send an old invoker file with `icon`, `requiredData` and no operation to `POST /api/invokers/check`.
  3. Expected: `"converted": true`, the items in `config`, and the warning `icon-removed` with its line number.
- **Size:** approximately 400 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): convert old invoker files at the upload
- **Criteria:** ILF-01, ILF-03 (an upload that keeps nothing)
- **Read:** plan: Interfaces and contracts, decision 4; architecture: 3.4, decision 37
- **Function:** An upload of an old invoker file keeps the converted invoker. The upload result item has `"converted": true` and the conversion warnings with `name-in-use` in 1 list.
- **Tests:** LegacyUploadIntegrationTest (full application) in core.invoker.store.
- **Hand test:**
  1. Start core with a scratch MongoDB and log in as the admin.
  2. Upload the old invoker file of task 1 2 times to `POST /api/invokers`.
  3. Download the first invoker of the 2 upload results.
  4. Expected: the second item has `icon-removed` and `name-in-use`; the download has `formatVersion="1"`.
- **Size:** approximately 150 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): convert the operations and URLs of an old invoker file
- **Criteria:** ILF-06, ILF-04, ILF-05 (the step references, the items with more text than 1 step reference)
- **Read:** plan: Modules and packages, decisions 1, 3, 5; architecture: decisions 37, 38
- **Function:** The check endpoint converts an old invoker file with operations without a body. A login operation becomes an authentication step, and another operation becomes the test operation.
- **Tests:** OperationConversionTest (unit) in core.invoker.legacy; LegacyCheckEndpointTest (slice) gets the errors of a converted operation.
- **Hand test:**
  1. Start core with a scratch MongoDB and log in as the admin.
  2. Send an old file with a `login` test operation, `%{login.body.token}` in an item, and 1 GET operation.
  3. Expected: `login` is an authentication step, the GET operation is the test operation, with the warning `test-operation-changed`.
- **Size:** approximately 450 lines. Above 400 lines: plan.md names no seam inside the rules of the operations.
- **Depends on:** task 1
- **Status:** open

## Task 4: feat(core): convert the bodies and responses of an old invoker file
- **Criteria:** ILF-07, ILF-04
- **Read:** plan: Modules and packages, decision 1; architecture: decision 37
- **Function:** The check endpoint converts an old operation with headers, a request body and the responses `success` and `fail`.
- **Tests:** BodyConversionTest (unit) in core.invoker.legacy, with an XML body with a namespace from a sample file.
- **Hand test:**
  1. Start core with a scratch MongoDB and log in as the admin.
  2. Send an old file whose `success` and `fail` have the status 200 to `POST /api/invokers/check`.
  3. Expected: 1 response with 1 `errorIf` for each field that only the `fail` body has.
- **Size:** approximately 400 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): convert the pagination and the sample files of OpenCelium 5
- **Criteria:** ILF-08, ILF-04, ILF-09
- **Read:** plan: decisions 3, 6, Risks; architecture: decision 39
- **Function:** The check endpoint converts an old pagination. Each sample file of OpenCelium 5 converts without an error.
- **Tests:** PaginationConversionTest (unit) in core.invoker.legacy; SampleFileConversionTest (unit) in core.invoker.check, with the 14 sample files and their expected files.
- **Hand test:**
  1. Start core with a scratch MongoDB and log in as the admin.
  2. Make a ZIP file of the folder `runtime/invoker` of OpenCelium 5.
  3. Upload the ZIP file to `POST /api/invokers`.
  4. Expected: 14 items with `"converted": true` and no error.
- **Size:** approximately 300 lines, without the sample files and the expected files
- **Depends on:** task 4
- **Status:** open
