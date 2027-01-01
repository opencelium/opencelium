# Workers: the worker list: the plan

## Approach
1 building block in `execution` holds the connection to RabbitMQ for core and for the worker. It connects again after each failure, and it gives the cause. Core gives it the values of the settings, and the worker gives it the values of its properties. A worker signs each heartbeat with its own private key and publishes it to 1 exchange. Each installation has 1 queue for these heartbeats, and 1 core instance at a time reads it. Core examines the signature and writes the heartbeat into the `workers` collection. Core calculates the state of a worker at each read of the list. When a heartbeat of an added worker does not name the public key of core, core answers with this key. The worker keeps the key and sends its next heartbeat immediately.

## Modules and packages

| Package | Change |
|---|---|
| `common.transport` | The 2 messages: the heartbeat, and the public key of core |
| `execution.transport.amqp` (new) | The connection to RabbitMQ, its state, and the names of the exchanges and the queues |
| `execution.secrets` | The 2 key pairs of a worker and their file, the signature of a heartbeat and its check, the TLS context |
| `execution.heartbeat` (new) | The worker side: the heartbeat, its number, and the public key of core that the worker keeps |
| `execution.host` (new) | The code that a host application needs before Spring: the env file, the data directory, the start errors |
| `core.workers.broker` (new) | The `broker` settings, and the connection of core with their values |
| `core.workers.list` (new) | The entries, the reader of the heartbeats, the add, the remove, the endpoints |
| `core.settings` | A type for a certificate, the address of a secret setting, and 2 new reads |
| `core.secrets.keys` | The public key of core as bytes, for `core.workers` only |
| `worker` | Its properties, the beans, and no web server |

The module `worker` holds the wiring only (architecture 3.5). Thus its heartbeat is in `execution`, and the tests of core use the real worker side. Only `worker` makes the bean of the heartbeat, so core does not send one. `core.workers` gets each key as bytes, and `execution.secrets` makes the TLS context with a key store. Thus build rule 2 of architecture 6.9 holds. `core.dispatch` can use `core.workers`, never the reverse.

In the monolith, `broker.host` has no value. Core then makes no connection, and the state is `not-set`.

## Decisions

1. **The place of the connection.** Which package holds it? Options: (a) `execution.transport.amqp`, next to the local transport. (b) its own package `execution.broker`. Recommended: (a), because the transport of the runs uses the same connection. This closes the open decision "Where the `amqp` transport goes". Candidate for section 7: decision 86, with plan decision 2.
   Held by: build. A new rule permits the RabbitMQ library only in this package, for `core`, `execution` and `worker`.
2. **The library.** Options: (a) the Java client of RabbitMQ, `com.rabbitmq:amqp-client`, with our own version 5.39.0 in the root build file. (b) this client with version 5.30.0 of Spring Boot. (c) Spring AMQP on top of the client. Recommended: (a). Version 5.30.0 has 11 published vulnerabilities, and 5.38.0 is the first version without one. Spring AMQP expects fixed values at the start, but an admin changes the settings at runtime. The license is Apache 2.0.
   Held by: a test of core and a test of the worker, which refuse a version before 5.38.0.
3. **The queue of the heartbeats.** Options: (a) 1 queue for each installation. (b) 1 queue for all installations on the broker. (c) 1 queue for each core instance. Recommended: (a). With (b), 2 installations on 1 broker take the heartbeats from each other. With (c), each core instance writes the same heartbeat into the database.
   Held by: test WKR-08 with 2 installations on 1 virtual host.
4. **A changed setting.** How does core find a new broker setting? Options: (a) core reads the settings every 5 seconds, and it connects again after a difference. (b) the change notifications of the settings service. Recommended: (a), because it also finds a change of another core instance. A broker cannot carry the change of its own address. The open decision on (b) stays open. Core compares the secret reference, because each new password gets a new secret ID.
   Held by: test WKR-06.2.
5. **The number of a heartbeat.** Options: (a) the larger value of the clock in milliseconds and the last number plus 1. A file keeps the last number. (b) a counter in a file. (c) only the clock. Recommended: (a). With (b), a data directory from a backup gives old numbers, and core ignores the worker. With (c), a clock that goes back has the same effect.
   Held by: a unit test for each of the 2 cases, and test WKR-09.1.
6. **The code before Spring.** The worker needs the env file (decision 26), the data directory and the start errors of core. Options: (a) this code moves from `core.config` to `execution.host`. (b) the worker gets a copy. (c) it moves to `common`. Recommended: (a). The rules of decision 26 then exist 1 time, and `common` holds contracts only (architecture 3.2). `execution` gets the library `spring-boot`, which the 2 jars already have.
   Held by: review, because a second copy is visible in the diff.
7. **The RabbitMQ of the tests.** Options: (a) 1 Docker container that the developer starts with 1 command of CONTRIBUTING. (b) a Docker container that the library Testcontainers starts in each test process. (c) an installed RabbitMQ. Recommended: (a). Docker gives each developer the same version of the real product. With (b), each of the parallel test processes starts its own RabbitMQ. Each test class gets its own virtual host.
   Held by: the tests, which fail without RabbitMQ.
8. **The remove of a worker.** What does core keep? Options: (a) nothing. (b) the keys and the last number. Recommended: (a). With (b), the collection only grows. The spec accepts the risk of (a).
   Held by: test WKR-04.

## Interfaces and contracts

**The names on the broker.** The login of core and of each worker needs the 3 permissions of RabbitMQ for `^opencelium\.`.

