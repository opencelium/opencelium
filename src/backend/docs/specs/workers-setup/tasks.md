# Workers: the setup wizard of a worker: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(worker): set up a worker with a wizard in the terminal
- **Criteria:** WKS-01, WKS-02, WKS-04 without the test queue, WKS-06. **Status:** done

## Task 2: feat(worker): test RabbitMQ in the setup wizard
- **Criteria:** WKS-04.1, WKS-05, WKS-06.2 for the test
- **Read:** plan: Interfaces and contracts (the contracts, the names on the broker), Test strategy, decisions 3, 7; workers spec: the state of the broker connection, TLS; architecture: 3.3, 3.6, 6.8, 6.9, decision 86
- **Function:** The wizard tests the values of RabbitMQ and names the cause of a failure. The user then types the values again, continues or cancels.
- **Tests:** `BrokerLoginCheckTest`, `RabbitMqStepTest` (unit); `WorkerSetupTest` (full application)
- **Hand test:**
  1. Start the wizard with a port without a RabbitMQ, and then with an incorrect broker password.
  2. In the management page of RabbitMQ, remove the read permission of the broker login. Type the values again.
  3. Give the permission back, and type the values again.
  4. Read the queues and the exchanges in the management page.
  5. The causes are `not-reachable`, `login-refused` and `permission-missing` with "read". The last try succeeds. No item `opencelium.setup` stays.
- **Size:** approximately 250 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(worker): set up the next workers from a setup file
- **Criteria:** WKS-03, WKS-06.2 for `OC_SETUP_BROKER_PASSWORD` and `worker-setup.yml`, WKS-08
- **Read:** plan: Modules and packages, Interfaces and contracts (the contracts, the marks of a directory, the setup file), Test strategy, decision 5; setup-wizard spec: the non-interactive install; architecture: 3.6, 6.4, decisions 9, 26
- **Function:** The wizard writes `worker-setup.yml`, and a run with this file asks only for the worker name and the broker password. The wizard also tells if a directory belongs to core or to another worker.
- **Tests:** `DirectoryMarksTest`, `WorkerValuesTest`, `WorkerSetupFileTest`, `WorkerLauncherTest` (unit); `WorkerSetupTest`, `WorkerDataDirectoryTest`, `CoreDataDirectoryTest` (full application)
- **Hand test:**
  1. Set up worker 1. Copy its `worker-setup.yml` into an empty directory. Set `OC_SETUP_BROKER_PASSWORD`, and run the setup with `--batch`.
  2. Run the same command again.
  3. In a third directory, start the wizard. Type the data directory of worker 1, and then the one of core.
  4. Run `setup --template`.
  5. Run 1 asks nothing. Run 2 stops with exit code 1. The wizard names worker 1, and it refuses the directory of core.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(worker): start a worker as a service of systemd
- **Criteria:** WKS-07
- **Read:** plan: Modules and packages (the order), Interfaces and contracts (the start of the jar, the files in `config`, the service file, the bootstrap properties), Test strategy, Risks; workers-control spec: the stop, the end of the supervisor, the memory; architecture: 3.5, 6.4, decision 88
- **Function:** On Linux with systemd, the wizard writes a service file and shows the commands that install it. It also asks the largest heap of the worker process.
- **Tests:** `ServiceFileTest`, `ServiceNameTest`, `WorkerValuesTest` (unit); `WorkerSetupTest` (full application)
- **Hand test:**
  1. On a Linux host with systemd, run the wizard and install the service with the shown commands. Add the worker.
  2. Start the host again, and read the worker list.
  3. Stop the worker from core, and start the host again. Read the list.
  4. In a second directory, start the wizard with the same worker name.
  5. The states are `online` and `stopped`. The wizard refuses the equal worker name.
- **Size:** approximately 300 lines
- **Depends on:** task 3, and the tasks of `workers-control`
- **Status:** open

## Task 5: feat(worker): start a worker with Docker Compose
- **Criteria:** WKS-09
- **Read:** plan: Interfaces and contracts (the example for Docker Compose), Test strategy; spec: the container; architecture: 5.1, 6.4, decision 26
- **Function:** The repository has an example for Docker Compose that starts a worker without the wizard.
- **Tests:** `ComposeExampleTest` (unit)
- **Hand test:**
  1. Set the values of RabbitMQ in the environment, and start the example with `docker compose up`.
  2. Read the worker list.
  3. Remove the container but not the volume, and start the example again.
  4. Read the worker list again.
  5. The list shows 1 worker with the state `new`, and the same worker ID each time.
- **Size:** approximately 50 lines
- **Depends on:** the tasks of `workers-control`
- **Status:** open
