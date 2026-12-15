# Connectors access: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): share a connector with other OpenCelium users
- **Criteria:** COA-01, COA-02, COA-03, COA-04, COA-05, COA-08, COA-09. The test of COA-03, item 3, is in task 2.
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, Test strategy, decisions 1, 2; architecture: 3.4, decisions 23, 40, 41, 44, 46, 47
- **Function:** The owner and each OpenCelium user with `admin` read and change the ACL entries of a connector through the 2 access endpoints. A shared OpenCelium user then reads, changes, deletes or shares the connector by its access level.
- **Tests:** ConnectorAccessIntegrationTest (full application), ConnectorSharedUseIntegrationTest (full application), ConnectorAccessControllerTest (slice), AccessRequestTest of `core.share` with `execute` (unit)
- **Hand test:** 1. Log in as the admin and as a second local OpenCelium user, Ben. 2. As the admin, make an invoker and a connector. 3. Share the connector with Ben at `execute`; the access read shows Ben. 4. As Ben, read the connector; each kept credential shows `****`. 5. As Ben, change the fields; the status code is 403.
- **Size:** the 2 access endpoints with their API descriptions, and the contract implementation of the part `store`. The other connector endpoints get tests only.
- **Depends on:** the refactoring PR of the plan, section "Modules and packages"
- **Status:** in work

## Task 2: feat(core): show the access level in the list of the connectors
- **Criteria:** COA-03, COA-06, COA-07
- **Read:** plan: Interfaces and contracts, Test strategy; architecture: 3.4, decisions 22, 41
- **Function:** Each list entry of the connector list shows the access level of the sender. The tenant admin gets each connector of the tenant with `all=true`.
- **Tests:** ConnectorListTest (full application), ConnectorListAllIntegrationTest (full application)
- **Hand test:** 1. As the admin, share a connector with all OpenCelium users at `view`. 2. As Ben, list the connectors; the entry shows `view`. 3. As Ben, list with `all=true`; the status code is 403. 4. As the admin, list with `all=true`; each connector shows `admin`.
- **Size:** the field `access` of a list entry, and the list endpoint with `all=true` and the rule "tenant admin"
- **Depends on:** task 1
- **Status:** open
