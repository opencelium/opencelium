# Workflows: a list in more than 1 request: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): send a list in more than 1 request
- **Criteria:** SPL-01, SPL-03, SPL-06 for a `list` without a place, SPL-09
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the codes, the step values, the stop, the paging), Test strategy, decisions 1, 7; engine document: 4, 5; architecture: 3.3, decisions 3, 13, 39, 53, 62, 72, 73, 76, 78
- **Function:** A node with `split` sends a finished list, for example the result of a reference, in requests of `maxItems` elements. Before the later tasks, the save refuses `maxBytes`, `split.onError`, an element form, and a reference to the request or the response of such a node. The PR corrects architecture section 3.3 (the actions of the nodes, the authentication steps) and these specs: workflows, workflows-request, workflows-run and workflows-run-retry.
- **Tests:** `NodeSplitRulesTest`, `ReaderRuleTest`, `NodeSplitTest`, `NodeSplitSecretsTest`, `NodeSplitStopTest`, `AuthenticationRunTest`, `RunPreparationTest` (unit); `RunSplitIntegrationTest`, `WorkflowCheckIntegrationTest` (full application)
- **Hand test:**
  1. Start a test server that shows the number of tickets in each request.
  2. Give a `POST` node a reference to 250 tickets, and `split` with `maxItems` 100.
  3. Start the workflow. Then start it again with an empty list.
  4. Save the node with the `list` `$.other`.
  5. The server gets 100, 100 and 50 tickets, and then no request. The save gives 400 with `split-list-place`.
- **Size:** approximately 550 lines. Without the save, the division or the requests, a person cannot see the function.
- **Depends on:** nothing
- **Status:** open

## Task 2: feat(execution): go on with a divided list after a failed request
- **Criteria:** SPL-07, SPL-08 for `failed` without a request selector
- **Read:** plan: Interfaces and contracts (the result of a node, the stop, the report, the run record), Test strategy (the stop, the errors), Risks, decision 1; engine document: 4, 5; architecture: 3.3, decisions 72, 75, 76
- **Function:** `split.onError` decides if the next requests go out after a failed request. The run record shows the numbers of the requests, and each error names its request. The PR corrects architecture section 3.3 (the flow) and these specs: workflows-request, workflows-run, workflows-run-errors and workflows-run-loop.
- **Tests:** `NodeSplitRulesTest`, `NodeSplitFailureTest`, `NodeSplitStopTest`, `FlowOnErrorTest`, `StopSignTest`, `StartedRunTest` (unit); `RunSplitFailureIntegrationTest`, `EngineReportsIntegrationTest`, `RunReadIntegrationTest` (full application)
- **Hand test:**
  1. Use the workflow of task 1 and a test server that gives 500 to request 2 only.
  2. Start it with `split.onError` `stop`.
  3. Start it with `split.onError` `continue`.
  4. Start it again with `continue` in `split.onError` and in `onError` of the node.
  5. Request 3 goes out in runs 2 and 3. Only run 3 is `completed`, and each record shows 1 failed request.
- **Size:** approximately 400 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): limit the size of each request of a list
- **Criteria:** SPL-02
- **Read:** plan: Interfaces and contracts (the result of a node, the report), Test strategy (the size, the limits), Risks (the calculated size), decision 7; engine document: 5; architecture: 3.3, decisions 13, 75, 76
- **Function:** `maxBytes` ends a request before its body is too large. An element that is too large alone does not go out, and the run record names it. The PR corrects the workflows-request spec.
- **Tests:** `NodeSplitRulesTest`, `NodeSplitSizeTest`, `RequestMessagesTest`, `NodeLogTest`, `RunPreparationTest` (unit); `RunSplitIntegrationTest`, `RunValueLogTest` (full application)
- **Hand test:**
  1. Start a test server that shows the size of each body.
  2. Give the node of task 1 `maxBytes` 1000 and 20 tickets of approximately 200 bytes.
  3. Start the workflow.
  4. Give ticket 5 a title of 2,000 characters, and start it again.
  5. No body has more than 1,000 bytes. Run 2 shows `element-too-large` with `element` 4.
