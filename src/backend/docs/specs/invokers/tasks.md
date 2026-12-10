# Invokers: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): upload invoker xml files and read an invoker by its key
- **Criteria:** INV-01, INV-07. **Status:** done

## Task 2: feat(core): report invalid invoker files and refuse uploads over a limit
- **Criteria:** INV-02, INV-04 (the tests of the ZIP limits are in task 3). **Status:** done

## Task 3: feat(core): upload invoker files in a zip file
- **Criteria:** INV-01.4, INV-04 (the ZIP limits). **Status:** done

## Task 4: feat(core): number a used invoker name and replace an invoker
- **Criteria:** INV-03. **Status:** done

## Task 5: feat(core): list the invokers of the current owner
- **Criteria:** INV-06
- **Read:** plan: Interfaces and contracts, plan decisions 4, 5; architecture: decisions 7, 16, 36
- **Function:** `GET /api/invokers` lists the invokers that the OpenCelium user owns, with the username of the owner. The invokers of another OpenCelium user are not in the list.
- **Tests:** InvokerListIntegrationTest (full application), UsernameLookupIntegrationTest (full application)
- **Hand test:** 1. Make a second local OpenCelium user and get its session JWT. 2. Upload 2 invoker files as the admin and 1 as the second user. 3. Send `GET /api/invokers` as the admin. 4. The list holds only the 2 invokers of the admin, in the order of their names.
- **Size:** approximately 150 lines
- **Depends on:** task 1
- **Status:** in work

## Task 6: feat(core): download an invoker as its xml file
- **Criteria:** INV-05, INV-08 (the tests of INV-08.1 and INV-08.2 are in task 7), INV-09 (the test of INV-09.3 is in task 7). **Status:** done

## Task 7: feat(core): download many invokers as a zip file
- **Criteria:** INV-08, INV-09. **Status:** done
