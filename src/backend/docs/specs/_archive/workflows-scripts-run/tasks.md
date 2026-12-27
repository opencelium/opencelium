# Workflows: the run of a script: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

A run with a script that needs an open task fails with `script-not-supported` before its first request.

Before task 1, a refactoring PR moves the script engine with QuickJS into its own package. It also makes build rule 11 narrower (plan: Modules and packages, Definition of done).

## Task 1: feat(execution): fail a run with a mistake in a script
- **Criteria:** WSR-09. **Status:** done

## Task 2: feat(execution): run a script node
- **Criteria:** WSR-01, WSR-03, WSR-04, WSR-08. **Status:** done

## Task 3: feat(execution): show the cause of a failed script
- **Criteria:** WSR-06, WSR-07. **Status:** done

## Task 4: feat(execution): give a script the time zone of its workflow
- **Criteria:** WSR-05. **Status:** done

## Task 5: feat(execution): use a script as a value of a request
- **Criteria:** WSR-02 (a body, a parameter, a header, `url`), WSR-06 (no request after an error). **Status:** done

## Task 6: feat(execution): use a script as the condition of an if node
- **Criteria:** WSR-02 (`condition`). **Status:** done

## Task 7: feat(execution): stop a run with a script
- **Criteria:** WRN-06 of workflows-run (a run with a script). **Status:** done

## Task 8: build(execution): deliver the license texts of the script engine
- **Criteria:** none, decisions 3 and 4 of the plan. **Status:** done
