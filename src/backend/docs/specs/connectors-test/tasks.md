# Connectors test: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(connectors): set and show the accepted addresses of a connector
- **Criteria:** COT-07 (the tests of sub-items 2 and 4). **Status:** done

## Task 2: feat(connectors): test a connector with its status code
- **Criteria:** COT-01, COT-02, COT-03 (the tests of sub-item 1), COT-06, COT-07 (the tests of sub-items 1 to 3), COT-09. **Status:** done

## Task 3: feat(connectors): apply the time limit and the TLS switch in a connector test
- **Criteria:** COT-04, COT-05
- **Read:** plan: Interfaces and contracts, Test strategy, Risks, decision 2; architecture: decisions 13, 39
- **Function:** A connector test applies the time limit and the size limit, and gives the reasons of COT-04 and COT-05. With `tlsCertificateCheck` as `false`, a self-signed TLS certificate gives `ok`.
- **Tests:** RequestClientLimitsTest (unit, WireMock), ConnectorTestLimitsTest (full application)
- **Hand test:** 1. Let WireMock answer `GET /status` after a delay of 5 s. 2. Set `timeoutSeconds` of the connector to 2. 3. Test the connector: the result is `down` with `timeout`. 4. Change the connector host to `unknown.invalid` and test again. 5. The result is `down` with `no-connection`.
- **Size:** approximately 200 lines
- **Depends on:** task 2
- **Status:** in work

## Task 4: feat(connectors): read the error conditions and each body kind in a test
- **Criteria:** COT-01 (the test of each body kind), COT-03 (the tests of sub-item 2)
- **Read:** plan: Modules and packages, Risks, decision 4; architecture: decisions 37, 38
- **Function:** An error condition of the test operation gives `down` with `error-condition`. The test operation can have each body kind of the invoker format.
- **Tests:** ResponsePathTest (unit, execution.path), RequestBodyTest (unit, execution.request), ConnectorTestConditionTest (full application)
- **Hand test:** 1. Upload an invoker whose test operation has an error condition `exists` on `body.$.error`. 2. Let WireMock answer 200 with the body `{"error": "locked"}`. 3. Make a connector for the invoker and test it. 4. The result is `down` with the reason `error-condition`.
- **Size:** approximately 400 lines
- **Depends on:** task 2
- **Status:** open

## Task 5: feat(connectors): reset the test result after a change
- **Criteria:** COT-08
- **Read:** plan: Interfaces and contracts, decision 1; architecture: decisions 40, 41, 42, 44
- **Function:** After a change of the values, `timeoutSeconds`, `tlsCertificateCheck` or the invoker, the read and the list show `not-tested`. A change of the name or of the description keeps the result.
- **Tests:** ConnectorTestResetTest (full application, core.connector)
- **Hand test:** 1. Test a connector: the read shows `ok`. 2. Change its description: the read still shows `ok`. 3. Change its `timeoutSeconds`: the read shows `not-tested`. 4. Test again, then change the invoker. 5. The read and the list show `not-tested`.
- **Size:** approximately 180 lines
- **Depends on:** task 2
- **Status:** open
