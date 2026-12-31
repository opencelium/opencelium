# Connectors variables: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): keep a reference to a global variable in a connector
- **Criteria:** CGV-02, CGV-01 for the read. **Status:** done

## Task 1a: fix(core): refuse a reference that only a default value gives
- **Criteria:** CGV-02 for a default value. **Status:** done

## Task 2: feat(core): send the value of a global variable in a connector
- **Criteria:** CGV-01, CGV-05, CGV-06. **Status:** done

## Task 3: feat(core): refuse the delete of a global variable in a connector
- **Criteria:** CGV-09. **Status:** done

## Task 4: feat(core): show not-tested after a new value of a global variable
- **Criteria:** CGV-08. **Status:** done

## Task 5: feat(core): use a secret global variable in a connector
- **Criteria:** CGV-03, CGV-04. CGV-02, CGV-05 and CGV-06 for a secret global variable. **Status:** done

## Task 6: feat(core): accept a new address in the connectors of the sender
- **Criteria:** CGV-07. **Status:** done
