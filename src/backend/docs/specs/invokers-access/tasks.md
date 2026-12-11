# Invokers access: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

The hand tests use 2 OpenCelium users: the admin of the setup, and an LDAP OpenCelium user without a role.

## Task 1: feat(invoker): show the owner and the ACL entries of an invoker
- **Criteria:** IVA-09 (the owner; the entries in task 2), IVA-06 (sub-item 2)
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, decisions 1, 2, 3, 5; architecture: 3.2, 3.4, 6.7, decisions 7, 22, 23
- **Function:** `GET /api/invokers/{key}/access` gives the owner and the ACL entries to an OpenCelium user with `admin`. The PR also adds the new record of section 7, its changes to sections 3.1, 3.2 and 3.4.
- **Tests:** AccessLevelTest, AccessRuleTest (unit, common), ResourceAccessTest (unit, core), InvokerAccessReadIntegrationTest (full application)
- **Hand test:** 1. Start core and log in as the admin and as the LDAP OpenCelium user. 2. As the admin, upload an invoker file. 3. As the admin, send `GET /api/invokers/{key}/access`. 4. As the LDAP OpenCelium user, send the same request. 5. Expected: step 3 gives the owner and no entries; step 4 gives 404.
- **Size:** approximately 300 lines
- **Depends on:** nothing
- **Status:** open

## Task 2: feat(invoker): share an invoker with 1 OpenCelium user
- **Criteria:** IVA-02 (sub-item 1 in task 3), IVA-04, IVA-09, IVA-01 (sub-items 2 and 3; the rest in task 5)
- **Read:** plan: Interfaces and contracts, Risks, decisions 3, 4; architecture: 6.3, decisions 15, 19, 23
- **Function:** An OpenCelium user with `admin` sets, changes and removes the ACL entry of 1 OpenCelium user through `PUT /api/invokers/{key}/access`. Each change writes 1 log line.
- **Tests:** UsernameLookupIntegrationTest (full application), AccessRequestTest (unit), InvokerShareIntegrationTest (full application), InvokerShareRaceIntegrationTest (full application)
- **Hand test:** 1. Use the setup of task 1. 2. As the admin, share the invoker with the LDAP OpenCelium user at `edit`, then at `view`. 3. As the admin, share it with the username `admin`. 4. As the LDAP OpenCelium user, send `GET /api/invokers/{key}/access`. 5. Expected: step 2 gives 1 entry `view` and 2 log lines; step 3 gives 400; step 4 gives 403.
- **Size:** approximately 400 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(invoker): read and list the invokers that others share
- **Criteria:** IVA-05 (sub-item 2 in task 4), IVA-06 (sub-item 3 in task 5), IVA-02 (sub-item 1)
- **Read:** plan: Interfaces and contracts, Test strategy, Risks, decisions 1, 2; architecture: decisions 16, 40
- **Function:** The list, the read and the download give an invoker to each OpenCelium user with an ACL entry. Each list item shows the owner and the access level of the OpenCelium user.
- **Tests:** ResourceAccessTest (unit), InvokerAccessCasesIntegrationTest, SharedInvokerReadIntegrationTest (full application), and the existing list, read and download tests
- **Hand test:** 1. Use the setup of task 2, with the entry `view`. 2. As the LDAP OpenCelium user, list the invokers and read the invoker. 3. As the admin, set the level `none` for the LDAP OpenCelium user. 4. As the LDAP OpenCelium user, read the invoker again. 5. Expected: step 2 shows the item with `access` `view`; step 4 gives 404.
- **Size:** approximately 300 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(invoker): share an invoker with each OpenCelium user of the tenant
- **Criteria:** IVA-03, IVA-05 (sub-item 2)
- **Read:** plan: Interfaces and contracts, decisions 1, 2, 5; architecture: decision 7
- **Function:** An ACL entry for all OpenCelium users of the tenant gives its access level to each of them, also to an OpenCelium user that core adds later.
- **Tests:** AccessRuleTest (unit, common), AccessRequestTest (unit, core), InvokerShareEveryoneIntegrationTest (full application)
- **Hand test:** 1. Use the setup of task 1, without an ACL entry. 2. As the admin, share the invoker with `everyone` at `view`. 3. As the LDAP OpenCelium user, list the invokers and read the invoker. 4. As the admin, share it with `everyone` at `admin`. 5. Expected: step 3 gives the item with `access` `view`; step 4 gives 400.
- **Size:** approximately 150 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(invoker): change and delete the invokers that others share
- **Criteria:** IVA-01, IVA-06 (sub-item 3), IVA-07
- **Read:** plan: Modules and packages, Interfaces and contracts, Risks, decision 3; architecture: decisions 23, 40
- **Function:** An OpenCelium user with `edit` changes a shared invoker, and an OpenCelium user with `delete` deletes it. A lower access level gets 403, and the delete of a list names the refused invoker keys.
- **Tests:** SharedInvokerChangeIntegrationTest, SharedInvokerDeleteIntegrationTest (full application), and the existing change and delete tests
- **Hand test:** 1. Use the setup of task 2, with the entry `edit`. 2. As the LDAP OpenCelium user, read the invoker, then send `PATCH` with a new description and the `ETag`. 3. As the LDAP OpenCelium user, delete the invoker. 4. As the admin, set `view`; then repeat step 2 with an old `ETag`. 5. Expected: step 2 gives 200; steps 3 and 4 give 403 `access-denied`.
- **Size:** approximately 350 lines
- **Depends on:** task 3
- **Status:** open

## Task 6: feat(invoker): give the tenant admin each invoker of the tenant
- **Criteria:** IVA-08
- **Read:** plan: Interfaces and contracts, Risks; architecture: 6.7, decision 22
- **Function:** In the self-host mode, an OpenCelium user with the role `ADMIN` has `admin` on each invoker and lists each invoker with `all=true`. Another OpenCelium user gets 403 for `all=true`.
- **Tests:** TenantAdminTest, ResourceAccessTest (unit), TenantAdminInvokersIntegrationTest (full application), and each existing test with an `ADMIN` user as a second owner
- **Hand test:** 1. Use the setup of task 1. 2. As the LDAP OpenCelium user, upload an invoker file. 3. As the admin, list the invokers without and with `all=true`, then read the new invoker. 4. As the LDAP OpenCelium user, list with `all=true`. 5. Expected: step 3 shows the new invoker only with `all=true`, and the read gives 200; step 4 gives 403.
- **Size:** approximately 200 lines
- **Depends on:** task 3
- **Status:** open
