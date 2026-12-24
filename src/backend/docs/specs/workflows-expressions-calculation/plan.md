# Workflows: the calculation of expressions: the plan

## Approach
The calculation joins the reader of an expression in `execution.ocel`. The engine prepares each expression 1 time for a run: its tree and its references. Each calculation then walks the tree and asks the contract for a value only at the place that must have it. 1 meter goes with each calculation. It counts the memory of the values and looks at the clock, also inside a long search. So an expression on hostile data ends with an error, and the other runs continue.

## Modules and packages

| Package | Content |
|---|---|
| `execution.ocel` | The prepared expression, the calculation, the operators, the functions, the result and the 2 limits |
| `execution.path` | The JSON value of a text, the JSON text of a value, and the part of the memory budget for the calculations |
| `core.dispatch` | The definitions of the 2 settings |

- The calculation is an execution feature, so it cannot be in `core` or `worker`. It cannot be in `common`, because it uses the reader of a reference and the path dialect.
- `execution.ocel` uses `execution.reference` and `execution.path`. The execution data, the Request Builder and the engine use `execution.ocel`. No package uses them in return.
- Core uses only the reader, so a check calculates nothing.

The 2 deployment shapes use the same package.

## Decisions

1. **The measure of the values.** What does the first setting of WEC-08 measure? Options:
   - (a) The JSON text of the values.
   - (b) The memory, as an estimate: a fixed part for each value, element and field, and the characters.
   - (c) The memory that the thread allocates, as a path evaluation measures it.

   Recommended: (b). The number says what it protects, and the same values always give the same answer. With option (a), 50 MB can use 1.1 GB: the memory of a value is 3 to 23 times its JSON text. Option (c) needs a platform thread, because the JVM gives no number for a virtual thread. Candidate for section 7, in record 71.

2. **The memory of the process.** Work that uses much memory takes it from the memory budget of the process, or it waits (decision 72). How does a calculation do this? Options:
   - (a) The engine takes the full limit from the budget before each calculation.
   - (b) 2 steps, as a path evaluation has. Each calculation starts with a small fixed part. A calculation that needs more stops and keeps nothing. It starts again when the budget has its full limit.
   - (c) The calculation takes more memory from the budget when it needs more.

   Recommended: (b). Almost all calculations are small, and they do not wait for a large one. The second start is safe, because a kept value does not change (decision 69) and a calculation changes no data. With option (a), a process with 2 GB does 1 calculation at a time with the default limit. With option (c), 2 calculations can each hold memory and wait for more. The calculations have their own part of the budget (WEC-08), and no path evaluation waits for a calculation. The part of the path evaluations also keeps large bodies for later readers. It must give this memory to an evaluation that waits, or a calculation can wait for itself. Candidate for section 7, in record 71.

3. **The thread of a calculation.** Where does a calculation run, and how does it stop? Options:
   - (a) On the thread of the node. It looks at the clock in each of its loops.
   - (b) On a thread of the pool of platform threads.

   Recommended: (a). Java cannot stop a thread from outside, so option (b) needs the same looks at the clock. A calculation also waits for path evaluations. With option (b), it then holds a thread that the evaluation needs. The text search of Java has no look at the clock, and in the worst case it needs hours for 20 MB. So the calculation has its own search, and it looks at the clock when RE2/J reads a character. This changes the clause of decision 72 on the pool. Candidate for section 7, in record 71.

4. **The form of the function rules.** 23 functions have small rules. How does the calculation find the rule of a function? Options:
   - (a) Each entry of the list of the functions holds its rule, next to its name and the number of its arguments.
   - (b) 1 place selects the rule from the function.
   - (c) 1 class for each function.

   Recommended: (a). A new function is 1 new entry, and the compiler finds an entry without a rule (design guide, rule 9). With option (b), a new function changes 2 places. Option (c) gives 23 classes for approximately 200 lines.

## Interfaces and contracts

**The prepared expression.** The input is the text of an expression. The output is the prepared expression, or 1 error with its position: an error of the reader, or a reference with a wrong form. The prepared expression holds the tree and each reference in its ready form, and it does not change. So all rounds of a LOOP use it. It also gives its references, for the list of readers (decisions 69, 72).

**The places in the tree.** Each operator, each function and each list of the tree keeps its start, as a reference does. The errors use it (WEC-06). The `!` of `!in` is a part of its operator. A chain keeps the start of each `&&` and `||`.

**The calculation** has 3 operations, 1 for each kind of field: a condition, the items of a LOOP and a value. Each takes the values of the node (the contract of decision 68) and the 2 limits. The first gives a truth value and the second a list, so no caller can forget this check.

**The result** is 1 of 2 kinds. No kind shows a value in its text form:

