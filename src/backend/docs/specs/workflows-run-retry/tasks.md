# Workflows: the repeat of a failed request: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): give a node its own time limit
- **Criteria:** WRT-09, WRT-02 for `timeoutSeconds`
- **Read:** plan: Modules and packages, Interfaces and contracts (the messages, the job message), Test strategy (the limits); engine document: 5; architecture: 3.3, decisions 49, 53, 76, 78
- **Function:** A node with a request ends a slow request at its own time limit, and the error names the field of the node. The PR corrects these specs for the time limit: workflows, workflows-request, workflows-run, workflows-run-errors, connectors, connectors-authentication and proxy.
- **Tests:** `NodeTimeLimitRulesTest`, `NodeTimeLimitTest`, `RequestMessagesTest`, `RunPreparationTest` (unit); `RunTimeLimitIntegrationTest`, `WorkflowMakeIntegrationTest` (full application)
- **Hand test:**
  1. Start a test server that answers after 5 seconds, and make a connector for it.
  2. Give an `operation` node the field `timeoutSeconds` with the value 2, and start the workflow.
  3. Remove the field, and start the workflow again.
  4. Save the node with `timeoutSeconds` 301.
  5. The first run fails with `timeout`, the second run is `completed`, and the save gives 400.
- **Size:** approximately 130 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(execution): repeat a failed request of a node
- **Criteria:** WRT-01, WRT-02 for `retry`, WRT-03, WRT-04, WRT-05, WRT-07
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, Test strategy, Risks, decisions 1, 2, 5, 6, 7; engine document: 4, 5, 9; architecture: 3.3, decisions 13, 39, 53, 72, 73, 75, 76, 78
- **Function:** A node with `retry` sends a failed request again, and the run record shows `repeats`. Before task 3, a node keeps its place during a wait, and a stop applies only after the wait. The PR corrects architecture section 3.3 (the actions of the nodes, the authentication steps) and these specs: workflows, workflows-request, workflows-run, workflows-run-errors, workflows-run-loop and connectors-authentication. In spec.md, it adds the change of decision 76 on the status code 401 to "Decisions that apply".
- **Tests:** `NodeRetryRulesTest`, `NodeRepeatTest`, `NodeRepeatPagesTest`, `NodeRepeatSecretsTest`, `NodeLogTest`, `AuthenticationRunTest`, `RunPreparationTest`, `StartedRunTest` (unit); `RunRepeatIntegrationTest`, `WorkflowCheckIntegrationTest`, `EngineReportsIntegrationTest`, `RunSecretLogTest` (full application)
- **Hand test:**
  1. Save a `POST` node with `maxAttempts` 3 and `delaySeconds` 1, and read the warning.
  2. Start the workflow with a test server that gives 503 to the first request only.
  3. Start it again with a test server that gives 503 to each request.
  4. Start a list whose second page gets 503 for the first request only.
  5. Run 1 shows `repeats` 1, run 2 fails after 3 requests, and run 3 repeats only page 2.
- **Size:** approximately 500 lines. Without the save, the repeat or `repeats`, a person cannot see the function in OpenCelium.
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): end the wait of a node at a stop
- **Criteria:** WRT-08
- **Read:** plan: Interfaces and contracts (the wait before a next try), Test strategy (the places, the longest run time), Risks, decisions 2, 3, 6; engine document: 4, 13; architecture: 3.3, decision 72
- **Function:** A stop and the end of the longest run time end a wait immediately, and a node in a wait gives its place to another node. The PR corrects architecture section 3.3 (the flow) and the workflows-run and workflows-run-loop specs.
- **Tests:** `FlowWaitTest`, `OpenNodesTest`, `StopProcedureTest`, `LongestRunTimeTest`, `NodeRepeatStopTest` (unit); `RunRepeatStopIntegrationTest`, `RunShutdownIntegrationTest` (full application)
- **Hand test:**
  1. Start a node with `delaySeconds` 300 and a test server that gives 503, and stop the run.
  2. Set `maxDurationSeconds` of the workflow to 60, and start it again.
  3. Start a Parallel node with 20 such nodes and a branch with 1 correct `GET` node.
  4. Run 1 is immediately `stopped`, and its node has the error of the status code 503.
  5. Run 2 ends with `run-too-long`. In run 3, the `GET` node is `done` during the waits.
- **Size:** approximately 220 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): wait for the time of the header retry-after
- **Criteria:** WRT-06
- **Read:** plan: Interfaces and contracts (the full response), Test strategy (the header, the secrets), Risks, decisions 4, 6; engine document: 5; architecture: 3.3, decisions 49, 53, 76
- **Function:** A node waits for the time that the external system gives in its response, and not for its own wait. The PR corrects architecture section 3.3 (the request client).
- **Tests:** `RetryAfterTest`, `FullResponseTest`, `RequestClientProxyTest`, `NodeRepeatTest`, `NodeLogTest` (unit); `RunRepeatIntegrationTest`, `RunValueLogTest` (full application)
- **Hand test:**
  1. Start a node with `delaySeconds` 60. The test server gives 429 and `Retry-After: 3` to the first request.
  2. Start it again with a date in the header that is 10 seconds later.
  3. Start it again with `Retry-After: 4000`.
  4. Search the run record and the application log for `4000`.
  5. The waits are 3 and 10 seconds. Run 3 fails after 1 request, and the search finds nothing.
- **Size:** approximately 150 lines
- **Depends on:** task 2
- **Status:** open
