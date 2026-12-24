# Workflows: the calculation of expressions: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Task 1 can start at each time. Task 7 can start after task 3, at the same time as tasks 4 to 6. It also waits for a task of the feature execution-data.

The feature has no endpoint for a value, so 2 test classes help with the hand tests. The example test calculates each expression of a list, and it prints the result and the questions. The load test of task 7 prints the order and the time of many calculations. The command `./gradlew :execution:test --tests "<class>" --info` shows what they print.

The example test has these values:

- The response body of `getUser_1` is `{"name": "Anna", "tags": null}`. Thus `email` is missing.
- The response body of `large_1` is a text of 20 MB with only the letter `a`.
- The global variable `token` is secret.

Until task 6 is done, some operators and functions have no calculation. The preparation of an expression refuses such an operator or function with an exception that names it. Thus no calculation starts, and no incorrect value is possible. A save does not change. Tasks 2, 4, 5 and 6 remove their operators or functions from this refusal, and task 6 removes the refusal.

## Task 1: feat(execution): calculate a condition with missing values
- **Criteria:** WEC-01, WEC-03 (`!`, `&&`, `||`), WEC-05, WEC-06 (the references and these operators), WEC-07, WEC-09 (these operators)
- **Read:** plan: Modules and packages, Interfaces and contracts (from the prepared expression to the values for a report, a value with the secret mark), Risks; architecture: 3.3, decisions 61, 64, 68, 69, 71; execution-engine-arch: sections 3, 7; the workflows-expressions spec (the values, the operators)
- **Function:** A condition, the items of a LOOP and a value for a field give their result, or 1 error with its position. The expression can have references, `orElse`, `exists`, `empty`, `!`, `&&` and `||`. From this PR, only `orElse` accepts a value with the secret mark.
- **Tests:** PreparedExpressionTest, CalculationLogicTest, CalculationMissingValueTest, CalculationErrorTest, CalculationSecretTest, CalculationExampleTest (unit, `execution.ocel`); ExecutionDataCalculationTest (unit, `execution.data`). Changed for the positions: ExpressionReaderTest, ExpressionFunctionTest, ExpressionLimitsTest, ExpressionPatternTest
- **Hand test:** 1. Run the example test with `{#getUser_1.rs.body.$.email} orElse 'none'`; expect `none`. 2. Calculate the condition `false && {#getUser_1.rs.body.$.email}`; expect `false` and no question. 3. Calculate the condition `'open'`; expect `wrong-result`. 4. Calculate `{#getUser_1.rs.body.$.email} && true`; expect `missing-value`, the position 0 and `no-place`. 5. Calculate `{#global.token} exists`; expect `secret-not-permitted`. For `lower('A')`, expect a refusal that names `lower`.
- **Size:** approximately 480 lines. It is above the target, because the first operators need the positions, the result and the errors.
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(execution): compare the values of an expression
- **Criteria:** WEC-02 (`==` and `!=`), WEC-03 (these operators and `<`, `<=`, `>`, `>=`), WEC-06 (these operators), WEC-08 (the digits of a number), WEC-09 (these operators)
- **Read:** plan: Interfaces and contracts (a value with the secret mark), Risks; architecture: decisions 68, 71; execution-engine-arch: section 7; the workflows-expressions spec (the values, the operators)
- **Function:** An expression compares 2 values: numbers, texts, lists, objects and `null`. A number as a text is equal to the number.
- **Tests:** CalculationEqualityTest, CalculationOrderTest, CalculationErrorTest, CalculationSecretTest, CalculationExampleTest (unit, `execution.ocel`)
- **Hand test:** 1. Run the example test with `5 == '5.0'` and `'5' == '5.0'`; expect `true` and `false`. 2. Calculate `'5' < '10'` and `[5] == ['5']`; expect `true` for the 2 expressions. 3. Calculate `null < 5`; expect `wrong-type` and the position 5. 4. Calculate `'abc' < 5`; expect `incorrect-value` and the position 6. 5. Calculate `{#global.token} == 'a'`; expect `secret-not-permitted`.
- **Size:** approximately 230 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): limit the time and the memory of a calculation
- **Criteria:** WEC-08 (the 2 limits of 1 calculation, the settings)
- **Read:** plan: Interfaces and contracts (the calculation, the meter, the settings), Risks, decisions 1, 3; architecture: 3.4, 6.4, decisions 13, 20, 24, 71; execution-engine-arch: section 13
- **Function:** The settings API shows and changes the 2 limits. A calculation above a limit gives an error that names the limit, and the other runs continue during a long calculation. The limit for all calculations of a process is in task 7.
- **Tests:** CalculationLimitsTest, CalculationPauseTest, MemoryEstimateTest, CalculationExampleTest (unit, `execution.ocel`); RunLimitSettingsIntegrationTest (full application, `core.dispatch`)
- **Hand test:** 1. Start core and send `GET /api/settings` as an admin; expect 500 and 5 for the 2 settings. 2. Set `runs.max-expression-seconds` to 30 with `PATCH /api/settings`; expect 30 in the next read. 3. Set it to 61; expect the status code 400 and `invalid-value`. 4. Run the example test with `{#large_1.rs.body.$} == 1` and 10 MB as the memory limit; expect `above-limit`. 5. Set the memory limit of the test to 500 MB; expect `false`.
- **Size:** approximately 380 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): search in the texts and lists of an expression
- **Criteria:** WEC-02 (`in`, and `contains` in a list), WEC-03 (the operators with a search), WEC-06 (these operators), WEC-08 (the time of a search), WEC-09 (these operators, for example `matches`)
- **Read:** plan: Interfaces and contracts (the meter, a value with the secret mark), Risks, decision 3; architecture: decisions 68, 71; the workflows-expressions spec (the operators)
- **Function:** Each operator of the language gives its result. A search in a large text ends at the time limit.
- **Tests:** CalculationSearchTest, CalculationPatternTest, CalculationErrorTest, CalculationLimitsTest, CalculationSecretTest, CalculationExampleTest, ExpressionPatternTest (unit, `execution.ocel`)
- **Hand test:** 1. Run the example test with `{#getUser_1.rs.body.$.tags} contains 'vip'`; expect `false`. With `!contains`, expect `true`. 2. Calculate `4711 startsWith '47'` and `'straße' like 'STRASSE'`; expect `true` and `false`. 3. Calculate `5 in ['5', 6]` and `[null] contains null`; expect `true` for the 2 expressions. 4. Calculate `'abc' matches 'a.*'` and `'abc' matches 'b'`; expect `true` and `false`. 5. Calculate `{#large_1.rs.body.$} matches '[ab]*a[ab]{200}'` with a time limit of 1 second; expect `above-limit`.
- **Size:** approximately 380 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(execution): calculate the functions for types and JSON
- **Criteria:** WEC-04 (`number`, `text`, `boolean`, `type`, `parseJson`, `toJson`), WEC-06 (these functions), WEC-08 (the levels and the digits of a JSON text), WEC-09 (these functions, the text of a value)
- **Read:** plan: Modules and packages, Interfaces and contracts (the text of a value, the meter, a value with the secret mark, the JSON value and the JSON text), Risks, decision 4; architecture: 3.3, decisions 64, 69, 71; execution-engine-arch: section 6; the workflows-expressions spec (the functions)
- **Function:** These 6 functions give their result. The operation for the text of a value is complete, with the secret mark, for the feature workflows-request. The kept values of a run and the functions use the same JSON reader and the same JSON writer.
- **Tests:** CalculationTypeFunctionTest, CalculationJsonFunctionTest, ValueTextTest, CalculationErrorTest, CalculationLimitsTest, CalculationSecretTest, CalculationExampleTest (unit, `execution.ocel`); RunJsonTest, PathValueTest (unit, `execution.path`)
- **Hand test:** 1. Run the example test with `text([1.50, 'a'])` and `toJson(1e3)`; expect the texts `[1.50,"a"]` and `1000`. 2. Calculate `type(null)` and `boolean('0')`; expect the text `null` and the value `false`. 3. Calculate `number('abc')` and `parseJson('{')`; expect `incorrect-value` for the 2 expressions. 4. Calculate `toJson(parseJson('{"a":1,"a":2}'))`; expect the text `{"a":2}`. 5. Calculate `number({#global.token})` with the secret `5` and with the secret `x`; expect the same `secret-not-permitted`.
- **Size:** approximately 350 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(execution): calculate the functions for texts and lists
- **Criteria:** WEC-04 (each other function, a text `{token}` in a value), WEC-06 (these functions), WEC-08 (the memory of a result, the digits of a sum), WEC-09 (`concat` and `base64`)
- **Read:** plan: Interfaces and contracts (the meter, a value with the secret mark), Risks, decision 4; architecture: decisions 68, 69, 71; the workflows-expressions spec (the functions)
- **Function:** Each function of the language gives its result. The preparation refuses no operator and no function.
- **Tests:** CalculationTextFunctionTest, CalculationListFunctionTest, CalculationErrorTest, CalculationLimitsTest, CalculationSecretTest, PreparedExpressionTest, CalculationExampleTest (unit, `execution.ocel`); ExecutionDataCalculationTest (unit, `execution.data`)
- **Hand test:** 1. Run the example test with `concat('Ticket ', 4711)` and `split('a,,b', ',')`; expect `Ticket 4711` and `["a","","b"]`. 2. Calculate `unique([1, 1.0, '1'])` and `sum([1.5, 1.5])`; expect `[1,"1"]` and `3.0`. 3. Calculate `entries(parseJson('{"a":1}'))`; expect `[{"key":"a","value":1}]`. 4. Calculate `base64('ä')` and `fromBase64('w6Q')`; expect `w6Q=` and `ä`. 5. Calculate `concat('Bearer ', {#global.token})`; expect the secret mark. Search the output for the secret; expect nothing.
- **Size:** approximately 380 lines
- **Depends on:** task 5
- **Status:** open

## Task 7: feat(execution): share the memory between the calculations
- **Criteria:** WEC-08 (all calculations of a process, the wait for memory)
- **Read:** plan: Modules and packages, Interfaces and contracts (the values for a report, the meter), Risks, decision 2; architecture: 3.3, decisions 69, 71, 72; execution-engine-arch: section 13
- **Function:** All calculations of the application stay in their part of the memory budget. A calculation without free memory waits and then gives its result, and a small calculation does not wait for a large one. A stop of the run ends the wait.
- **Tests:** CalculationMemoryTest, CalculationLimitsTest, CalculationLoadTest (unit, `execution.ocel`); MemoryBudgetTest (unit, `execution.path`)
- **Hand test:** 1. Run the load test with 1 large calculation and 100 small ones; expect that the small ones end first. 2. Start 2 calculations that each use the full part of the budget; expect 2 results, one after the other. 3. Make that wait longer than the time limit; expect the same 2 results. 4. With a higher memory limit, calculate a value above that part; expect `above-limit` with the process in the message. 5. Interrupt a calculation that waits; expect its end without a result.
- **Size:** approximately 300 lines
- **Depends on:** task 3, and task 6 of the feature execution-data, which makes the memory budget
- **Status:** open