- a value, which can be `null`, with or without the secret mark
- an error with its code, its position, its message and, for a missing value, its reason. The engine adds the alias, the round and the path.

The calculation lets the exception for an error of the engine pass (decision 69).

**The values for a report.** The caller sees each question and each answer at the contract. Thus the report of a step can show these values and hide a result that comes from a masked value (decision 75). After a second start, the caller gets a question 2 times.

**The text of a value.** 1 more public operation gives the text of a value as `text(v)` does, with the same limits. The Request Builder uses it for a reference in a text (workflows-request spec). The text of a value with the secret mark has the mark too. `null` gives the error of `text(null)`.

**The meter** is internal. It has 3 duties:

- It counts the memory before the calculation makes the next part of a value. Thus `replace` or `join` stops before the memory is full.
- It looks at the clock at a fixed number of steps. Its clock stops during each question to the contract and during each pause. After each millisecond of work, it parks its thread for 1 nanosecond and then yields (engine document, section 13).
- It ends the calculation, and its wait for memory, at an interrupt of the thread, as the contract does. The stop procedure needs this (decision 72): the wait has no time limit.

**A value with the secret mark.** The calculation examines the mark before the type and the content. So the error `secret-not-permitted` is the same for each content.

**The JSON value and the JSON text** (`execution.path`). A run has 1 JSON reader and 1 JSON writer for its kept values. `parseJson`, `toJson` and the text of a value use them too. The caller gives the check of its limits and the form of a number, because a kept value can have an exponent.

**The settings** (WEC-08). Core can reach the database without the values, and they give no access. Thus each limit is a runtime setting (section 6.4) of the installation. In the feature of the engine, core puts the 2 values into the job message (decision 73).

The feature adds no endpoint, no bootstrap property, no transport change and no dependency.

## Test strategy
A new fake of `testsupport` in `execution` implements the contract. It records the questions in their order. The tests control the clock and the memory of the process.

| Criterion | Test |
|---|---|
| WEC-01 | Unit in `execution`: each place of a missing value, also in parentheses and in a chain of `orElse`. |
| WEC-02 | Unit in `execution`: a table of pairs for equal values, with the same pairs in the other order. |
| WEC-03 | Unit in `execution`: each operator with `null` on each side. |
| WEC-04 | Unit in `execution`: each function with the examples of the 2 specs, an empty value and a wrong type. 1 test in `execution.data` with the execution data in place of the fake. |
| WEC-05 | Unit in `execution`: the list of the questions that the fake recorded. |
| WEC-06, WEC-07 | Unit in `execution`: each code with its position, and each message without a value. |
| WEC-08 | Unit in `execution`: each limit, the value above it, a hostile value for each search, a small calculation during a large one, and a wait for memory. Full application in `core`: the default, the limits and the owner of each setting. |
| WEC-09 | Unit in `execution`: each operator and each function with a marked value, with 2 different contents, and all log lines at the level TRACE. |

An example test prints the results for the hand tests.

## Risks

| Risk | How the plan handles it |
|---|---|
| A calculation gets a large value before it knows the size. | It stops, removes the value and waits for its full limit. |
| Many small calculations keep a large one in its wait. | The small parts are apart from the memory of the large ones. The large ones get their memory in the order of their starts. |
| A large calculation holds its memory while it waits for the execution data. | Accepted. The wait ends at the time limit of the evaluations before it. |
| The estimate is too low for a form of value. | The fixed parts come from a measurement. A test compares the estimate of 4 forms with it. |
| A number uses the processor or the memory. A read of 1,000,000 digits needs 10 seconds, and the sum of `1e999999999` and 1 can fill the memory. | The calculation counts the digits of a text before it reads the number. `sum` and `text` count the digits of the result before they make it. |
| RE2/J uses the stack for each repetition, and memory for each group. | A full stack, for example from `((a?){12}){1000}`, gives `above-limit`. The calculation counts the memory before the search, and the pattern keeps none. |
| A function changes a value that another round reads. | Each function makes a new value. A test gives each list function a list that refuses a change. |
| `unique` compares each element with each other one. | It uses a table with 1 form for equal numbers. |
| A value with many levels fills the stack. | A kept value has 1,100 levels or less. The JSON writer refuses a value with more levels, and the calculation gives `above-limit`. |
| `above-limit` shows the size of a secret after some runs. | Accepted. The size shows no character of the secret. |
| A message shows a value. | The code that makes a message gets no value. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The folder `docs/decisions/` has the record 71.
- Sections 3.3 and 3.4 and the engine document have the calculation, its settings and its part of the memory.
- The feature of the engine gets 2 inputs: the job message holds the 2 values, and the stop procedure interrupts a calculation.
