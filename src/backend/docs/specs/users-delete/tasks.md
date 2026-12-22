# Users delete: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): delete an OpenCelium user
- **Criteria:** USD-01, USD-02, USD-06, USD-07, USD-08. **Status:** done

## Task 2: feat(core): move the invokers of a deleted OpenCelium user
- **Criteria:** USD-03, USD-04, USD-05. **Status:** done

## Task 3: feat(core): move the connectors of a deleted OpenCelium user
- **Criteria:** USD-03, USD-04, USD-05. This task has the tests of the connectors, also of USD-04 item 3 and USD-05 item 1.
- **Read:** plan: decisions 1, 3, 5, Interfaces and contracts; architecture: decisions 41, 44, 45, 46, 48, 50, 52, 54
- **Function:** After a delete, the new owner owns each connector of the deleted OpenCelium user, with its test result and its connector session. The new owner must give each kept credential again before a change of a value.
- **Tests:** ConnectorMoveIntegrationTest (full application, `core.connector.store`); ChangeRulesTest (unit, `core.connector.values`); ConnectorNamesTest (unit, `core.connector.store`)
- **Hand test:** 1. As B, make a connector with a protected value; as C, make a connector with the same name. 2. As the admin, delete B with `newOwner` C. 3. As C, list the connectors; expect the moved connector with the name and `_2`. 4. As C, change a public value without the kept credential; expect the kept-credential refusal. 5. Change it with the kept credential, then change a value without it; expect 200 each time.
- **Size:** approximately 250 lines
- **Depends on:** task 1
- **Status:** in work

## Task 4: feat(core): refuse a deleted sender at a request that keeps data
- **Criteria:** USD-09
- **Read:** plan: Modules and packages, decisions 2, 4; architecture: decisions 18, 22, 42, 55, 56
- **Function:** A valid session JWT of a deleted OpenCelium user gets the status code 401 at each request that keeps data for the sender. Each other request accepts the session JWT until it expires.
- **Tests:** DeletedSenderIntegrationTest (full application, `core.authz`); MemberTest (unit, `core.authz`)
- **Hand test:** 1. Make OpenCelium user B with the role `MEMBER`, log in as B, and keep its session JWT. 2. As the admin, delete B. 3. With the session JWT of B, upload an invoker and make a connector; expect 401 each time. 4. With the same session JWT, set its icon and start a TOTP setup; expect 401 each time.
- **Size:** approximately 150 lines
- **Depends on:** task 1
- **Status:** open
