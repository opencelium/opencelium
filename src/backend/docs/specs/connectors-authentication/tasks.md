# Connectors authentication: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(connectors): send the computed items in a connector test
- **Criteria:** CAU-01. **Status:** done

## Task 2: feat(connectors): send the authentication steps in a connector test
- **Criteria:** CAU-02, CAU-07. **Status:** done

## Task 3: feat(connectors): keep the connector session of a step item with a lifetime
- **Criteria:** CAU-03, CAU-04. **Status:** done

## Task 4: feat(connectors): share the steps of parallel tests and repeat after 401
- **Criteria:** CAU-05, CAU-06
- **Read:** plan: decisions 1, 3, Risks; architecture: decisions 11, 45, 49
- **Function:** 2 parallel tests of 1 connector send 1 authentication step for a kept value. A request that gets the status code 401 with a kept value ends the connector session and repeats 1 time.
- **Tests:** AuthenticationRunTest (unit), ConnectorSessionLockTest (unit), ConnectorSessionRepeatTest (full application)
- **Hand test:** 1. Use the connector of task 3 with an active session. 2. Set WireMock to give 401 to the old token. 3. Test the connector. 4. WireMock shows 1 new token request and 2 test requests.
- **Size:** approximately 220 lines
- **Depends on:** task 3
- **Status:** in work

## Task 5: feat(connectors): give the messages and the steps of a connector test
- **Criteria:** CAU-08, CAU-09
- **Read:** plan: decision 5, Interfaces and contracts (endpoints); architecture: decisions 19, 23, 43
- **Function:** The result of a test gives the fixed message of its reason, and the response lists each request of the test in its order. The read shows the message, but not the list.
- **Tests:** TestMessagesTest (unit), ConnectorTestStepsTest (full application)
- **Hand test:** 1. Set WireMock to give 401 to the token request. 2. Test the connector. 3. The response shows `auth-failed`, the step ID and its message. 4. `steps` lists the failed step.
- **Size:** approximately 250 lines
- **Depends on:** task 4
- **Status:** open
