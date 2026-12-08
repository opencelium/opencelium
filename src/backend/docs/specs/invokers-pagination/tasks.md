# Invoker pagination: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(invoker): accept a pagination in the invoker check
- **Criteria:** IVP-01, IVP-02. IVP-03.1 and the sub-item IVP-03.3 for `kind` and `items` get their tests here.
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, decisions 1, 2, 5; architecture: 3.2, 6.8, decisions 37, 38
- **Function:** The check accepts an operation with a pagination and shows it in the JSON form. The check refuses a pagination at an incorrect place. The PR adds the section 7 record of plan decision 5 and its open decision.
- **Tests:** InvokerFormatFilesTest (unit, `common`); InvokerStructureTest, InvokerJsonFormTest, PaginationCheckTest (unit, `core`); InvokerCheckEndpointTest (slice, `core`)
- **Hand test:**
  1. Start core on a scratch MongoDB, and log in as the admin.
  2. Send the operation example of the spec to `POST /api/invokers/check`.
  3. Expect a valid result, with the `pagination` object of `searchIssues` in the JSON form.
  4. Move the pagination into an authentication step, and send the file again.
  5. Expect the error `unknown-element` at the pagination.
- **Size:** approximately 150 lines, without the XSD file and the JSON schema
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(invoker): examine the paging kind and the target of a pagination
- **Criteria:** IVP-03, IVP-04. The other sub-items of IVP-03 get their tests here.
- **Read:** plan: Interfaces and contracts, Test strategy, decisions 2, 4; architecture: decisions 37, 38
- **Function:** The check names each attribute that the paging kind does not permit or that it needs, and each incorrect target. The PR adds the spec sentence of plan decision 4.
- **Tests:** PaginationTargetTest (unit, `common`); PaginationRulesTest, CheckErrorCodeTest (unit, `core`)
- **Hand test:**
  1. Start core on a scratch MongoDB, and log in as the admin.
  2. In the operation example of the spec, add `next="body.$.next"` to the pagination.
  3. Change the target to `param="start"`, and send the file to `POST /api/invokers/check`.
  4. Expect the errors `pagination-attribute-not-allowed` and `unknown-target` at the pagination.
- **Size:** approximately 200 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(invoker): examine the paths of a pagination
- **Criteria:** IVP-05
- **Read:** plan: Interfaces and contracts, Test strategy, decision 3; architecture: 3.3, decision 37
- **Function:** The check names each pagination path that is not a definite path or that has an incorrect form. The PR adds the spec sentence of plan decision 3 and the definite path to section 3.3.
- **Tests:** InvokerPathTest (unit, `execution`); PaginationRulesTest (unit, `core`)
- **Hand test:**
  1. Start core on a scratch MongoDB, and log in as the admin.
  2. In the operation example of the spec, change `items` to `body.$.issues[*]`.
  3. Change `total` to `header.$.total`, and send the file to `POST /api/invokers/check`.
  4. Expect the error `indefinite-path` at `items` and no error at `total`.
  5. Change `items` to `header.$.issues`, and expect the error `items-not-body-path`.
- **Size:** approximately 120 lines
- **Depends on:** task 1
- **Status:** open
