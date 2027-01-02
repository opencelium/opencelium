# Workers: the setup wizard of a worker: the plan

## Approach
The module `startup` holds the part of the setup wizard that core and a worker share. An application describes each value 1 time: its question, its default, its check and its property. From this description, the shared part takes the value from the environment or from the setup file, or it asks for it. It also makes the summary, the template and the files from it. Thus core and a worker have their own questions, but 1 set of rules. The start of a worker uses the same check for each value. The AMQP connection of `execution` does the test of RabbitMQ, so the wizard and the worker have the same TLS check. After the write of the files, the same process starts the worker, which reads them as at each later start.

## Modules and packages

| Package | Change |
|---|---|
| `startup` (a new module) | The code of `execution.host` without the private files, and the marks of a directory |
| `execution.files` (new) | The private files, from `execution.host`. The engine uses them, and `startup` does not. |
| `startup.setup` (new) | The shared part of the wizard: the launcher, the terminal, the description of a value, the environment snapshot, the setup file, the summary, the file plan and its rollback |
| `common.text` (new) | The replacement of control characters in a text, from `core.config`. Core also uses it for its application log. |
| `execution.transport.amqp` | The test of a broker login |
| `core.setup` | The steps and the values of core, the MongoDB menu, the rules of the master key, and the first admin |
| `worker.setup` (new) | The steps and the values of a worker, and the service file |
| `worker.config` (new) | 1 check for each property of a worker, and the names and the defaults of the properties. `worker` and `worker.setup` use it. |
| `worker` | The start of the jar through the launcher |
| `worker/docker` (a directory) | The example for Docker Compose |

`startup` uses Spring Boot and SnakeYAML, which the 2 jars already have. `execution` uses no class of Spring Boot after the move.

**The order.** 2 `refactor` PRs come before task 1, without a new behaviour:

1. The module `startup` with the code of `execution.host`. The key file of a worker, the number of a heartbeat and the working file then give their own errors. The text of each start error stays the same.
2. The shared part of the wizard, with core as its first application. It holds only what the wizard of core uses. Each other part comes with its task.

The [workers-control spec](../workers-control/spec.md) gives the supervisor. The question on the largest heap, the service file and the example for Docker Compose use it, so their tasks come after that feature. All other parts use only the [workers spec](../workers/spec.md): WKS-02 uses its heartbeat, and the mark of a data directory is its key file.

## Decisions

1. **The place of the shared code.** Options: (a) a new module `startup`. (b) a package of `execution`. (c) a copy in `worker`. (d) `common`. Recommended: (a), decision 90. No run uses this code, so with (b) the engine becomes a full application. With (c), a repair reaches only 1 wizard. With (d), each module gets Spring Boot.
   Held by: build. `execution` and `startup` do not depend on each other.
2. **The place of the steps of a worker.** Options: (a) `worker.setup`. (b) `startup.setup`, next to the shared part. Recommended: (a). The steps use the properties of the worker. With (b), `oc-app.jar` also gets them.
   Held by: review, because a step in the wrong module is cheap to move.
3. **The missing permission.** How does the wizard find it? Options: (a) 1 operation on the broker for each permission. (b) the text of the error of RabbitMQ. (c) the management API of RabbitMQ. Recommended: (a). The text in (b) can change with a new version. Option (c) needs 1 more port and a login with more rights.
   Held by: test WKS-05, with 1 broker login for each missing permission.
4. **The values of the first start.** How does the worker get the values after the wizard? Options: (a) it reads the written files. (b) the wizard gives them as arguments in the same process, as the wizard of core does. Recommended: (a). The supervisor starts the worker process with a command line, and each system user can read a command line. With (b), the broker password can get into it.
   Held by: test WKS-06.2.
5. **The marks of a directory.** How does the wizard know to whom a directory belongs? Options: (a) the files and the properties that it already holds. (b) a new mark file that each application writes. Recommended: (a). An installation that exists has no mark file. With (b), the wizard then overwrites its files.
   Held by: test WKS-03, a test of core and a test of the worker. The 2 tests examine the data directory of a started application.
