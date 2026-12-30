# Workflows: the repeat of a failed request: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): give a node its own time limit
- **Criteria:** WRT-09, WRT-02 for `timeoutSeconds`. **Status:** done

## Task 2: feat(execution): repeat a failed request of a node
- **Criteria:** WRT-01, WRT-02 for `retry`, WRT-03, WRT-04, WRT-05, WRT-07. **Status:** done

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
- **Status:** in work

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
