# Execution data: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Task 1 can start at each time. Task 6 can start after task 2, at the same time as tasks 2a to 5.

The feature has no endpoint for a value, so 2 test classes help with the hand tests. The example test holds a small workflow with its results, and it prints the answer of each question. The load test prints the time of the evaluations of a large body. The command `./gradlew :execution:test --tests "<class>" --info` shows what they print.

## Task 1: feat(core): set the limits of the execution data
- **Criteria:** EXD-07 (the settings). **Status:** done

## Task 2: feat(execution): give the values of a response
- **Criteria:** EXD-01, EXD-06 (nodes outside a LOOP), EXD-07 (the limits of 1 evaluation). **Status:** done

## Task 2a: feat(execution): keep only the values that later nodes read
- **Criteria:** EXD-01 (the kept values), EXD-07 (an error that no node reads). **Status:** done

## Task 3: feat(execution): give the values of the rounds of a loop
- **Criteria:** EXD-04, EXD-05, EXD-06 (`no-round`). **Status:** done

## Task 4: feat(execution): give the values of requests, start data and items
- **Criteria:** EXD-02, EXD-03, EXD-06 (`no-part`, `no-variable`, `no-item`), EXD-08. **Status:** done

## Task 5: feat(execution): protect the secret values of a run
- **Criteria:** EXD-09. **Status:** done

## Task 6: feat(execution): share the memory between the path evaluations
- **Criteria:** EXD-07 (all evaluations at the same time). **Status:** done

## Task 7: feat(execution): read a large body many times without a new parse
- **Criteria:** EXD-01 (a large body in a LOOP). **Status:** done
