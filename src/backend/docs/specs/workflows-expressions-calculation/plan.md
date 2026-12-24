# Workflows: the calculation of expressions: the plan

## Approach
The calculation joins the reader of an expression in `execution.ocel`. The engine prepares each expression 1 time for a run: its tree and its references. Each calculation then walks the tree and asks the contract for a value only at the place that must have it. 1 meter goes with each calculation. It counts the memory of the values and looks at the clock, also inside a long search. So an expression on hostile data ends with an error. Each operator and each function gives a value or 1 error with its place. Core declares the 2 settings, and the engine gets their values with the run.

## Modules and packages

| Package | Content |
|---|---|
| `execution.ocel` | The prepared expression, the calculation, the operators, the functions, the result and the 2 limits |
| `execution.path` | The JSON value of a text, with the levels and the digits of a response body |
| `core.dispatch` | The definitions of the 2 settings |

- The calculation is an execution feature, so it cannot be in `core` or `worker`. It cannot be in `common`, because it uses the reader of a reference and the path dialect.
- `execution.ocel` uses `execution.reference` and `execution.path`. The execution data, the Request Builder and the engine use `execution.ocel`. No package uses them in return.
- The rules of the operators and the functions are package-private. Core uses only the reader, so a check calculates nothing.

The 2 deployment shapes use the same package.

## Decisions

1. **The measure of the values.** The spec measures the values as JSON text, with 50 MB as the default. The memory of a value is 3 to 23 times its JSON text, for example 23 times for a list of empty objects. So 50 MB can use 1.1 GB. What does the limit measure? Options:
   - (a) The JSON text, as the spec says.
   - (b) The memory, as an estimate: a fixed part for each value, element and field, and the characters.
   - (c) The memory that the thread allocates, as a path evaluation measures it.

   Recommended: (b), with the setting key `runs.max-expression-memory-mb`, the default `500`, and 10 to 10000. The number then says what it protects, and the same values always give the same answer. The spec then changes the row of this setting. With option (a), the admin must know the factor. Option (c) needs the thread of option (b) of plan decision 3, because the JVM gives no number for a virtual thread. Candidate for section 7 of the architecture document, in record 71.

2. **A setting above the memory of the process.** A worker can have less memory than core, but 1 value applies to all of them. What occurs when it is too high for a process? Options:
   - (a) Nothing. The admin selects a value for the smallest process.
   - (b) The limit is the setting or a quarter of the memory of the process, the smaller of the 2.

   Recommended: (b). With option (a), 1 calculation can stop a small worker with all its runs, against WEC-08. The memory budget of the path evaluations has the same form: half of the memory, for all evaluations together (decision 69). The spec then says this in "The limits", and the message names the limit that applied. Candidate for section 7 of the architecture document, in record 71.

3. **The end of a long calculation.** How does a calculation stop at its time limit? Options:
   - (a) The calculation looks at the clock in each of its loops, on the thread of the node.
   - (b) An own thread for each calculation, as a path evaluation has.

   Recommended: (a). Java cannot stop a thread from outside, so option (b) needs the same looks at the clock and also a thread for each small calculation. The text search of Java has no look at the clock. In the worst case, it needs 6 seconds for 0.4 MB and hours for 20 MB. So the calculation has its own search, and it looks at the clock when RE2/J reads a character. In a measurement, a search in 20 MB stopped 4 ms after its limit. Candidate for section 7 of the architecture document, in record 71.

4. **The form of the function rules.** 23 functions have small rules. How does the calculation find the rule of a function? Options:
   - (a) Each entry of the list of the functions holds its rule, next to its name and the number of its arguments. The rules are in 4 groups: conversions, texts, lists and JSON.
   - (b) 1 place selects the rule from the function.
   - (c) 1 class for each function.

   Recommended: (a). A new function is 1 new entry, and the compiler finds an entry without a rule (design guide, rule 9). With option (b), the compiler finds it too, but a new function changes 2 places. Option (c) gives 23 classes for approximately 200 lines.

## Interfaces and contracts

**The prepared expression.** The input is the text of an expression. The output is the prepared expression or the error of the reader. It holds the tree and each reference in its ready form, and it does not change. So all rounds of a LOOP use 1 prepared expression. The engine keeps it until the end of the run.

**The places in the tree.** Each operator and each function of the tree keeps its start, as a reference does. The errors use it (WEC-06). This changes approximately 100 lines in the tests of the reader, in a task of its own before the calculation.

**The calculation** has 3 operations, 1 for each kind of field: a condition, the items of a LOOP and a value. Each takes the values of the node (the contract of decision 68) and the 2 limits. The operation of a condition gives a truth value, and the operation of the items gives a list. So no caller can forget the check of the field.

