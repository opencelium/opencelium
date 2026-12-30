# Connectors variables: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep a reference to a global variable in a connector
- **Criteria:** CGV-02, CGV-01 for the read. The tests of a `protected` item with a secret global variable are in task 5.
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the endpoints, the published types, the collections), Test strategy, decisions 1, 5; architecture: 3.3, 3.4, 6.9, decisions 23, 36, 40, 41, 44, 50, 63, 65
- **Function:** A make and a change of the values keep a reference to a global variable. The read shows the reference and the address that its value gives. Before task 2, a connector test and a run do not put in the value. Before task 5, a `protected` item accepts no reference. The PR corrects architecture sections 3.3 (the reader of a reference) and 3.4. It also corrects these closed specs:
  - connectors: value rule 2
  - connectors-test: rule 2 of the accepted addresses, for the value of a global variable
  - global-variables: the sentences on the use, and "Out of scope"
- **Tests:** `ConnectorReferenceTest`, `ReferenceRulesOfAConnectorTest` (unit); `ConnectorReferenceMakeIntegrationTest`, `ConnectorReferenceChangeIntegrationTest`, `ConnectorReferenceAccessIntegrationTest`, `FeatureBoundariesTest` (full application and build rule)
- **Hand test:**
  1. Make a global variable `deskUrl` with the value `https://desk.example.com`.
  2. Make a connector with `{#global.deskUrl}/api` as its `url`, and read it.
  3. Make a connector with `{#global.unknown}`, and then a connector with `{#global.deskUrl.$.host}`.
  4. Change the `url` of the first connector to `{#global.deskUrl}/api/v2`.
  5. The read shows the reference and the address of `deskUrl`. Step 3 gives 400 for each make, and step 4 gives 200.
- **Size:** approximately 450 lines. The rules without the storage have no visible result, so they stay together.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): send the value of a global variable in a connector
- **Criteria:** CGV-01, CGV-05, CGV-06. The tests with a secret global variable are in task 5.
- **Read:** plan: Interfaces and contracts (the endpoints, the published types, the fill), Test strategy, Risks; engine document: 2, 15; architecture: 3.4, decisions 41, 49, 50, 65, 69, 70, 73
- **Function:** A connector test and a run send the value of the global variable, also for an OpenCelium user without access to it. They stop with an error when the connector owner cannot use the global variable. Before task 4, the read keeps the old test result after a new value. The PR corrects architecture section 3.4 and these closed specs:
  - connectors-test: the table of the 409 codes, for `global-variable-not-usable`
  - workflows-run-start: the row and the message of `global-variable-not-usable`, and the risk of a run record
  - workflows-run: "Out of scope"
- **Tests:** `FilledConnectorTest`, `RunConnectorTest`, `RunChecksTest` (unit); `ConnectorTestReferenceIntegrationTest`, `ConnectorTestReferenceOwnerIntegrationTest`, `RunConnectorReferenceIntegrationTest`, `RunConnectorReferenceLimitIntegrationTest`, `RunValueLogTest` (full application)
- **Hand test:**
  1. Set `deskUrl` to the URL of a test server, and make a connector with `{#global.deskUrl}/api`.
  2. Run the connector test, and start a workflow with the connector.
  3. Give a second OpenCelium user `execute` on only the connector. That user runs the connector test.
  4. Set `deskUrl` to a different port, and run the connector test again.
  5. The test server gets the requests of steps 2 and 3. Step 4 gives 409 with `new-address`.
- **Size:** approximately 350 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): refuse the delete of a global variable in a connector
- **Criteria:** CGV-09
- **Read:** plan: Modules and packages, Interfaces and contracts (the endpoints, the published types), Test strategy, Risks, decision 1; architecture: 3.4, decisions 36, 41, 48, 65
- **Function:** Core keeps a global variable that a connector uses, and the response names or counts these connectors. The PR corrects architecture section 3.4 and this closed spec:
  - global-variables: "A global variable in use", with its response
- **Tests:** `GlobalVariableInConnectorIntegrationTest`, `GlobalVariableInConnectorHiddenIntegrationTest`, `GlobalVariableInUseTest`, `WorkflowLimitTest` (full application)
- **Hand test:**
  1. Make a connector with `{#global.deskUrl}`, and delete the global variable.
  2. Change the `name` of the global variable, and then give it a workflow limit.
  3. Delete the connector, and delete the global variable again.
  4. Steps 1 and 2 give 409 with the connector in `connectors`. The last delete gives 204.
- **Size:** approximately 200 lines
- **Depends on:** task 1
- **Status:** open

