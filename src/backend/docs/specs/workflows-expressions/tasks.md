# Workflows: the expressions: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Tasks 3 and 4 change the same rules as task 8 of the global variables, so they start after it.

## Task 1: feat(core): refuse an expression with a syntax error
- **Criteria:** WFE-01 (values and operators), WFE-02, WFE-05 (characters, parentheses and numbers). **Status:** done

## Task 2: feat(core): check the functions and patterns of an expression
- **Criteria:** WFE-01 (lists, functions and `matches`), WFE-03, WFE-04, WFE-05 (patterns). **Status:** done

## Task 3: feat(core): ignore references in quoted texts of an expression
- **Criteria:** WFE-06, WFE-07, WFE-08. **Status:** done

## Task 4: feat(core): check the placeholders of an expression
- **Criteria:** WFE-09. **Status:** done