6. **The form of the shared part.** Options: (a) 1 description for each value, and 1 place that uses it. (b) the code of the wizard of core as it is. (c) a new wizard for the worker only. Recommended: (a). In (b), 1 new value changes approximately 8 files, and the shared part names MongoDB and the first admin. With (c), 2 different wizards stay.
   Held by: a test of each application. It goes through all descriptions, and it finds each value in the template, in the summary and in the files.
7. **The connection to core.** How does the wizard keep a place for a second kind of connection? Options: (a) RabbitMQ is 1 step with its values and its test. (b) a contract for each kind of connection. Recommended: (a). A contract with 1 implementation has no reason (design guide rule 11). A later kind can add its step and a key of the setup file, and each old setup file stays correct.
   Held by: review, because the change to (b) is cheap.

## Interfaces and contracts

**The start of the jar.** `oc-worker.jar` gets the commands and the flags of the setup-wizard spec. The launcher starts the application in 1 place only. There, the workers-control feature starts the supervisor. That feature also gives the argument for the start of the worker process, and the launcher then shows no wizard.

**The contracts, by responsibility:**

- **The description of a value:** the key of the setup file, the question, the help text, the default, the check and the property. It also tells if the value is a secret, and when the question applies. An example is the CA certificate file, only with TLS.
- **The source of a value:** the environment, then the setup file, then the question. Only the shared part knows this order.
- **A step:** a list of descriptions, or own code, for example for a menu or for the test of RabbitMQ.
- **The application of the wizard:** its steps, its texts, its start, and the variables that are a configuration. `startup.setup` names no property of core or of a worker. In `startup`, only the marks of a directory name them.
- **The check of a property of a worker:** it gets the text of 1 value, and it gives the value or the problem. The wizard and the start use it.
- **The test of a broker login:** it gives a success, a cause of the connection state, or the missing permission. No other package sees a type of the library (decision 86).
- **The application of a directory:** none, core or a worker.

**The marks of a directory:**

| Directory | Core | A worker |
|---|---|---|
| Data directory | `master.key` or `process-id` | `worker.keys` |
| Working directory: the yml file or the env file in `./config/` or in `./` | A property of `server` or `spring.mongodb`, `opencelium.deployment-mode`, `opencelium.master-key-file` or `OC_MONGO_URI` | Each other configuration file |

**The names on the broker.** The test uses 1 name, `opencelium.setup.<random text>`, for these 2 items:

| Kind | End |
|---|---|
| Queue, exclusive | With the connection |
| Exchange, fanout, with automatic delete | With the queue. After a missing permission, the test deletes it. |

The default exchange needs the write permission for `amq.default`, which the spec does not give.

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

The tests of the shared part are in `startup`. The scripted console is in its test fixtures, so the tests of the 2 wizards use the same fake.

**The wizard of core.** The first commit of the second `refactor` PR adds expected files: the screens and the written files of the old code. It has a typed run, a run with a setup file, a run with the environment and a failed run. The new code must give the same text.

More tests:

- **The service file:** a path with a space, with `%` and with `$`, and the longest worker name.
- **The environment:** each value of a worker from a variable, and the 2 variables for the broker password together.
- **The rollback:** the service file cannot be written, and the old files come back.

## Risks

| Risk | How the plan handles it |
|---|---|
| The new shared part changes the wizard of core. | The expected files, and the tests of core keep their assertions. |
| An update of Java removes its directory, on some Linux distributions. The service then does not start. | The service file names the symbolic link `java` of the PATH, if it points to the Java of the wizard. |
| 2 long worker names give 1 service name. | The check for an equal service name (WKS-07.3) compares the names of the services. |
| Before Spring, the library of RabbitMQ writes its log lines into the questions. | The launcher sets the loggers that the application names to `WARN`, as core does for the MongoDB driver. |

## Definition of done
- Each criterion of spec.md has a test that passes. For WKS-07 and WKS-09, the hand test shows the start of the host and of the container.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The tests of the setup-wizard spec pass, and the wizard of core gives the same screens and files.
- `BuildRulesTest` of `startup` has the build rules 1, 2 and 8 of architecture 6.9.
- The sample yml file of the worker names the wizard.