| Name | Kind | Use |
|---|---|---|
| `opencelium.heartbeats` | Exchange, fanout | Each worker publishes its heartbeats. |
| `opencelium.heartbeats.<ID of core>` | Queue, durable, 1 active reader | Core reads. A heartbeat stays 10 seconds. RabbitMQ deletes the queue after 1 hour without a reader. |
| `opencelium.workers` | Exchange, direct | Core publishes its public key for 1 worker ID. |
| `opencelium.worker.<worker ID>.<random text>` | Queue, exclusive | 1 worker reads. The queue ends with the connection. |

The worker ID is the SHA-256 hash of the 2 public keys. The ID of core is the hash of its public key.

**The messages** (`common.transport`) are JSON with a format number, which starts with 1. The signature of a heartbeat covers all its fields and a fixed label. Thus no signature of another message is a correct proof.

**The contracts, by responsibility:**

- **The connection:** it gets the values, and it gives the state. It sends and gets bytes, and it tells its user about each new connection. No other package sees a type of the library.
- **The keys of a worker:** they sign, and they give the public keys. No operation gives a private key.
- **The check of a heartbeat:** it gets bytes, and it gives the heartbeat or nothing.
- **The public key of core:** the published name `secrets::core-public-key` is only for `core.workers`.

**The endpoints.** Each one has the rule "installation admin" (decisions 22, 66).

| Method and path | Purpose | Errors |
|---|---|---|
| `GET /api/workers` | The list, and the state of the broker connection | |
| `POST /api/workers/{id}/add` | The add. A second add changes nothing. | 404 `worker-not-found`, 409 `worker-name-not-unique` |
| `DELETE /api/workers/{id}` | The remove | 404 `worker-not-found` |

The field `broker` of the list has the state, which is `connected` or the cause. It has the warning `without-tls` for a connection without TLS.

**The collection `workers`** is data of the installation (decision 20). The worker ID is the document ID. A document holds the name, the version, the public keys, the last number and the last heartbeat. It also holds the ID of the core that the worker names. A `new` worker also has an end time, and an index deletes it after that time. 1 conditional write keeps only a higher number.

**The settings.** The definitions of the `broker` group move to `core.workers.broker` (decision 24). `broker.tls` and `broker.ca-certificate` are runtime settings (architecture 6.4, question 3). The new type for a certificate accepts 1 or more X.509 certificates as PEM text, 64 KB or less. The settings service gives the secret reference of a setting, and a number without a value. A secret setting names the settings that are its address (WKR-09.3).

**The bootstrap properties of the worker** are in the spec. For each one, the answer to question 1 is yes, because a worker has no database. Spring has no property for the worker name. For the CA certificate, Spring has an SSL bundle: 2 properties, with fields that the worker must refuse. 1 path to a PEM file is simpler for a consultant. The worker reads its properties without the automatic configuration of Spring. It logs each default, as core does. A warning names each other `spring.rabbitmq` property, because it has no effect. These 2 properties stop the start with the value `false`:

- `spring.rabbitmq.ssl.validate-server-certificate`
- `spring.rabbitmq.ssl.verify-hostname`

**The files in the data directory of the worker:**

- `worker.keys` has the 2 key pairs.
- `worker.state` has the last number and the public key of core. Each write replaces the full file.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WKR-01, WKR-02, WKR-03, WKR-04 | Full-application tests of core with the real worker side, RabbitMQ and the moved clock. 1 test has 2 core instances. |
| WKR-05 | Full-application test of each endpoint |
| WKR-06, WKR-07 | Tests of the connection in `execution`, with RabbitMQ and the TLS relay. 1 full-application test of core and 1 of the worker |
| WKR-08 | Full-application test with 2 installations |
| WKR-09 | Unit tests of the signature and the number. 1 full-application test with a false sender, and 1 of the settings API for WKR-09.3 |

More tests:

- **The limits:** the worker 101, the end of a `new` worker, and a heartbeat with an incorrect value.
- **The key file:** its permissions, and a damaged file.
- **The start of the worker:** no host, and each property that stops the check.
- **The logs:** at the level DEBUG, no line has the broker password or a private key.

The **TLS relay** is a new fake in the test fixtures of `execution`. It stands between the client and RabbitMQ, shows a certificate, and can cut the connection. The program `keytool` of Java makes the certificates during the test, so the repository holds no key. The tests of the connection are an exception of architecture 6.8, as those with WireMock: a mock has no real TLS check.

## Risks

| Risk | How the plan handles it |
|---|---|
| With a value in `broker.host`, each run fails with `transport-not-available`. | The spec `workers-runs` changes this. The 2 features go into the same release. |
| A false sender sends many heartbeats. | The queue holds 1,000 heartbeats or less, and core takes only a few at a time. |
| The library uses the login `guest` when no username is set. | The connection always gives its own values, also empty ones. |
| The host name check is a default of the library, and a new version can change it. | The connection turns the check on itself. Test WKR-07.1 fails when no check is on. |
| RabbitMQ 4.3 refuses a queue that is not durable and not exclusive. | Each queue is durable or exclusive. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Architecture 6.9 and CONTRIBUTING 8 have the rule on the RabbitMQ library and the limited name `secrets::core-public-key`. The list of the data of the installation in 6.9 has the `workers` collection.
- Architecture 6.8 and CONTRIBUTING 2 and 9 name the RabbitMQ of the tests, and CONTRIBUTING has the Docker command with a pinned version. The container starts again with Docker, and the full build uses it.
- The settings-and-secrets spec has the 2 new settings and the rule on a new address.
