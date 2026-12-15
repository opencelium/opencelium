# Connectors: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): make a connector with its secret values
- **Criteria:** CON-01, CON-02, CON-03, CON-04, CON-05, CON-06. The test of CON-06 item 2 is written in task 2.
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, Test strategy, Risks, Definition of done, decisions 1, 2, 3, 4; architecture: 3.4, 6.4, 6.5, decisions 15, 16, 19, 23, 33, 36, 40, 41, 43
- **Function:** `POST /api/connectors` makes a connector from an invoker and gives its read form. The secret storage keeps each `protected` value, and a refused make keeps nothing.
- **Tests:** ConnectorValuesTest (unit), ConnectorServiceTest (unit), ConnectorControllerTest (slice), ConnectorMakeTest (full application), FeatureBoundariesTest (unit, 1 more limit), PlaceholderTextTest (unit, more cases)
- **Hand test:** 1. Start core on a scratch MongoDB and log in as the default admin. 2. Upload an invoker with a `public`, a `protected` and a `private` item. 3. Send `POST /api/connectors` with a `protected` value and `tlsCertificateCheck` set to `false`: expect 201 with `****`. 4. Send the same body again: expect 409. 5. Expect 1 warning in the log, and only a secret reference in the `connectors` document.
- **Size:** approximately 700 lines. The service of decision 1, the value rules and the secret writes have no other first user, so no seam of the plan gives a hand test.
- **Depends on:** nothing
- **Status:** open

## Task 2: feat(core): read 1 connector with its masked values
- **Criteria:** CON-06, CON-07, CON-08
- **Read:** plan: Interfaces and contracts, Risks, decision 1; architecture: decisions 40, 41
- **Function:** `GET /api/connectors/{key}` gives 1 connector with its `ETag` to its owner and to the tenant admin. For each other OpenCelium user, the connector does not exist.
- **Tests:** ConnectorReadTest (full application), ConnectorValuesTest (unit, more cases)
- **Hand test:** 1. Log in as the default admin, and as a second OpenCelium user through LDAP. 2. As the second user, make a connector with 1 `protected` value. 3. As the second user, read it: expect `****` and the header `ETag` with the value `"1"`. 4. As the admin, read it: expect 200. 5. As the second user, read a connector of the admin: expect the 404 of an unknown connector key.
- **Size:** approximately 200 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): list the connectors
- **Criteria:** CON-09
- **Read:** plan: Interfaces and contracts; architecture: decision 41
- **Function:** `GET /api/connectors` gives the connectors of the sender, without pages.
- **Tests:** ConnectorListTest (full application)
- **Hand test:** 1. Log in as the default admin, and as a second OpenCelium user through LDAP. 2. As the admin, make the connectors `beta` and `Alpha`. 3. As the second user, make the connector `alpha`. 4. As the admin, send `GET /api/connectors`. 5. Expect only `Alpha`, then `beta`, each with the owner `admin`.
- **Size:** approximately 150 lines
- **Depends on:** task 1
- **Status:** open
