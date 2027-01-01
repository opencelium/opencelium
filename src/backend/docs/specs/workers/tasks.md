# Workers: the worker list: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): connect to RabbitMQ and show the connection state
- **Criteria:** WKR-05 for the list, WKR-06 for core without `certificate-refused`, WKR-07.3 for core, WKR-09.3
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the connection, the endpoints, the settings), Test strategy, Risks, decisions 1, 2, 4, 7; architecture: 3.3, 3.4, 6.4, 6.8, 6.9, decisions 4, 13, 19, 20, 22, 24, 30, 66, 86
- **Function:** An admin sets the broker connection, and `GET /api/workers` shows its state. Until task 2, the connection has no TLS, `broker.port` keeps its default, and the list and the application log have the warning. The PR corrects architecture 6.8 and 6.9 with decision 86, CONTRIBUTING 2, 8 and 9, the settings-and-secrets spec, and the script of the full build.
- **Tests:** `AmqpConnectionTest` with RabbitMQ, `BuildRulesTest` (unit); `BrokerConnectionIntegrationTest`, `WorkersEndpointTest`, `BrokerPasswordAddressTest`, `AmqpClientVersionTest` (full application)
- **Hand test:**
  1. Start RabbitMQ in Docker, and start `oc-app.jar`. Read `GET /api/workers`.
  2. Set `broker.host`, `broker.username` and `broker.password`. Read the list after 10 seconds.
  3. Set an incorrect password. Then set the correct password, and stop and start RabbitMQ.
  4. Change only `broker.host`, without the password.
  5. The states are `not-set`, `connected` with a warning, `login-refused`, `not-reachable` and `connected`. Step 4 gets 400.
- **Size:** approximately 450 lines. The only seam is the rule on the password, and core must not send a password before this rule exists.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): protect the broker connection with TLS
- **Criteria:** WKR-06 for `certificate-refused`, WKR-07 for core, WKR-09.3 for `broker.tls`
- **Read:** plan: Modules and packages, Interfaces and contracts (the settings, the endpoints), Test strategy (the TLS relay), Risks; architecture: 3.3, 6.4, 6.9, decisions 13, 24, 30, 86
- **Function:** Core connects with TLS by default, also with the CA certificate of a company. An admin can set TLS off.
- **Tests:** `TlsContextTest`, `AmqpConnectionTlsTest` with RabbitMQ and the TLS relay, `SettingTypeTest` (unit); `BrokerTlsIntegrationTest`, `BrokerPasswordAddressTest`, `SettingsEndpointTest` (full application)
- **Hand test:**
  1. Start RabbitMQ in Docker, with TLS and a certificate of your own CA.
  2. Set the broker connection without `broker.ca-certificate`. Read the list.
  3. Set `broker.ca-certificate`. Read the list.
  4. Set `broker.tls` to `false`, with the password. Read the list and the log.
  5. The states are `certificate-refused`, `connected`, and `connected` with a warning.
- **Size:** approximately 250 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(worker): connect a worker to RabbitMQ
- **Criteria:** WKR-06.1, WKR-06.2 and WKR-07 for the worker
- **Read:** plan: Modules and packages, Interfaces and contracts (the bootstrap properties), Test strategy (the start of the worker, the logs), decisions 2, 6; architecture: 3.3, 3.5, 6.4, decisions 9, 13, 26, 86
- **Function:** A worker starts with its own properties and its env file, and its application log shows the state of the broker connection. It opens no HTTP port. The PR corrects the port in CONTRIBUTING 2.
- **Tests:** `WorkerPropertiesTest`, `WorkerDefaultsTest`, `BuildRulesTest` (unit); `WorkerStartTest`, `WorkerBrokerConnectionTest`, `AmqpClientVersionTest` (full application)
- **Hand test:**
  1. Start `oc-worker.jar` without a property.
  2. Set `spring.rabbitmq.host` in the yml file and the login in the env file. Start the worker.
  3. Stop RabbitMQ, and start it again.
  4. Set `spring.rabbitmq.ssl.verify-hostname` to `false`. Start the worker.
  5. Steps 1 and 4 stop and name the property. The log shows each connection and the cause of each failure.
