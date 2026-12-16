# Connectors test: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(connectors): set and show the accepted addresses of a connector
- **Criteria:** COT-07 (the tests of sub-items 2 and 4)
- **Read:** plan: Modules and packages, Interfaces and contracts, decisions 3, 5; architecture: 3.3, 3.4, decisions 13, 38, 44, 46
- **Function:** A make sets the accepted addresses, and the read shows them. A change of the values with `acceptAddresses` sets them again, with the kept-credential rule for an OpenCelium user who is not the owner. The PR adds record 50 to the architecture document.
- **Tests:** RequestAddressTest (unit, execution.request), ConnectorAddressesTest (full application, core.connector)
- **Hand test:** 1. Upload an invoker with the URL `http://{host}/status`. 2. Make a connector with `host` set to `localhost:8080`. 3. Read the connector: `addresses` shows `http://localhost:8080`. 4. Change the invoker URL to another host, then send `acceptAddresses` as the owner. 5. Read the connector again: `addresses` shows the new address.
- **Size:** approximately 380 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(connectors): test a connector with its status code
- **Criteria:** COT-01, COT-02, COT-03 (the tests of sub-item 1), COT-06, COT-07 (the tests of sub-items 1 and 3), COT-09
- **Read:** plan: Approach, Interfaces and contracts, Test strategy, Risks, decisions 2, 3, 5; architecture: 6.4, 6.8, decisions 13, 23, 40, 41, 43, 48
- **Function:** `POST /api/connectors/{key}/test` sends the test operation with its parameters, headers and a JSON body. The read and the list show the result, and the 4 cases of COT-06 give 409. The PR adds record 49, the exception of section 6.8 and the 2 new terms.
- **Tests:** RequestBuilderTest (unit), RequestClientTest (unit, WireMock), ConnectorTestEndpointTest (full application), ConnectorTestAccessTest (full application)
- **Hand test:** 1. Let WireMock on port 8080 answer `GET /status` with 200. 2. Make a connector for it, then send `POST /api/connectors/{key}/test`. 3. The response and the read show `ok` with `statusCode` 200. 4. Let WireMock answer 401 and test again. 5. The result is `auth-failed` with the reason `status-code`.
- **Size:** approximately 550 lines. Above 400: the Request Builder, the request client and the endpoint are 1 vertical slice, and no seam of the plan gives a smaller part that a person can hand-test.
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(connectors): apply the time limit and the TLS switch in a connector test
- **Criteria:** COT-04, COT-05
- **Read:** plan: Interfaces and contracts, Test strategy, Risks, decision 2; architecture: decisions 13, 39
- **Function:** A connector test applies the time limit and the size limit, and gives the reasons of COT-04 and COT-05. With `tlsCertificateCheck` as `false`, a self-signed TLS certificate gives `ok`.
- **Tests:** RequestClientLimitsTest (unit, WireMock), ConnectorTestLimitsTest (full application)
- **Hand test:** 1. Let WireMock answer `GET /status` after a delay of 5 s. 2. Set `timeoutSeconds` of the connector to 2. 3. Test the connector: the result is `down` with `timeout`. 4. Change the connector host to `unknown.invalid` and test again. 5. The result is `down` with `no-connection`.
- **Size:** approximately 200 lines
- **Depends on:** task 2
- **Status:** open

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
