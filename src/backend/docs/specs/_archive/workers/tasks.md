# Workers: the worker list: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): connect to RabbitMQ and show the connection state
- **Criteria:** WKR-05 for the list, WKR-06 for core without `certificate-refused`, WKR-07.3 for core, WKR-09.3. **Status:** done

## Task 2: feat(core): protect the broker connection with TLS
- **Criteria:** WKR-06 for `certificate-refused`, WKR-07 for core, WKR-09.3 for `broker.tls`. **Status:** done

## Task 3: feat(worker): connect a worker to RabbitMQ
- **Criteria:** WKR-06.1, WKR-06.2 and WKR-07 for the worker. **Status:** done

## Task 4: feat(worker): send a signed heartbeat
- **Criteria:** WKR-09.2 for the worker. **Status:** done

## Task 5: feat(core): list the new workers
- **Criteria:** WKR-01 without the add, WKR-09. **Status:** done

## Task 6: feat(core): add and remove a worker
- **Criteria:** WKR-01.2 for the add, WKR-02, WKR-03, WKR-04, WKR-05 for the add and the remove, WKR-08. **Status:** done
