# Workflows: a list in more than 1 request: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): send a list in more than 1 request
- **Criteria:** SPL-01, SPL-03, SPL-06 for a `list` without a place, SPL-09
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the codes, the step values, the stop, the paging), Test strategy, decisions 1, 7; engine document: 4, 5; architecture: 3.3, decisions 3, 13, 39, 53, 62, 72, 73, 76, 78
- **Function:** A node with `split` sends a finished list, for example the result of a reference, in requests of `maxItems` elements. The save refuses the parts of `split` that the later tasks bring. The PR corrects architecture section 3.3 (the actions of the nodes, the authentication steps) and these specs: workflows, workflows-request, workflows-run and workflows-run-retry.
- **Tests:** `NodeSplitRulesTest`, `ReaderRuleTest`, `NodeSplitTest`, `NodeSplitSecretsTest`, `NodeSplitStopTest`, `AuthenticationRunTest`, `RunPreparationTest` (unit); `RunSplitIntegrationTest`, `WorkflowCheckIntegrationTest` (full application)
- **Hand test:**
  1. Start a test server that shows the number of tickets in each request.
  2. Give a `POST` node a reference to 250 tickets, and `split` with `maxItems` 100.
  3. Start the workflow. Then start it again with an empty list.
  4. Save the node with the `list` `$.other`.
  5. The server gets 100, 100 and 50 tickets, and then no request. The save gives 400 with `split-list-place`.
- **Size:** approximately 400 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(execution): show the failed requests of a divided list
- **Criteria:** SPL-02, SPL-07, SPL-08 for `failed` without a request selector
- **Read:** plan: Interfaces and contracts (the result of a node, the stop, the report, the run record), Test strategy (the size, the stop, the errors, the limits), Risks, decisions 1, 7; engine document: 4, 5; architecture: 3.3, decisions 13, 72, 75, 76
- **Function:** `split.onError` decides if the next requests go out after a failed request, and `maxBytes` limits each body. The run record shows the numbers of the requests, and each error names its request or its element. The PR corrects architecture section 3.3 (the flow) and these specs: workflows-request, workflows-run, workflows-run-errors and workflows-run-loop.
- **Tests:** `NodeSplitRulesTest`, `NodeSplitSizeTest`, `NodeSplitFailureTest`, `NodeSplitStopTest`, `RequestMessagesTest`, `NodeLogTest`, `FlowOnErrorTest`, `StopSignTest`, `StartedRunTest` (unit); `RunSplitFailureIntegrationTest`, `EngineReportsIntegrationTest`, `RunReadIntegrationTest` (full application)
- **Hand test:**
  1. Use the workflow of task 1 and a test server that gives 500 to request 2 only.
  2. Start it with `split.onError` `stop`, and then with `continue`.
  3. Set `maxBytes` 1000 and 20 small tickets. Ticket 5 has a title of 2,000 characters.
  4. Start it again with `continue`.
  5. Request 3 goes out only in run 2. Run 3 shows `element-too-large` with `element` 4.
- **Size:** approximately 450 lines. The size limit makes a failed request, so the 2 parts change the same code.
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): read each response of a divided list
- **Criteria:** SPL-08
- **Read:** plan: Interfaces and contracts (the rule of the reader, the result of a request), Test strategy (the selectors), decisions 2, 3; engine document: 5, 6; architecture: 3.3, 3.4, decisions 61, 68, 69
- **Function:** A later node reads the values of all requests, or of 1 request, with a request selector. The PR corrects architecture sections 3.3 (the reader of a reference, the execution data) and 3.4, and these specs: workflows, workflows-run-errors and execution-data.
- **Tests:** `ReaderRuleTest`, `ReferenceRulesTest`, `FailedReferenceTest`, `ExecutionDataSplitTest`, `ExecutionDataLastReaderTest`, `NodeSplitResultTest` (unit); `RunSplitValuesIntegrationTest`, `WorkflowCheckIntegrationTest` (full application)
- **Hand test:**
  1. Use the workflow of task 1. The test server gives an `id` for each request.
  2. Add a node that sends `{#createTickets_1[*].rs.body.$.id}` and the `id` of `[-1]`.
  3. Start the workflow.
  4. Set `continue` in the 2 fields `onError`, let request 2 fail with a timeout, and start it again.
  5. The new node sends 3 values in order. In run 2, the second value is `null`.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): fill a list from the description of 1 element
- **Criteria:** SPL-04, SPL-05, SPL-06
- **Read:** plan: Approach, Interfaces and contracts (the source list, the path dialect, the start of a run, the values of the elements), Test strategy, Risks, decisions 4, 5, 6; engine document: 5, 6; architecture: 3.3, decisions 61, 64, 68, 69, 71, 80, 81
- **Function:** A node describes 1 element in `[ ]`, and each element of the source list gives 1 element. The PR corrects architecture section 3.3 (the path dialect, the reader of a reference, the execution data) and these specs: workflows-request, workflows-run-loop, execution-data and workflows-scripts-run.
- **Tests:** `ReferenceSourceListTest`, `PathValueReaderTest`, `ExecutionDataElementsTest`, `NodeElementTest`, `NodeElementErrorTest`, `NodeElementScriptTest`, `NodeSecretPlaceTest`, `NodeSplitStopTest`, `NodeSplitElementRulesTest` (unit); `RunSplitElementIntegrationTest`, `RunValueLogTest`, `WorkflowCheckIntegrationTest` (full application)
- **Hand test:**
  1. Describe a ticket in `[ ]` with `id` and `title`. The source has 3 tickets, and ticket 2 has no title.
  2. Start the workflow. Then add `?` to the title, and start it again.
  3. Describe an element with the `id` of a node in a LOOP. Round 2 of 3 fails with `onError` `continue`.
  4. Give `id` and `title` references to 2 different lists, and save.
  5. Run 1 names `element` 1, run 2 sends 3 tickets, and run 3 sends 2. The save gives `split-source-list`.
- **Size:** approximately 600 lines. Without the save, the values or the fill, a person cannot see the function.
- **Depends on:** task 3
- **Status:** open
