# Workers: the setup wizard of a worker: the plan

## Approach
The wizard of core has 2 parts: a part that knows nothing of core, and the steps of core. The first part moves to `execution`, and the 2 applications use it. Thus the rules of the setup-wizard spec exist 1 time. The worker gives its own steps, its keys of the setup file and its start. The wizard of a worker examines each value with the check that the start of the worker also uses. The AMQP connection of `execution` does the test of RabbitMQ, so the wizard and the worker have the same TLS check. After the summary, the wizard writes the yml file, the env file, the setup file for the next workers and the service file together. Then the same process starts the worker, which reads these files as at each later start.

## Modules and packages

| Package | Change |
|---|---|
| `execution.host.setup` (new) | The shared part of the wizard: the launcher, the terminal, the environment snapshot, the setup file, the file plan and its rollback |
| `execution.host` | The marks of a directory, and the replacement of control characters in a text, which moves from `core.config` |
| `execution.transport.amqp` | The test of a broker login |
| `core.setup` | Only the steps of core, its values, its texts and the first admin |
| `worker.setup` (new) | The steps of a worker, its values, its texts, and the service file |
| `worker` | The start of the jar through the launcher, and 1 check for each property |
| `worker/docker` (a directory, no package) | The example for Docker Compose |

`common` holds contracts only (architecture 3.2), so the shared part goes to `execution`. `execution` gets the library SnakeYAML, which the 2 jars already have through Spring Boot. It reads and writes the setup file.

The wizard is the same in the 2 deployment shapes. In the monolith, no worker exists, so only the wizard of core runs.

**The order.** The [workers-control spec](../workers-control/spec.md) gives the supervisor. These 3 parts use it, so their tasks come after that feature:

- the question on the largest heap
- the service file
- the example for Docker Compose

All other parts use only the [workers spec](../workers/spec.md). The test of WKS-02 uses its heartbeat, and the mark of a data directory is its key file.

## Decisions

1. **The shared part.** How much of the wizard of core do the 2 applications share? Options: (a) all parts except the steps, the values and the texts. (b) only the terminal and the write of the files. Recommended: (a). With (b), the worker gets a second copy of the rules for the arguments, for `--batch`, for the environment and for the setup file. A later repair then reaches only 1 wizard.
   Held by: review, because a second copy is visible in the diff. The tests of the setup-wizard spec show that core keeps its behaviour.
2. **The place of the steps of a worker.** Options: (a) `worker.setup`. (b) `execution.host.setup`, next to the shared part. Recommended: (a). The steps use the properties of the worker, which are in `worker`. With (b), `oc-app.jar` also gets the wizard of a worker. The steps execute no workflow, so the 2 deployment shapes stay equal. Architecture 3.5 names this block.
   Held by: review, because a step in the wrong module is cheap to move.
3. **The missing permission.** How does the wizard find it? Options: (a) 1 operation on the broker for each permission. (b) the text of the error of RabbitMQ. (c) the management API of RabbitMQ. Recommended: (a). The text in (b) is not a contract and can change with a new version. Option (c) needs 1 more port, a login with more rights and an HTTP client (build rule 8).
   Held by: test WKS-05, with 1 broker login for each missing permission.
4. **The values of the first start.** How does the worker get the values after the wizard? Options: (a) it reads the written files. (b) the wizard gives them as arguments in the same process, as the wizard of core does. Recommended: (a). The supervisor starts the worker process with a command line, and each system user can read a command line. With (b), the broker password can get into it. Option (a) also examines the written files immediately.
   Held by: test WKS-06.2.
5. **The marks of a directory.** How does the wizard know to whom a directory belongs? Options: (a) the files and the properties that it already holds. (b) a new mark file that each application writes. Recommended: (a). An installation that exists has no mark file, and a file that a person wrote has none. With (b), the wizard then overwrites the files of core.
   Held by: test WKS-03, a test of core and a test of the worker. The 2 tests examine the data directory of a started application.

## Interfaces and contracts

**The start of the jar.** `oc-worker.jar` gets the commands and the flags of the setup-wizard spec. The launcher starts the application in 1 place only. There, the workers-control feature starts the supervisor. That feature also gives the argument with which the supervisor starts the worker process, and the launcher then shows no wizard.

**The contracts, by responsibility:**

- **The application of the wizard:** it gives the steps, the texts and the start. It also gives the keys of the setup file with their properties, and the variables that are a configuration. The package `execution.host.setup` names no property of core or of a worker, and it has no bean.
- **The check of a property of a worker:** it gets the text of 1 value, and it gives the value or the problem. The wizard and the start use it, so the wizard accepts no value that the start refuses.
- **The test of a broker login:** it gets the values of the connection. It gives a success, a cause of the connection state, or the missing permission. No other package sees a type of the library (decision 86).
- **The application of a directory:** none, core or a worker.

**The marks of a directory:**

