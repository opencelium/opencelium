# Connectors: the limits of the requests: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep the limits of a connector
- **Criteria:** CLM-01, CLM-02. **Status:** done

## Task 2: feat(execution): wait at the limits of a connector
- **Criteria:** CLM-04, CLM-05, CLM-09 for the wait at a limit. **Status:** done

## Task 3: feat(execution): stop a connector after a refusal
- **Criteria:** CLM-06, CLM-07, CLM-09. **Status:** done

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
- **Status:** in work
