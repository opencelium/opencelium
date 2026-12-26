# Workflows: the run: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(execution): fail a run with a mistake before its first request
- **Criteria:** WRN-01. **Status:** done

## Task 2: feat(execution): run the request nodes of a workflow in sequence
- **Criteria:** WRN-02, WRN-05 (1 branch), WRN-08 (no value in a response or a log line), WRN-09 (an internal error). **Status:** done

## Task 3: feat(execution): run the operation nodes with their connectors
- **Criteria:** WRN-01 (the fields of an `operation` node, a secret global variable), WRN-02 (an `operation` node, a global variable), WRN-08 (no credential in a response or a log line), WRQ-07 of workflows-request (the global proxy). **Status:** done

## Task 4: feat(execution): run the branches of an if and a parallel node
- **Criteria:** WRN-03, WRN-04, WRN-05 (an open request of another branch). **Status:** done

## Task 5: feat(core): stop a run
- **Criteria:** WRN-06 (1 core instance), WRN-07. **Status:** done

## Task 6: feat(core): show the state of each node during a run
- **Criteria:** WRN-06 (a second core instance), WRN-08. **Status:** done

## Task 7: feat(core): fail a run after the loss of its process or its database
- **Criteria:** WRN-09. **Status:** done