## Task 4: feat(core): show not-tested after a new value of a global variable
- **Criteria:** CGV-08
- **Read:** plan: Approach, Interfaces and contracts (the published types, the collections), Test strategy, Risks, decision 3; architecture: 3.4, decisions 49, 54, 65, 69
- **Function:** After a new value, the read and the list show `not-tested` for each connector with the global variable. The next connector test does its authentication steps again. The PR corrects architecture section 3.4 and these closed specs:
  - connectors-test: the reset, and the sentence on a change during a test
  - connectors-authentication: rule 5 of the connector session
- **Tests:** `StoredTestTest`, `KeptSessionTest` (unit); `ConnectorNewValueIntegrationTest`, `ConnectorNewValueDuringTestIntegrationTest`, `ConnectorSessionNewValueIntegrationTest`, `RunNewValueIntegrationTest` (full application)
- **Hand test:**
  1. Make a connector with `{#global.deskTeam}` in a header, run the connector test, and read the connector.
  2. Change only the `description` of the global variable, and read the connector.
  3. Change its `value`, and read the connector and the list.
  4. Start a workflow with the connector.
  5. Steps 1 and 2 show `ok`, and step 3 shows `not-tested`. The run sends the new value.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** open

## Task 5: feat(core): use a secret global variable in a connector
- **Criteria:** CGV-03, CGV-04. CGV-02, CGV-05 and CGV-06 for a secret global variable.
- **Read:** plan: Interfaces and contracts (the published types, the fill), Test strategy, Risks, decision 2; engine document: 2, 5; architecture: 3.4, 6.5, decisions 33, 45, 46, 49, 50, 52, 64, 73, 76
- **Function:** A `protected` item holds a reference to a secret global variable. A connector test and a run send the secret, but only to its own addresses. The PR corrects architecture section 3.4 and these closed specs:
  - connectors: the content of the document, value rule 5, read rule 3, CON-02.1, CON-07.1
  - connectors-edit: value rule 4, the kept credential, COE-08.1
  - connectors-access: the credentials, COA-03.1
  - connectors-test: the accepted addresses, and the row of `new-address`
- **Tests:** `ProtectionRulesTest`, `ReferenceRulesOfAConnectorTest`, `KeptCredentialTest`, `FilledConnectorTest` (unit); `ConnectorSecretReferenceIntegrationTest`, `ConnectorSecretAddressIntegrationTest`, `ConnectorItemAccessChangeIntegrationTest`, `RunConnectorSecretIntegrationTest`, `ConnectorSecretReferenceLogTest` (full application)
- **Hand test:**
  1. Make a secret global variable `deskApiKey` with the address of a test server.
  2. Make a connector with `{#global.deskApiKey}` in a `protected` item, read it, and run the connector test.
  3. Give `deskApiKey` a new value, run the connector test again, and start a workflow with the connector.
  4. Set `tlsCertificateCheck` of the connector to `false`.
  5. The read shows the reference. The test server gets the old API key, then the new one. Step 4 gives 400.
- **Size:** approximately 350 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(core): accept a new address in the connectors of the sender
- **Criteria:** CGV-07
- **Read:** plan: Modules and packages, Interfaces and contracts (the endpoints, the published types, the accepted addresses), Test strategy, Risks, decisions 1, 4; architecture: 3.4, decisions 40, 41, 44, 50, 60, 65, 67
- **Function:** With `acceptAddresses`, the change of a global variable accepts its new address in the connectors of the sender. The response shows each connector that waits. The PR corrects architecture section 3.4, also for the invoker storage, and these closed specs:
  - global-variables: "The change"
  - connectors-test: rule 4 of the accepted addresses
- **Tests:** `NewAddressTest`, `ChangeBodyTest` (unit); `AcceptAddressesIntegrationTest`, `WaitingConnectorsIntegrationTest`, `AcceptAddressesInvokerChangeIntegrationTest`, `AcceptAddressesFailureIntegrationTest`, `AcceptAddressesRaceIntegrationTest` (full application)
- **Hand test:**
  1. Make 2 connectors with `{#global.deskUrl}`. A second OpenCelium user with `execute` on `deskUrl` makes 1 more.
  2. Set `deskUrl` to the URL of a different test server, with `acceptAddresses` as `true`.
  3. Run the connector test of the 3 connectors.
  4. Set `deskUrl` to a third URL, without `acceptAddresses`.
  5. In step 3, 2 tests are `ok` and 1 gives `new-address`. `waiting` counts 1 connector, then names 2 more.
- **Size:** approximately 400 lines
- **Depends on:** task 5
- **Status:** open