- **Size:** approximately 300 lines
- **Depends on:** task 2, and a `refactor` PR outside this list that moves the code of decision 6 to `execution.host`
- **Status:** open

## Task 4: feat(worker): send a signed heartbeat
- **Criteria:** WKR-09.2 for the worker. Task 5 has the tests of the list.
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the names on the broker, the messages, the keys of a worker, the files in the data directory), Test strategy (the key file), decision 5; architecture: 3.2, 3.3, 6.2, 6.5, 6.9, decisions 77, 79
- **Function:** A worker makes its key pairs at its first start and sends its heartbeat to RabbitMQ. Its application log shows the worker ID.
- **Tests:** `HeartbeatMessageTest`, `WorkerKeysTest`, `WorkerKeyFileTest`, `HeartbeatNumberTest`, `HeartbeatSenderTest` (unit); `WorkerHeartbeatTest` (full application)
- **Hand test:**
  1. In the management page of RabbitMQ, bind a test queue to `opencelium.heartbeats`.
  2. Start the worker, and read 2 messages of the test queue.
  3. Start the worker again, and read 1 message.
  4. Read the permissions of `worker.keys`.
  5. The messages have the same public keys, a higher number and no private key. Only the owner can read the file.
- **Size:** approximately 400 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): list the new workers
- **Criteria:** WKR-01 without the add, WKR-09
- **Read:** plan: Approach, Interfaces and contracts (the names on the broker, the check of a heartbeat, the endpoints, the collection), Test strategy (the limits, the logs), Risks, decision 3; architecture: 3.4, 6.6, 6.9, decisions 20, 22, 36
- **Function:** Each worker with a correct heartbeat shows in the list as `new`, in each core instance. Core ignores a false heartbeat. The PR corrects architecture 6.9.
- **Tests:** `HeartbeatCheckTest`, `HeartbeatReaderTest`, `BuildRulesTest` (unit); `WorkerListIntegrationTest`, `WorkerListInstancesTest`, `FalseHeartbeatIntegrationTest`, `NewWorkerLimitTest`, `WorkersEndpointTest` (full application)
- **Hand test:**
  1. Start core and 2 workers with the same name and 2 data directories.
  2. Read `GET /api/workers`.
  3. In the management page of RabbitMQ, publish a copy of a heartbeat with another name.
  4. Read the list again.
  5. The list has 2 entries with the state `new`, the version and the time. The false name does not show.
- **Size:** approximately 400 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(core): add and remove a worker
- **Criteria:** WKR-01.2 for the add, WKR-02, WKR-03, WKR-04, WKR-05 for the add and the remove, WKR-08
- **Read:** plan: Approach, Interfaces and contracts (the names on the broker, the messages, the public key of core, the endpoints), Test strategy, decisions 3, 8; engine document: 2, 14; architecture: 3.3, 3.4, 6.9, decisions 9, 22, 36, 66, 77
- **Function:** An admin adds a worker, sees if it is `online` or `not-reachable`, and removes it. A worker accepts only its first core.
- **Tests:** `KeptCoreKeyTest`, `WorkerStateTest` (unit); `WorkerAddIntegrationTest`, `WorkerStateIntegrationTest`, `WorkerRemoveIntegrationTest`, `WorkerOfAnotherCoreTest`, `WorkersEndpointTest` (full application)
- **Hand test:**
  1. Add the worker, wait 20 seconds, and read the list.
  2. Stop the worker, wait 30 seconds, and read the list. Start it again.
  3. Connect a second core with its own database to the same RabbitMQ. Add the worker there.
  4. Remove the worker in the first core.
  5. The states are `online`, `not-reachable` and `online`. Core 2 shows `not-reachable`. After step 4, the worker is `new`.
- **Size:** approximately 400 lines
- **Depends on:** task 5
- **Status:** open
