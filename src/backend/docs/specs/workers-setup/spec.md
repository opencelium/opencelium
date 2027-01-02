# Workers: the setup wizard of a worker

## User story
As a consultant, I want a wizard that asks the values of a worker and tests them, so that I install a worker in some minutes.

## Context
A worker needs only its connection to RabbitMQ. But without a wizard, a consultant writes 2 files by hand, finds each mistake in an application log, and makes a service for the host. The wizard of core already does this work for core ([setup-wizard spec](../setup-wizard/spec.md)). Sections 3.5, 5 and 6.4 of the architecture document apply.

## Scope
`oc-worker.jar` has a wizard in the terminal. It asks the values, tests RabbitMQ, writes the files and prepares the start. The rules of the setup-wizard spec apply, but not its steps for the port, MongoDB, the master key and the admin. This document gives the steps of a worker and the differences.

- `java -jar oc-worker.jar setup` starts the wizard. Without a configuration, `java -jar oc-worker.jar` also starts it, but only in a terminal.
- These variables are a configuration: `OC_BROKER_PASSWORD`, and each variable that starts with `SPRING_RABBITMQ_` or `OPENCELIUM_`. Thus a container starts without the wizard.

**The steps.**

| Step | Questions | Default |
|---|---|---|
| 1. Worker | The worker name | The host name |
| | The data directory | The default of the [workers spec](../workers/spec.md) |
| | The largest heap of the worker process, in MB | The default of Java |
| 2. RabbitMQ | The host | No default |
| | TLS | Yes |
| | The CA certificate file, only with TLS | The CA certificates of Java |
| | The port and the virtual host | The defaults of the workers spec |
| | The broker username and the broker password | No default |
| 3. Start | As a service, or in this terminal | As a service, on Linux with systemd |

At the broker password, the terminal shows no typed character, and `q` and `?` are text of the broker password. The summary shows `***` for it.

**The directories.** Each worker has its own working directory and its own data directory.

- If a directory holds the files or the keys of a worker, the wizard tells this and asks if the user changes that worker. With "no", it asks for another data directory, or it stops and tells the user to use another working directory.
- With `--batch`, such a directory stops the wizard with exit code 1. The message names the directory, and no file changes. Thus a script cannot change another worker by mistake.
- If a directory holds files of core, the wizard does not accept it.

**The test of RabbitMQ.** The wizard connects with the values. Then it makes a test queue, sends 1 message and reads it. The queue ends with the connection of the wizard, also after a cancel. Without TLS, the wizard first shows a warning: a person in the network can read the broker login.

The broker login needs the permissions configure, write and read for `^opencelium\.`. The wizard uses only such names, and no name that core or a worker reads. After a failure, it names 1 of these causes:

| Cause | Message |
|---|---|
| `not-reachable` | The host and the port do not answer. |
| `certificate-refused` | The certificate is not trusted, or it is for another host name. |
| `login-refused` | RabbitMQ refuses the broker login or the virtual host. |
| `permission-missing` | The message names the permission. The application log of a worker shows `login-refused` for this case. |

The user can then type the values again, continue without a test, or cancel. The wizard asks only for values that the environment does not give. If the environment gives each value, it stops with exit code 1.

**The files.** The wizard writes them into the directory `config` of the working directory.

- The yml file holds the values. The env file gives the broker password in `OC_BROKER_PASSWORD`, and the yml file holds only the placeholder (decision 26). A start with the placeholder and without a value stops and names the variable.
- Only the system user of the wizard can read the env file and its old copy `<name>.bak`.

**The service.** On Linux with systemd, the wizard also writes a service file into this directory. It installs nothing, so it needs no root permissions. It shows the commands with which the user installs and starts the service.

- The name is `oc-worker-<worker name>.service`, in lower case and with `-` for each other character. It uses only the first 100 characters of the worker name, because a name of systemd has a limit.
- If the host has a service with this name for another working directory, the wizard does not accept the worker name. With `--batch`, it stops with exit code 1. If not, the second worker replaces the service of the first one, because the 2 workers have the same default name.
- The service starts at each start of the host. When the supervisor ends by itself, the service starts it again after 5 seconds, without a limit (assumption).
- It uses the Java, the `oc-worker.jar`, the working directory and the system user of the wizard. For `root`, the wizard shows a warning.
- At a stop, the supervisor gets 40 seconds: 10 seconds more than the longest stop of the [workers-control spec](../workers-control/spec.md).
- A service does not get the variables of the terminal. Thus the wizard names each variable that the user must add to the service.
- If the user changes a worker with a service, the wizard shows the command that starts the service again.

