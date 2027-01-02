# Workers: the worker list

## User story
As an admin, I want to see each started worker in a list and add it with 1 click, so that OpenCelium can use it.

## Context
More workers let an installation execute more runs. A consultant must connect a worker without a key file that a person copies. Sections 5, 6.2, 6.4 and 6.5 of the architecture document apply, and sections 2, 14 and 17 of the [engine document](../../execution-engine-arch.md).

## Scope
A worker gets only its broker connection. It announces itself through RabbitMQ, and the admin adds it. No run goes to a worker.

**The start of a worker.** At its first start, a worker makes its key pairs and keeps them in its data directory. Then it sends a **heartbeat** through RabbitMQ every 10 seconds. The heartbeat holds the worker name, the public keys, the version and a proof of the private key. After a restart, the worker uses the same key pairs. A worker with a new data directory is a new worker. A worker has no HTTP port, so more than 1 worker can run on 1 host.

**The worker list.** Core shows all workers of the installation in 1 list. Each core instance gives the same list. An entry has these fields:

- the worker name, the version and the state
- the time of the last heartbeat, by the clock of core

| State | Meaning |
|---|---|
| `new` | The worker sends its heartbeat, and no admin added it. |
| `online` | An admin added the worker, and it keeps the public key of this core. Its last heartbeat came 30 seconds ago or less. |
| `not-reachable` | An admin added the worker, and it is not `online`. The [workers-control spec](../workers-control/spec.md) gives more states. |

- **Add.** The admin adds a worker 1 time. The worker stays in the list after a restart of the worker or of core.
- **Remove.** The admin can remove each worker. If a removed worker still sends its heartbeat, it shows `new` again.
- The keys identify a worker. Thus 2 workers with the same name are 2 entries.
- Core refuses the add of a worker while another entry has the same name. Upper-case letters, the Unicode form of a character (NFKC) and the number of spaces in a row make no difference. Thus a false worker cannot take the name of a real one. After the loss of a data directory, the admin removes the old entry first.
- Core writes each add and each remove to its application log, with the username of the admin and the worker name.
- A worker name has 1 to 255 characters without a control character or an invisible character, and no space at its start or end. The normal space is the only space that it can have. Thus a false worker cannot hide such a character in the name of a real one. Core ignores a heartbeat with an incorrect value, and a heartbeat above 8 KB.
- A `new` worker without a heartbeat for 24 hours leaves the list.
- Core keeps 100 `new` workers or less, and ignores the heartbeat of each other new worker. Thus a false sender cannot fill the database.

Only an OpenCelium user with the rule "installation admin" can use the list (decision 22).

**The state of the broker connection.** The list also tells if core has a connection to RabbitMQ. The answer is for the core instance that gets the request. If it has no connection, it gives 1 of these causes: `not-set`, `not-reachable`, `login-refused` or `certificate-refused`. A refused virtual host and a missing permission on the broker are also `login-refused`. A worker writes the same cause to its application log. Core and the worker try again until they have a connection.

**The settings of core.** They are installation settings, next to the other `broker` settings. A change applies without a restart.

| Setting | Meaning | Default |
|---|---|---|
| `broker.tls` | Core uses TLS to RabbitMQ. | `true` |
| `broker.ca-certificate` | The CA certificate of the company, as PEM text. It is not a secret. | No value: the CA certificates of Java |
| `broker.port` | The port of RabbitMQ | No value: `5671` with TLS, `5672` without TLS |

`broker.host`, `broker.port`, `broker.tls` and `broker.ca-certificate` are the address of the broker password. The CA certificate is a part of it, because it selects the servers that core trusts. If core keeps a password, each change of the address must also give the password. Thus core sends a kept password to no new address (decision 30). Only a reset of `broker.host` does not need it, because core then has no broker.

**The settings of a worker.** The worker reads them from the environment or from its yml file. The broker password is a bootstrap secret (decision 26). The environment or the env file of the worker gives it, and the yml file holds only its placeholder.

A start without a `spring.config.*` location looks for the yml file in `./config/`, then in `./`, then in `/etc/opencelium-worker/` on Linux and macOS. The env file is in the same directory. The worker never looks in `/etc/opencelium/`, because that directory holds the files of core.

| Property | Default |
|---|---|
| `opencelium.worker.name` | The host name |
| `opencelium.data-dir` | On Linux: `/var/lib/opencelium-worker`, if that directory is available and writable. In all other cases: `./data`. The worker does not use the default directory of core on Linux, because it holds the master key. |
| `spring.rabbitmq.host` | No value. The worker stops at its start and names the property. |
| `spring.rabbitmq.port`, `spring.rabbitmq.virtual-host` and `spring.rabbitmq.ssl.enabled` | The same defaults as in core |
| `spring.rabbitmq.username` and `spring.rabbitmq.password` | No value |
| `opencelium.worker.broker-ca-certificate-file` | No value: the CA certificates of Java |

**TLS.** TLS is optional, because a developer must be able to try OpenCelium without a certificate. With TLS, core and the worker examine the certificate of RabbitMQ and its host name, and no setting stops this check. A worker with a Spring property that stops it does not start. Without TLS, the list has a warning, and core and the worker write a warning to the application log.

