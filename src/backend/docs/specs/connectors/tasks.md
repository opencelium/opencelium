# Connectors: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): make a connector with its secret values
- **Criteria:** CON-01, CON-02, CON-03, CON-04, CON-05, CON-06. **Status:** done

## Task 2: feat(core): read 1 connector with its masked values
- **Criteria:** CON-06, CON-07, CON-08
- **Read:** plan: Interfaces and contracts, Risks, decision 1; architecture: decisions 40, 41
- **Function:** `GET /api/connectors/{key}` gives 1 connector with its `ETag` to its owner and to the tenant admin. For each other OpenCelium user, the connector does not exist.
- **Tests:** ConnectorReadTest (full application), ConnectorValuesTest (unit, more cases)
- **Hand test:** 1. Log in as the default admin, and as a second OpenCelium user through LDAP. 2. As the second user, make a connector with 1 `protected` value. 3. As the second user, read it: expect `****` and the header `ETag` with the value `"1"`. 4. As the admin, read it: expect 200. 5. As the second user, read a connector of the admin: expect the 404 of an unknown connector key.
- **Size:** approximately 200 lines
- **Depends on:** task 1
- **Status:** in work

## Task 3: feat(core): list the connectors
- **Criteria:** CON-09
- **Read:** plan: Interfaces and contracts; architecture: decision 41
- **Function:** `GET /api/connectors` gives the connectors of the sender, without pages.
- **Tests:** ConnectorListTest (full application)
- **Hand test:** 1. Log in as the default admin, and as a second OpenCelium user through LDAP. 2. As the admin, make the connectors `beta` and `Alpha`. 3. As the second user, make the connector `alpha`. 4. As the admin, send `GET /api/connectors`. 5. Expect only `Alpha`, then `beta`, each with the owner `admin`.
- **Size:** approximately 150 lines
- **Depends on:** task 1
- **Status:** open
