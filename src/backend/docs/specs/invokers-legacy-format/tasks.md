# Invoker legacy format: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

ILF-03, ILF-04, ILF-05 and ILF-07 are in more than 1 task. Each task writes the tests of its own errors, its own warnings and its own rules of the items.

## Task 1: feat(core): convert the invoker part of an old file at the check
- **Criteria:** ILF-02, ILF-03, ILF-04, ILF-05. **Status:** done

## Task 2: feat(core): convert old invoker files at the upload
- **Criteria:** ILF-01, ILF-03. **Status:** done

## Task 3: feat(core): convert the operations and URLs of an old invoker file
- **Criteria:** ILF-06, ILF-04, ILF-05, ILF-03. **Status:** done

## Task 4: feat(core): convert the bodies and responses of an old invoker file
- **Criteria:** ILF-07, ILF-04, ILF-03. **Status:** done

## Task 5: feat(core): convert the pagination and the sample files of OpenCelium 5
- **Criteria:** ILF-08, ILF-07, ILF-04, ILF-03, ILF-09. **Status:** done