With "in this terminal", the wizard starts the supervisor after it wrote the files. On each other platform, this is the only answer.

**The last screen** comes before the start. It tells the next step: the admin adds the worker with this name in the worker list.

**The next workers.** The wizard also writes `worker-setup.yml` with the answers and the values from the environment. It holds no worker name and no broker password, and only the path of the CA certificate file. On the next host, `setup --file worker-setup.yml` asks only for the worker name and the broker password.

- `setup --template` prints a template with each key. The worker name has a key, but the broker password has none.
- With `--batch`, the wizard asks nothing. Without another value, the worker name is the host name. The wizard writes the files and starts no worker. A missing value or a failed test stops it with exit code 1.
- `OC_SETUP_BROKER_PASSWORD` gives the wizard the broker password, and the wizard writes it into the env file. Only the setup reads this variable, so the environment of a later start does not need it. If the environment also gives the broker password of the start, the wizard stops.

**The container.** The repository has an example for Docker Compose, which starts `oc-worker.jar` in an official Java image. The environment gives the values, with `SPRING_RABBITMQ_PASSWORD` for the broker password. The example does these things:

- The data directory is a volume on a local disk. If not, each new container is a new worker.
- Docker starts the container again after its end and after a start of the host.
- Docker waits 40 seconds before it ends the container.
- The container has a memory limit, and `opencelium.worker.max-memory-mb` is lower than this limit.

**The protection.** Only the env file and its old copy hold the broker password. No output and no application log line shows it. The wizard takes no password as an argument, because each system user of the host can read an argument.

**Accepted risks.**

- The user can continue after a failed test. The worker then tries again until it has a connection.
- The wizard cannot examine if core uses the same RabbitMQ and the same virtual host. If not, the worker does not show in the worker list.
- A person who can read the env file has the broker login.
- `OC_SETUP_BROKER_PASSWORD` stays in the shell, and each program that the shell starts gets it.
- The system user of the service can be the account of a person. After the end of this account, the service does not start.
- A worker with an incorrect property starts again and again as a service.
- The wizard finds an equal service name only after the user installed that service.
- If the wizard is killed during the test, 1 empty exchange `opencelium.setup.<random text>` can stay on RabbitMQ.

## Acceptance criteria

### The questions

- **WKS-01** Given a terminal and no configuration, when the user starts `oc-worker.jar`, then the wizard must start.
  1. Without a terminal, the start stops and names `spring.rabbitmq.host`.
- **WKS-02** Given correct answers, when the user starts the worker, then the worker list must show it as `new`.
  1. The entry has the typed worker name.
- **WKS-03** Given the data directory of another worker, when the user types it, then the wizard must tell this.
  1. The data directory of core gives an error.
  2. With `--batch`, the wizard stops with exit code 1 and changes no file.
- **WKS-04** Given a cancel before the summary, when the wizard ends, then it must write no file.
  1. RabbitMQ has no test queue.

### The test of RabbitMQ

- **WKS-05** Given an incorrect value for RabbitMQ, when the test fails, then the wizard must name the cause.
  1. Each cause of the table shows.
  2. With correct values, the wizard continues.

### The files

- **WKS-06** Given written files, when another system user opens the env file, then the host must refuse it.
  1. The old copy gives the same result.
  2. No other file and no output holds the broker password.
- **WKS-07** Given the installed service and an `online` worker, when the host starts again, then the worker must show `online`.
  1. A `stopped` worker stays `stopped`.
  2. A stop of the service gives a planned stop.
  3. The wizard does not accept this worker name for a second worker.
- **WKS-08** Given `worker-setup.yml`, when `setup --file worker-setup.yml --batch` runs on another host, then the wizard must ask nothing.
  1. The worker name is the host name.
  2. Without the broker password, it stops with exit code 1.

### The container

- **WKS-09** Given the example for Docker Compose, when the container starts, then the worker list must show the worker as `new`.
  1. After a new container with the same volume, the list shows the same entry.

## Out of scope
- The installation of RabbitMQ, and of its broker users and permissions.
- The installation of the service by the wizard, and a service for Windows or macOS.
- The add of the worker without an admin.
- An image for Docker that OpenCelium publishes.
- The upgrade of a worker.
- A service file for core.
- The cloud mode.
- Another connection between core and a worker than RabbitMQ.

## Decisions that apply
Decisions 4, 9, 13, 26, 74, 77, 86, 88 and 90.

The feature changes a clause of decision 26: a variable that only the setup reads goes into the env file.

## Open questions
None.
