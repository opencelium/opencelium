# Workflows: the expressions: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Tasks 3 and 4 change the same rules as task 8 of the global variables, so they start after it.

## Task 1: feat(core): refuse an expression with a syntax error
- **Criteria:** WFE-01 (values and operators), WFE-02, WFE-05 (characters and parentheses)
- **Read:** plan: Modules and packages, Interfaces and contracts, Risks, decisions 1, 3; architecture: 3.3, 3.4, decisions 3, 37, 61, 68
- **Function:** Core refuses a workflow with an incorrect expression and gives the position of the error. A list, a function and `matches` are syntax errors until task 2. The task changes the workflows spec and the incorrect expressions in its tests.
- **Tests:** ExpressionReaderTest, ExpressionLimitsTest (unit, `execution.ocel`); ExpressionRulesTest (unit, `core.workflow.rules`); WorkflowCheckControllerTest (slice); WorkflowExpressionIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. Do the check of a workflow with the condition `{#global.limit} = 5`; expect `invalid-expression` and `position` 16. 2. Save it; expect 400. 3. Use `==`; expect 201. 4. Use `!true == false`; expect 400. 5. Use `!(true == false)`; expect 201.
- **Size:** approximately 650 lines. It is above the target, because the reader, its tree and its first caller must be in 1 PR.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): check the functions and patterns of an expression
- **Criteria:** WFE-01 (lists, functions and `matches`), WFE-03, WFE-04, WFE-05 (patterns)
- **Read:** plan: Interfaces and contracts, Risks, decision 2; architecture: 3.3, decision 68
- **Function:** An expression can have lists, functions and patterns. Core refuses an incorrect function or pattern, and gives its position. The task adds RE2/J to `execution`.
- **Tests:** ExpressionFunctionTest, ExpressionPatternTest (unit, `execution.ocel`); ExpressionRulesTest (unit, `core.workflow.rules`); WorkflowExpressionIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. Save the condition `lower('A') in ['a', 'b']`; expect 201. 2. Use `lowercase('A') == 'a'`; expect `expression-function`. 3. Use `'srv-1' matches 'srv-[0-9]+'`; expect 201. 4. Use the pattern `srv-[0-9`; expect `expression-pattern`. 5. Use `(a{1000}){1000}`; expect `expression-outside-limits`.
- **Size:** approximately 380 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): ignore references in quoted texts of an expression
- **Criteria:** WFE-06, WFE-07, WFE-08
- **Read:** plan: Modules and packages (the rules of a node), Interfaces and contracts, Risks; architecture: 3.4, decisions 62, 64, 65
- **Function:** In an expression, only a reference outside a quoted text counts, for each rule and for the use of a global variable. Core gives a warning for a reference in a quoted text. The full `path`, `query` or `header` cannot be an expression. The task changes the workflows spec.
- **Tests:** ReferenceRulesTest, GlobalVariableRulesTest, RequestRulesTest, ExpressionRulesTest (unit, `core.workflow.rules`); WorkflowUseTest (unit, `core.workflow.store`); WorkflowReadIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. Save a condition with a reference to a later node; expect 400. 2. Put the reference in single quotes; expect 201 and a warning. 3. Read the workflow; expect the same warning. 4. Save the expression `'Bearer abc'` in `Authorization`; expect 400. 5. Save an expression as the full `header`; expect `expression-not-permitted`.
- **Size:** approximately 320 lines
- **Depends on:** task 1; task 8 of global-variables
- **Status:** open

## Task 4: feat(core): check the placeholders of an expression
- **Criteria:** WFE-09
- **Read:** plan: Interfaces and contracts, Risks, decision 4; architecture: 3.4, decisions 36, 44, 46, 62, 68
- **Function:** A placeholder in an expression must name a public item of the connector of its node. Core refuses each other name with 1 error, and gives a warning for a node without a change. The task changes the workflows spec.
- **Tests:** InvokerItemsTest (unit, `core.invoker.items`); PlaceholderRulesTest (unit, `core.workflow.rules`); UsableConnectorsIntegrationTest (full application, `core.connector.nodes`); WorkflowPlaceholderIntegrationTest (full application, `core.workflow.store`)
- **Hand test:** 1. Make a connector whose invoker has the public item `url` and the protected item `password`. 2. Save an `operation` node with the expression `{url}` in a header; expect 201. 3. Use `{password}`; expect `placeholder-not-usable`. 4. Use `{unknown}`; expect the same error. 5. Use `{url} == 'a'` as a condition; expect the same error.
- **Size:** approximately 380 lines
- **Depends on:** task 3
- **Status:** open
