# Users delete: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): delete an OpenCelium user
- **Criteria:** USD-01, USD-02, USD-06, USD-07, USD-08
- **Read:** plan: Approach, Modules and packages, decisions 1, 2, Interfaces and contracts, Risks; architecture: 3.4, decisions 18, 34, 36, 42, 56
- **Function:** A tenant admin deletes an OpenCelium user, and its sessions, TOTP data and icon go with it. The resources of the deleted OpenCelium user keep its user ID as owner until tasks 2 and 3, and the tenant admin keeps Admin on them. The PR adds the record of decisions 1 to 4 to section 7 and the 3 names to the writing guide.
- **Tests:** UserDeleteIntegrationTest, UserDeleteRefusalIntegrationTest, UserDeleteRaceIntegrationTest, UserDeleteCloudTest (full application, `core.user.admin`); StoredTenantAdminTest (unit, `core.authz`)
- **Hand test:** 1. Start core on a scratch MongoDB, log in as the admin, and make OpenCelium user B. 2. Log in as B, set its icon, and keep its refresh token. 3. As the admin, delete B; expect 204 and 1 log line with 3 usernames. 4. Refresh with the token of B, then log in as B; expect 401 and the unknown-username error. 5. As the admin, delete `me`; expect 400, and the user list still shows the admin.
- **Size:** approximately 440 lines. The plan names no seam inside the delete: the delete mark and the second ask of the rule must come with the first write.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): move the invokers of a deleted OpenCelium user
- **Criteria:** USD-03, USD-04, USD-05. The tests of the invokers are in this task; the tests of the connectors are in task 3.
- **Read:** plan: decisions 1, 5, Interfaces and contracts; architecture: decisions 15, 36, 40, 41, 47
- **Function:** After a delete, the new owner owns each invoker of the deleted OpenCelium user, with a numbered name when its own invoker has the name. No invoker keeps an ACL entry for the deleted OpenCelium user.
- **Tests:** InvokerMoveIntegrationTest (full application, `core.invoker.store`)
- **Hand test:** 1. Make OpenCelium users B and C, and upload an invoker `GitHub` as each of them. 2. As B, upload a second invoker and share it with C at Edit. 3. As the admin, delete B with `newOwner` C. 4. As C, list the invokers; expect `GitHub` and `GitHub_2` as owner, and no ACL entry.
- **Size:** approximately 220 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): move the connectors of a deleted OpenCelium user
- **Criteria:** USD-03, USD-04, USD-05. This task has the tests of the connectors, also of USD-04 item 3 and USD-05 item 1.
- **Read:** plan: decisions 1, 3, 5, Interfaces and contracts; architecture: decisions 41, 44, 45, 46, 48, 50, 52, 54
- **Function:** After a delete, the new owner owns each connector of the deleted OpenCelium user, with its test result and its connector session. The new owner must give each kept credential again before a change of a value.
- **Tests:** ConnectorMoveIntegrationTest (full application, `core.connector.store`); ChangeRulesTest (unit, `core.connector.values`); ConnectorNamesTest (unit, `core.connector.store`)
- **Hand test:** 1. As B, make a connector with a protected value; as C, make a connector with the same name. 2. As the admin, delete B with `newOwner` C. 3. As C, list the connectors; expect the moved connector with the name and `_2`. 4. As C, change a public value without the kept credential; expect the kept-credential refusal. 5. Change it with the kept credential, then change a value without it; expect 200 each time.
- **Size:** approximately 250 lines
- **Depends on:** task 1
- **Status:** open

## Task 4: feat(core): refuse a deleted sender at a request that keeps data
- **Criteria:** USD-09
- **Read:** plan: Modules and packages, decisions 2, 4; architecture: decisions 18, 22, 42, 55, 56
- **Function:** A valid session JWT of a deleted OpenCelium user gets the status code 401 at each request that keeps data for the sender. Each other request accepts the session JWT until it expires.
- **Tests:** DeletedSenderIntegrationTest (full application, `core.authz`); MemberTest (unit, `core.authz`)
- **Hand test:** 1. Make OpenCelium user B with the role `MEMBER`, log in as B, and keep its session JWT. 2. As the admin, delete B. 3. With the session JWT of B, upload an invoker and make a connector; expect 401 each time. 4. With the same session JWT, set its icon and start a TOTP setup; expect 401 each time.
- **Size:** approximately 150 lines
- **Depends on:** task 1
- **Status:** open
