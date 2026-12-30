# Connectors: the limits of the requests: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep the limits of a connector
- **Criteria:** CLM-01, CLM-02
- **Read:** plan: Modules and packages, Interfaces and contracts (the endpoints, the stored documents), Test strategy; architecture: 3.4, decisions 40, 41, 48, 49
- **Function:** An OpenCelium user makes, changes, reads and removes the limits of a connector. A run obeys them from task 2 on. The PR corrects architecture section 3.4 (the connector storage) and these specs: connectors, connectors-edit and connectors-test.
- **Tests:** `ConnectorLimitsTest`, `FieldRulesTest`, `MakeBodyTest`, `FieldsChangeBodyTest`, `ConnectorTestResetTest` (unit); `ConnectorLimitsIntegrationTest` (full application)
- **Hand test:**
  1. Make a connector with `maxParallelRequests` 5 and a `pace` of 60 requests in 60 seconds.
  2. Test the connector, and then change `pace` to 10 requests in 1 second.
  3. Send a `pace` without `seconds`, and then `maxParallelRequests` 101.
  4. Send `null` in `limits`, and read the connector.
  5. The test result stays in step 2. Step 3 gives 400 two times, and the last read gives `null`.
- **Size:** approximately 250 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(execution): wait at the limits of a connector
- **Criteria:** CLM-04, CLM-05, CLM-09 for the wait at a limit
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the turn, the counts, the rules of the count, the job message), Test strategy, Risks, decisions 1, 2; engine document: 4, 5, 13; architecture: 3.3, decisions 3, 53, 72, 73, 76, 78
- **Function:** The requests of all runs of a connector wait at its limits, and no request fails because of them. The PR corrects architecture section 3.3 (the flow, the authentication steps) and these specs: workflows-request, workflows-run, workflows-run-loop and workflows-run-split.
- **Tests:** `ConnectorCountTest`, `ConnectorCountsTest`, `FlowTurnTest`, `NodeTurnTest`, `AuthenticationRunTurnTest`, `RunKeptValuesTest`, `RunIntakeTest`, `RunConnectorsTest` (unit); `RunLimitsOfAConnectorIntegrationTest`, `RunTurnOfAConnectorStopIntegrationTest` (full application)
- **Hand test:**
  1. Start a test server that shows the time and the number of the open requests.
  2. Give the connector a `pace` of 10 requests in 1 second and `maxParallelRequests` 5.
  3. Start 2 runs of a LOOP with 40 rounds and `concurrency` 20.
  4. Set the `pace` to 1 request in 60 seconds, start a run, and stop it after request 1.
  5. The server shows 5 open requests or less, and 10 in each second. The last run stops immediately.
- **Size:** approximately 550 lines. The 2 limits use the same count and the same wait, so a split leaves a part without a caller.
- **Depends on:** task 1. No task of the workflows-run-split feature is in work at the same time.
- **Status:** open

## Task 3: feat(execution): stop a connector after a refusal
- **Criteria:** CLM-06, CLM-07, CLM-09
- **Read:** plan: Interfaces and contracts (the turn, the refusal, the next try, the rules of the count), Test strategy (the wait after a refusal, the status code 401, the connector test, the logs), decision 3; engine document: 4, 5, 13; architecture: 3.3, decisions 53, 72, 76
- **Function:** After the status code 429 or an error with `Retry-After`, no request of the connector goes out until the end of the wait. The PR corrects architecture section 3.3 (the actions of the nodes, the request client) and these specs: workflows-request, workflows-run-retry and connectors-authentication.
- **Tests:** `ConnectorCountTest`, `RequestClientTest`, `FullResponseTest`, `NodeRepeatTest`, `AuthenticationRunTurnTest`, `RequestMessagesTest`, `NodeLogTest` (unit); `RunRefusalIntegrationTest`, `RunRefusalStopIntegrationTest`, `ConnectorTestLimitsTest` (full application)
- **Hand test:**
  1. Start a test server that gives 429 with `Retry-After: 10` to request 3 only.
  2. Start a LOOP with 10 rounds and `retry` in the node.
  3. Let the server give 403 with the same header, and start the run again.
  4. Remove the header, use 429, start a run without `retry`, and stop a second run in its wait.
  5. The server gets no request for 10 seconds in runs 1 and 2. The last run stops immediately.
- **Size:** approximately 300 lines
- **Depends on:** task 2. No task of the workflows-run-split feature is in work at the same time.
- **Status:** open

## Task 4: feat(core): add the refusal rules of an invoker
- **Criteria:** CLM-03, CLM-08
- **Read:** plan: Modules and packages, Interfaces and contracts (the endpoints, the refusal, the job message, the stored documents), Test strategy, decision 3; architecture: 3.2, 3.3, 3.4, decisions 37, 53, 73, 76, 78
- **Function:** An invoker names the responses with which its external system refuses too many requests, and a run obeys these rules. The PR corrects architecture section 3.4 (the invoker storage) and these specs: invokers-format and invokers-edit.
- **Tests:** `InvokerFormatFilesTest`, `ModelToStringTest`, `RefusalRulesTest`, `InvokerRoundTripTest`, `InvokerStorageMappingTest`, `RequestClientTest`, `FullResponseTest`, `NodeRepeatTest`, `NodeLogTest` (unit); `InvokerRefusalRulesIntegrationTest`, `RunRefusalRuleIntegrationTest`, `ConnectorTestConditionTest` (full application)
- **Hand test:**
  1. Check an invoker file with a refusal rule for 200 without `contains`.
  2. Add `contains="THROTTLED"`, upload the file, and download it again.
  3. Start a test server that gives 200 with `THROTTLED` to request 1 only.
  4. Start a run with `retry`, and a `pace` of 10 requests in 5 seconds.
  5. Step 1 gives `invalid-refusal-rule`. The run sends request 1 again after 5 seconds and shows `done`.
- **Size:** approximately 350 lines
- **Depends on:** task 3
- **Status:** open