**The result** is 1 of 2 kinds. No kind shows a value in its text form:

- a value, which can be `null`, with or without the secret mark
- an error with its code, its position, its message and, for a missing value, its reason. The engine adds the alias, the round and the path.

The compiler finds a caller that forgets a kind. An error is not an exception for the caller.

**The text of a value.** 1 more public operation gives the text of a value as `text(v)` does, with the same limits. The Request Builder uses it for a reference in a text (workflows-request spec). For a value with the secret mark, it gives the text with the mark, for example for `Bearer {#global.token}` in a header.

**The meter** is internal. It has 3 duties:

- It counts the memory before the calculation makes the next part of a value. A function that makes a large value from a small one, for example `replace`, `join` or `split`, thus stops before the memory is full.
- It looks at the clock at a fixed number of steps. Its clock stops during each question to the contract.
- It ends the calculation of a cancelled node, in the same way as the contract does.

**A value with the secret mark.** The calculation examines the mark before the type and the content. So the error `secret-not-permitted` is the same for each content.

**The JSON value of a text** (`execution.path`). `parseJson` and the body of a response use 1 JSON reader. The caller gives the check of its limits.

**The settings** (WEC-08). The 3 questions of section 6.4 give 1 result. Core can reach the database without the value, and the value gives no access. Thus each limit is a runtime setting, and its owner is the installation (decision 20). The definitions are next to the 3 settings of the execution data, and they are the 1 source of the defaults and the valid values. The settings have no effect until core can start a run. In the feature of the engine, core reads the 2 values at the start of a run and gives them with the run.

The feature adds no endpoint, no bootstrap property, no transport change and no dependency.

## Test strategy
A new fake of `testsupport` in `execution` implements the contract. A test gives it the answer for each reference, and it records the questions in their order. The tests control the clock.

| Criterion | Test |
|---|---|
| WEC-01 | Unit in `execution`: each place of a missing value, also in parentheses and in a chain of `orElse`. |
| WEC-02 | Unit in `execution`: a table of pairs for equal values, with the same pairs in the other order. |
| WEC-03 | Unit in `execution`: each operator with `null` on each side. |
| WEC-04 | Unit in `execution`: each function with the examples of the 2 specs, an empty value and a wrong type. 1 test with the execution data in place of the fake. |
| WEC-05 | Unit in `execution`: the list of the questions that the fake recorded. |
| WEC-06, WEC-07 | Unit in `execution`: each code with its position, and each message without a value. |
| WEC-08 | Unit in `execution`: each limit, the value above it, and a hostile value for each search. Full application in `core`: the default, the limits and the owner of each setting. |
| WEC-09 | Unit in `execution`: each operator and each function with a marked value, with 2 different contents, and all log lines at the level TRACE. |

An example test helps with the hand tests. It prints the result of each expression in a list.

## Risks

| Risk | How the plan handles it |
|---|---|
| Many calculations at the same time fill the memory. | Accepted here. With 1 common budget, 2 calculations can each hold memory and wait for more. A node that waits before its calculation holds nothing, so the engine must have this rule (definition of done). |
| The estimate is too low for a form of value. | The fixed parts come from a measurement of the heap. A test compares the estimate of 4 forms with the measured numbers. |
| A number uses the processor or the memory. A read of 1,000,000 digits needs 10 seconds, and the sum of `1e999999999` and 1 can fill the memory. | The calculation counts the digits of a text before it reads the number. `sum` and `text` count the digits of the result before they make it. |
| RE2/J uses the stack for each repetition. | The largest patterns of the check pass on a stack of 1 MB and on a virtual thread. An overflow of the stack gives `above-limit`. |
| A calculation changes a value of the execution data, and another round reads it. | Each function makes a new value and changes no argument. A test calculates each list function on a list that refuses a change. |
| `unique` compares each element with each other element. | It uses a table with 1 form for equal numbers. The clock ends a list whose elements have the same place in the table. |
| A value in a list with 1,000 levels fills the stack. | The levels of a body have a limit, and an expression adds 50 or less. |
| `above-limit` shows the size of a secret after some runs. | Accepted. The size shows no character of the secret. |
| A message shows a value. | A message has only the name of the operator or the function, the type and the limit. The function that makes a message gets no value. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The folder `docs/decisions/` has the record 71.
- Section 3.3 has a block for the calculation of an expression, and the path dialect names the JSON value of a text. Section 3.4 names the 2 settings in the Execution Dispatcher.
- The feature of the engine gets 2 inputs: the 2 values go with a run, and a node waits when the memory is short.
