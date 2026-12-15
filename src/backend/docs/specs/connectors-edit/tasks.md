# Connectors edit: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): change the fields of a connector
- **Criteria:** COE-01, COE-02, COE-05, COE-09. This task writes the tests of COE-05 and COE-09 for the change of the fields.
- **Read:** plan: Modules and packages, decisions 3, 4, Interfaces and contracts; architecture: 3.4, decisions 40, 41, 43
- **Function:** The owner or the tenant admin changes the name, the description or the time limit of a connector with `If-Match`. The response has the read form and the next `ETag`.
- **Tests:** ConnectorFieldsChangeTest (full application), ConnectorEditControllerTest (slice), FieldsChangeBodyTest (unit)
- **Hand test:** 1. Start core with a scratch database, and log in as the admin. 2. Make a connector, read it, and note its `ETag`. 3. Send `PATCH /api/connectors/{key}` with a new name and that `ETag`: 200 and a new `ETag`. 4. Send the same request again: 412. 5. Send it without `If-Match`: 428.
- **Size:** approximately 300 lines
- **Depends on:** the refactoring PR that moves the types of plan decisions 3 and 4, outside this list (CONTRIBUTING.md, section 5.3)
- **Status:** in work

## Task 2: feat(core): change the values of a connector
- **Criteria:** COE-03, COE-04, COE-05, COE-09. This task writes the tests of COE-05 and COE-09 for the change of the values.
- **Read:** plan: Approach, Modules and packages, decisions 1, 2, 5, Interfaces and contracts, Risks; architecture: 6.4, 6.5, decisions 13, 24, 30, 33, 44, 45
- **Function:** The owner or the tenant admin changes the values and `tlsCertificateCheck` of a connector, and the secret storage keeps only the current secrets. The PR adds the record of plan decision 1.
- **Tests:** ChangeRulesTest (unit), KeptCredentialTest (unit), ConnectorServiceTest (unit), ConnectorValuesChangeTest (full application)
- **Hand test:** 1. As a second OpenCelium user, make a connector with a protected token. 2. As the admin, change a public value without the token: 400 names the token item. 3. Send the same change with a new token: 200. 4. Count the secrets of the tenant in `tenant_secrets`: the old secret is gone. 5. Read the connector: the token shows `****`.
- **Size:** approximately 400 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): delete one connector or a list of connectors
- **Criteria:** COE-06, COE-09. This task writes the tests of COE-09 for the 2 deletes.
- **Read:** plan: decisions 1, 2, Interfaces and contracts, Risks; architecture: 3.4, decisions 41, 45
- **Function:** The owner or the tenant admin deletes 1 connector or a list of connectors, and the secret storage keeps no secret of them.
- **Tests:** ConnectorDeleteTest (full application), DeleteRequestTest (unit), ConnectorServiceTest (unit)
- **Hand test:** 1. Make 2 connectors, each with a protected value. 2. Delete the first with `DELETE /api/connectors/{key}`: 204. 3. Send `POST /api/connectors/delete` with the second key and an unknown key: 404, and the second connector stays. 4. Send it with the second key only: 204. 5. Read the 2 connectors: 404, and `tenant_secrets` holds none of their secrets.
- **Size:** approximately 250 lines
- **Depends on:** task 1
- **Status:** open

## Task 4: feat(core): refuse the delete of an invoker that a connector uses
- **Criteria:** COE-07, COE-08
- **Read:** plan: Approach, Modules and packages, decision 6, Interfaces and contracts; architecture: 3.4, decisions 23, 36, 41, 44
- **Function:** The delete of an invoker that a connector uses gets 409 with the invoker key, and core deletes nothing. The PR adds the record of the invoker in use and the text of section 3.4.
- **Tests:** InvokerInUseIntegrationTest (full application), ConnectorInvokerChangeTest (full application), the build test of the feature boundaries (unit)
- **Hand test:** 1. Upload an invoker and make a connector of it. 2. Send `DELETE /api/invokers/{key}`: 409 with `invoker-in-use` and the invoker key. 3. Upload the invoker again with `replace=true` and a new required item. 4. Read the connector: `missing` names the new item. 5. Delete the connector, then the invoker: 204.
- **Size:** approximately 150 lines
- **Depends on:** task 3
- **Status:** open