| Directory | Core | A worker |
|---|---|---|
| Data directory | `master.key` or `process-id` | `worker.keys` |
| Working directory: the yml file or the env file in `./config/` or in `./` | A property of `server` or `spring.mongodb`, `opencelium.deployment-mode`, `opencelium.master-key-file` or `OC_MONGO_URI` | Each other configuration file |

Thus the wizard overwrites no configuration file without a question.

**The names on the broker.** The test uses 1 name, `opencelium.setup.<random text>`, for these 2 items:

| Kind | End |
|---|---|
| Queue, exclusive | With the connection |
| Exchange, fanout, with automatic delete | With the queue. After a missing permission, the test deletes it. |

The test does not use the default exchange: RabbitMQ then needs the write permission for `amq.default`, which the permissions of the spec do not give.

**The setup file.** These are its keys:

| Key | Property |
|---|---|
| `worker-name` | `opencelium.worker.name` |
| `data-dir` | `opencelium.data-dir` |
| `max-memory-mb` | `opencelium.worker.max-memory-mb` |
| `broker-host`, `broker-port`, `broker-virtual-host` | `spring.rabbitmq.host`, `spring.rabbitmq.port`, `spring.rabbitmq.virtual-host` |
| `broker-tls` | `spring.rabbitmq.ssl.enabled` |
| `broker-ca-certificate-file` | `opencelium.worker.broker-ca-certificate-file` |
| `broker-username` | `spring.rabbitmq.username` |
| `start`, with the value `service` or `terminal` | None |

The start does not read `worker-setup.yml`, so a value from the environment in it agrees with the rule "No copy" of decision 26.

**The files in `config`.** Only the owner can read `opencelium.env`. The owner and the group can read the other 3 files: `application.yml`, `worker-setup.yml` and the service file. The file plan of the wizard writes all its files or none.

**The service file.** At a stop, systemd sends the signal only to the supervisor. If not, the worker process ends at the same time, and the supervisor sees a crash.

**The bootstrap properties.** No property is new. `opencelium.worker.max-memory-mb` comes from the workers-control spec. `OC_SETUP_BROKER_PASSWORD` is not a property: only the setup reads it.

**The example for Docker Compose** is `worker/docker/compose.yaml`. It holds no broker password and takes it from the environment of Docker Compose.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WKS-01 | Unit tests of the launcher with the variables of a worker. 1 full-application test of a start without a terminal |
| WKS-02 | Full-application test of the worker: the written files start it, and RabbitMQ gets a heartbeat with the typed name. The tests of WKR-01 show the list. |
| WKS-03 | Unit tests in temporary directories. 1 full-application test of core and 1 of the worker for the marks of the data directory |
| WKS-04 | Test of the wizard with RabbitMQ and a cancel at each question |
| WKS-05 | Tests of the AMQP connection in `execution`, with RabbitMQ and the TLS relay. Unit tests of the step for the messages and the next try |
| WKS-06 | Test of the wizard that reads each file, each output and each log line at the level DEBUG |
| WKS-07 | Unit tests of the service file and of the worker name. The hand test starts a Linux host again, because no test of the build can do this. |
| WKS-08 | Test of the wizard in 2 working directories |
| WKS-09 | Unit test that reads the example. The hand test starts it. |

The tests of the shared part move with their code to `execution`. The scripted console moves to the test fixtures of `execution`, so the tests of the 2 wizards use the same fake.

More tests:

- **The service file:** a path with a space, with `%` and with `$`, and the longest worker name.
- **The environment:** each value of a worker from a variable, and the 2 variables for the broker password together.
- **The rollback:** the service file cannot be written, and the old files come back.

## Risks

| Risk | How the plan handles it |
|---|---|
| The move of the shared part changes the wizard of core. | The move is its own PR without a new behaviour. The tests of core keep their assertions. |
| The worker and the workers-control feature change the start of the jar in different ways. | The launcher has 1 place for the start, and this plan gives the contract. |
| An update of Java removes its directory, on some Linux distributions. The service then does not start. | The service file names the symbolic link `java` of the PATH, if it points to the Java of the wizard. |
| 2 long worker names give 1 service name. | The check for an equal service name (WKS-07.3) compares the names of the services. |
| Before Spring, the library of RabbitMQ writes its log lines into the questions. | The launcher sets the loggers that the application names to `WARN`, as core does for the MongoDB driver. |
| The wizard is killed during the test. | The queue ends with the connection. The spec accepts the exchange that can stay. |

## Definition of done
- Each criterion of spec.md has a test that passes. For WKS-07 and WKS-09, the hand test shows the start of the host and of the container.
- `./gradlew build` is green.
- The hand tests of tasks.md are done, 1 of them on a Linux host with systemd.
- The tests of the setup-wizard spec pass, and the texts of the wizard of core are the same.
- The sample yml file of the worker names the wizard.