**The protection.**

- The private keys of a worker do not leave its data directory. Only the system user of the worker can read them. If the file with the keys is damaged, the worker does not start, and it makes no new keys.
- Core accepts a heartbeat only with a correct proof, and only if its number is higher than the last number of that worker. Thus nobody can change an entry or send an old heartbeat again, and a wrong clock of a worker has no effect.
- When an admin adds a worker, core sends its public key to that worker. The worker keeps the first public key of a core, and it ignores the public key of each other core.
- Each later heartbeat names the public key that the worker keeps. An added worker shows `online` only if this is the public key of this core. Until then, it shows `not-reachable`, and core sends its public key again.
- To connect a worker to another installation, the consultant gives it a new data directory.

**Accepted risks.**

- A person with the broker login can show a false worker in the list. If an admin adds it, it can later get runs with the secrets of each tenant. The admin must add only workers that they know.
- A false worker can have a name that looks the same as the name of a real one. For example, it has a Cyrillic letter or another hyphen. Core then does not refuse the add. Only the worker ID shows the difference. A worker writes its worker ID to its application log at each start.
- An added worker can change its name later, also to the name of another worker. Core does not compare the new name. A false worker can do this only after an admin added it.
- A person with the broker login can act as core for a worker that no core added. That worker shows `not-reachable` after the add, and it can later execute false runs in its network.
- A person with the broker login can fill the 100 places for `new` workers. Then a real new worker does not show. The person can also use the name of a real worker, and core then refuses the add. A new broker password repairs the 2 cases.
- A person with the broker login can hold back heartbeats and send them later. A stopped worker then shows `online` for longer.
- After a remove, core keeps nothing of the worker. A person with the broker login can then send an old heartbeat of this worker again, and it shows `new`.
- A copy of a data directory gives 2 workers the same keys, for example in an image of a virtual machine. They show as 1 entry.
- On Windows, only the access rules of the data directory protect the private keys of a worker. When the worker makes its keys, it writes a warning to its application log.
- After the theft of a private key, the admin must remove the worker and give it a new data directory.
- Without TLS, a person in the network can read the broker login, delete messages and send false ones.
- A core with a new database has a new public key. Then each worker must get a new data directory.

## Acceptance criteria

### The worker list

- **WKR-01** Given a worker with a broker connection, when it starts, then the list must show it as `new`.
  1. The entry has the name and the version.
  2. A second worker with the same name is a second entry, and core refuses the add of each.
- **WKR-02** Given a `new` worker, when an admin adds it, then the list must show it as `online` after 20 seconds.
  1. A restart of the worker or of core keeps this.
  2. A new data directory gives a `new` worker.
- **WKR-03** Given an `online` worker, when it stops, then the list must show `not-reachable` after 30 seconds.
  1. After its next start, it shows `online`.
- **WKR-04** Given a worker in the list, when an admin removes it, then the list must not show it.
  1. If the worker still sends its heartbeat, it shows `new`.
- **WKR-05** Given a sender without the rule "installation admin", when a worker request comes, then core must answer 403.

### The broker connection

- **WKR-06** Given a broker connection that fails, when an admin reads the list, then the response must name the cause.
  1. The application log of a worker names the same cause.
  2. After the repair, core and the worker connect without a restart.
- **WKR-07** Given a certificate that is not trusted, when core or a worker connects, then the connection must fail.
  1. A certificate for another host name also fails.
  2. With the correct CA certificate, the connection works.
  3. Without TLS, the list has a warning.

### The protection

- **WKR-08** Given a worker that a core added, when another core sends its public key, then the worker must ignore it.
  1. The application log of the worker has a warning.
  2. A worker that keeps the public key of another core never shows `online`.
- **WKR-09** Given an added worker, when another sender uses its public key, then core must ignore that heartbeat.
  1. A repeated heartbeat gives the same result.
  2. No application log line, response or error holds a private key or the broker password.
  3. A new address needs the broker password again.

## Out of scope
- The runs on a worker: the job message, the reports, the stop and the wait without a worker. The number of free places and of open runs belongs to them. The spec `workers-runs` gives them.
- The setup wizard of a worker. The spec `workers-setup` gives it.
- The worker groups, and the choice of a group in a workflow.
- The pause of a worker, the number of runs for each worker, and the full status page.
- The add without an admin, and a notification about a worker that is not reachable.
- The use of the list in the cloud mode, because no OpenCelium user passes the rule there.
- The worker list with a `custom` transport (decision 4).
- The screens of the frontend.

## Decisions that apply
Decisions 4, 9, 13, 14, 20, 21, 22, 24, 26, 30, 66, 73, 74, 77, 79 and 86.

The feature changes the clauses of decisions 73, 77 and 79 on the worker key file: each worker makes its own key pairs. It changes the clauses of decision 9 on the state and the replacement of a worker. It closes the open decisions "The worker key file" and "The configuration of a worker" of the engine document, without the limit of runs.

## Open questions
None.
