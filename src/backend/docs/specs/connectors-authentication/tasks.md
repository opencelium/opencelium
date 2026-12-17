# Connectors authentication: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(connectors): send the computed items in a connector test
- **Criteria:** CAU-01
- **Read:** plan: Approach, Interfaces and contracts (the types of `execution`); architecture: 3.3, decisions 38, 50
- **Function:** A connector test sends the value of each computed item, for example the header of the basic authentication of HTTP.
- **Tests:** RequestBuilderTest (unit), ConnectorTestComputedItemTest (full application)
- **Hand test:** 1. Start WireMock and core. 2. Make a connector of an invoker with a computed item `encode="base64"`. 3. Test the connector. 4. The WireMock request log shows the Base64 value in the header.
- **Size:** approximately 120 lines
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(connectors): send the authentication steps in a connector test
- **Criteria:** CAU-02, CAU-07
- **Read:** plan: Modules and packages, decisions 1, 4, Interfaces and contracts (the addresses, the types), Risks; architecture: 3.3, decisions 3, 38, 49, 50, 52
- **Function:** A connector test sends the authentication steps that the test request needs, and gives the values of their step items to the test request. A failed step gives its status and its step ID in the result.
- **Tests:** AuthenticationRunTest (unit), RequestClientTest (unit), StepItemValuesTest (unit), ConnectorTestStepTest (full application)
- **Hand test:** 1. Start WireMock with a token endpoint and core. 2. Make a connector of an invoker with 1 authentication step. 3. Test the connector. 4. WireMock shows the token request first, and the test request holds the token.
- **Size:** approximately 400 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(connectors): keep the connector session of a step item with a lifetime
- **Criteria:** CAU-03, CAU-04
- **Read:** plan: Modules and packages, decisions 1, 2, Interfaces and contracts (the stored form), Risks; architecture: 3.4, decisions 33, 45, 46, 49
- **Function:** A connector test keeps the value of a step item with `lifetime`, and the next test sends no authentication step for it. The read shows the connector session, and a change of the reset or a delete removes it.
- **Tests:** ConnectorSessionTest (full application), ConnectorSessionResetTest (full application), ConnectorReadTest (full application)
- **Hand test:** 1. Make a connector of an invoker with a step item with `lifetime="3600"`. 2. Test the connector 2 times. 3. WireMock shows 1 token request. 4. The read shows `session` as `active` with `expiresAt`.
- **Size:** approximately 380 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(connectors): share the steps of parallel tests and repeat after 401
- **Criteria:** CAU-05, CAU-06
- **Read:** plan: decisions 1, 3, Risks; architecture: decisions 11, 45, 49
- **Function:** 2 parallel tests of 1 connector send 1 authentication step for a kept value. A request that gets the status code 401 with a kept value ends the connector session and repeats 1 time.
- **Tests:** AuthenticationRunTest (unit), ConnectorSessionLockTest (unit), ConnectorSessionRepeatTest (full application)
- **Hand test:** 1. Use the connector of task 3 with an active session. 2. Set WireMock to give 401 to the old token. 3. Test the connector. 4. WireMock shows 1 new token request and 2 test requests.
- **Size:** approximately 220 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(connectors): give the messages and the steps of a connector test
- **Criteria:** CAU-08, CAU-09
- **Read:** plan: decision 5, Interfaces and contracts (endpoints); architecture: decisions 19, 23, 43
- **Function:** The result of a test gives the fixed message of its reason, and the response lists each request of the test in its order. The read shows the message, but not the list.
- **Tests:** TestMessagesTest (unit), ConnectorTestStepsTest (full application)
- **Hand test:** 1. Set WireMock to give 401 to the token request. 2. Test the connector. 3. The response shows `auth-failed`, the step ID and its message. 4. `steps` lists the failed step.
- **Size:** approximately 250 lines
- **Depends on:** task 4
- **Status:** open