- **Size:** approximately 220 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): read each response of a divided list
- **Criteria:** SPL-08
- **Read:** plan: Interfaces and contracts (the rule of the reader, the result of a request), Test strategy (the selectors), decisions 2, 3; engine document: 5, 6; architecture: 3.3, 3.4, decisions 61, 68, 69
- **Function:** A later node reads the values of all requests, or of 1 request, with a request selector. The save permits these references. The PR corrects architecture sections 3.3 (the reader of a reference, the execution data) and 3.4, and these specs: workflows, workflows-run-errors and execution-data.
- **Tests:** `ReaderRuleTest`, `ReferenceRulesTest`, `FailedReferenceTest`, `ExecutionDataSplitTest`, `ExecutionDataLastReaderTest`, `NodeSplitResultTest` (unit); `RunSplitValuesIntegrationTest`, `WorkflowCheckIntegrationTest` (full application)
- **Hand test:**
  1. Use the workflow of task 1. The test server gives an `id` for each request.
  2. Add a node that sends `{#createTickets_1[*].rs.body.$.id}` and the `id` of `[-1]`.
  3. Start the workflow.
  4. Set `continue` in the 2 fields `onError`, let request 2 fail with a timeout, and start it again.
  5. The new node sends 3 values in order. In run 2, the second value is `null`.
- **Size:** approximately 350 lines
- **Depends on:** task 2
- **Status:** open

## Task 5: feat(execution): fill a list from the description of 1 element
- **Criteria:** SPL-04 without the skipped rounds, SPL-05, SPL-06
- **Read:** plan: Approach, Interfaces and contracts (the source list, the path dialect, the start of a run, the values of the elements), Test strategy, Risks, decisions 4, 5, 6; engine document: 5, 6; architecture: 3.3, decisions 61, 64, 68, 69, 71, 80, 81
- **Function:** A node describes 1 element in `[ ]`, and each element of a list in the data of the run gives 1 element. Before task 6, the save refuses the rounds of a LOOP and the requests of a node as the source list. The PR corrects architecture section 3.3 (the path dialect, the reader of a reference, the execution data) and these specs: workflows-request, execution-data and workflows-scripts-run.
- **Tests:** `ReferenceSourceListTest`, `PathValueReaderTest`, `ExecutionDataElementsTest`, `NodeElementTest`, `NodeElementErrorTest`, `NodeElementScriptTest`, `NodeSecretPlaceTest`, `NodeSplitStopTest`, `NodeSplitElementRulesTest` (unit); `RunSplitElementIntegrationTest`, `RunValueLogTest`, `WorkflowCheckIntegrationTest` (full application)
- **Hand test:**
  1. Describe a ticket in `[ ]` with `id`, `title` and an expression. The source has 3 tickets, and ticket 2 has no title.
  2. Start the workflow.
  3. Add `?` to the title, and start it again.
  4. Give `id` and `title` references to 2 different lists, and save.
  5. Run 1 fails with `element` 1. Run 2 sends 3 tickets with the correct titles. The save gives `split-source-list`.
- **Size:** approximately 650 lines. Without the save, the values or the fill, a person cannot see the function.
- **Depends on:** task 3
- **Status:** open

## Task 6: feat(execution): fill a list from the rounds of a loop
- **Criteria:** SPL-04 for the skipped rounds
- **Read:** plan: Interfaces and contracts (the source list, the start of a run), Test strategy (the source lists, the selectors), decision 4; engine document: 6; architecture: 3.3, decisions 61, 69
- **Function:** Each round of an earlier LOOP, or each request of an earlier node with `split`, gives 1 element. A round or a request without a result gives none. The PR corrects the workflows-run-loop spec.
- **Tests:** `ReferenceSourceListTest`, `ExecutionDataElementsTest`, `NodeSplitElementRulesTest` (unit); `RunSplitElementIntegrationTest` (full application)
- **Hand test:**
  1. Make a LOOP with 3 rounds and a node `createCI_1` with `onError` `continue`.
  2. After the LOOP, describe an element with `{#createCI_1[*].rs.body.$.id}`.
  3. Start the workflow with a test server that gives 500 in round 2.
  4. The list has the 2 values of rounds 1 and 3.
- **Size:** approximately 220 lines
- **Depends on:** tasks 4, 5
- **Status:** open
