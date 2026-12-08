# Invoker format: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): refuse an unsafe or broken invoker file at the check
- **Criteria:** IVF-09, IVF-02. **Status:** done

## Task 2: feat(core): examine the invoker structure and give its json form
- **Criteria:** IVF-03, IVF-01, IVF-02. **Status:** done

## Task 3: feat(core): examine the ids, items, placeholders and urls of an invoker
- **Criteria:** IVF-04. **Status:** done

## Task 4: feat(core): examine the parameters and headers of an invoker
- **Criteria:** IVF-10. **Status:** done

## Task 5: feat(core): examine the bodies and fields and give each body a sample
- **Criteria:** IVF-06, IVF-01. **Status:** done

## Task 6: feat(core): examine the responses, error conditions and paths
- **Criteria:** IVF-07. **Status:** done

## Task 7: feat(core): examine the test operation and record the invoker format
- **Criteria:** IVF-08. **Status:** done
