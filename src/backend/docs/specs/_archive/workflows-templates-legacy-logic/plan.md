# Workflow templates: the legacy logic: the plan

## Approach
The converter gets the rules for 3 more parts: the conditions, the other LOOPs and the scripts. Without them, these parts are stop scripts. It reads an old condition into a tree with the operator levels of the old engine. From this tree, it writes the OCEL expression with the necessary parentheses. A LOOP with `forin` or `SplitString` gets an expression or a script as its `items`. The converter keeps the object or the text that this LOOP reads, so a reference to its element finds the new form. Old JavaScript code stays as it is, between 2 fixed parts. At the end, the rules of a save examine the draft, as for the other parts. A refused condition or script becomes a stop script with its old text as a comment.

## Modules and packages

| Package | Change |
|---|---|
| `core.workflow.legacy` | The reader of an old condition, the writer of its expression, the LOOPs, the scripts |
| `core.workflow.rules` | The place of a stop script in an IF, in a LOOP, and in place of a converted script |
| `core.workflow.template` | The results of the script engine for 1 upload, and the description of the endpoint |
| `core.workflow`, `core.trigger.call` | 1 check of the form of a JSON number for the converter and for the webhook parameters |

The converter stays in `core`, because only the upload uses it, and no worker reads a template file. `execution` gets no change: it reads only the new language. The 2 deployment shapes have no difference, because a run gets a normal workflow.

`legacy` uses `rules` and the contracts of `execution`, and `template` uses `legacy`, never the reverse. No feature gets a new dependency.

## Decisions

1. **The check of the code.** Old code can have a syntax error, and 1 upload examines its draft up to 10 times. How often does the script engine read a code? Options: (a) 1 time for each upload. The upload keeps the result of each code with its input names, and each examination reads this result. (b) in each examination. (c) the converter examines all codes 1 time, and the upload examines them again. Recommended: (a). The check uses the threads that also run the scripts of the workflows (decision 81). A draft at its limit needs more than 1 second for each examination. The limit of the wait (WSC-03) is then for the full upload. Only without a script engine, an examination counts each code as correct.
   Held by: a full-application test that counts the checks. Its file has 2 equal codes and 1 syntax error, and each different code gets 1 check.
2. **The calls in old code.** How does the converter find `ref(...)`, `set(...)` and a call of a global variable? Options: (a) a search in the text. Each `ref` call in another form than `ref("...")` gives a stop script. (b) a library that parses JavaScript. Recommended: (a), because none of the 303 scripts in the real files has such a call, and a new library must have a use. A stop script at an unclear place is safe. A call that the search does not find stops the run with a `ReferenceError`.
   Held by: test WTG-07, with an example for each form. `set(...)` in a comment gives a stop script, and the method `map.set(...)` stays in the code.
3. **The expected results.** What proves that a converted condition gives the result of the old engine? Options: (a) a table with the old condition, the values, and the result that OpenCelium 5.3.1 gave for them. The test converts the condition and calculates it with the real calculation of `execution`. (b) only a comparison of the converted text with the table of the spec. Recommended: (a), together with the text, because (b) does not find an error in that table. The repository gets only the conditions, the invented values and the results, and no code of the old engine.
   Held by: test WTG-01. Each accepted risk of the spec on a condition has its own row with the 2 different results.

## Interfaces and contracts

- **The converter** also gets the script engine of the installation, or none. Without one, it repairs no script, because a stop script is a script too. The upload then gives the error of a save for each script.
- **The place of a stop script.** For an error in a converted script, the stop script replaces that script. For an error in a stop script, the place is 1 level up. In an IF or a LOOP, only `condition` or `items` can get a stop script. A second error there refuses the file.
- **The old text.** A repair puts the old condition or the old code into the comment of the stop script. No other old text goes there.
- **A place for no single value.** A field binding can fill some elements of a list, for example with `[*]`. It keeps its stop script, also with old code.
- **The conversion warnings** name only stop scripts, and no converted script. A stop script ends with its fixed `throw` line, and a converted script ends with a fixed `return` line. Thus the code alone shows the difference.
- **The endpoint.** `POST /api/workflow-templates/upload` keeps its path, its permission rule "member" and its status codes. Its description also names the conditions and the old code.

There is no new collection, no setting, no bootstrap property and no new dependency.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WTG-01, WTG-02 | Unit tests: 1 example for each row of the spec, and the table of plan decision 3 |
| WTG-03 | Unit tests with the real rules of a save |
| WTG-04, WTG-05 | Unit tests for the form. 1 full-application test: the upload, the use, and a run with the fake external system |
| WTG-06 | The same run. Unit tests with the real script engine: code without `RESULT_VAR`, code that writes to `VAR_0`, and code that declares `RESULT_VAR` again |
| WTG-07 | Unit tests with the real script engine |
| WTG-08 | The unit test for all pairs of sample files. It examines each converted file with the real script engine, because the fake one accepts each code |

More tests:

- **A hostile file:** very many parentheses or `!` in each other, a condition of 10 MB, and an `AllowList` with very many parts.
- **The cloud mode** without a script service refuses a file with old code, and the error has the path of the script.
- **A `like` with `concat`** on its right side, with the real calculation.
- **The sample files:** 1 new pair has `forin`, `SplitString` and code with webhook values. In 3 samples, 1 old text gets `{%` and `%}` around its reference, as in each real file. The old engine reads no reference without them in a condition.

The fixture of the old template files gets 1 operation for each new old part. The fake script engine and the fake external system of `testsupport` stay as they are.

## Risks

| Risk | How the plan handles it |
|---|---|
| A converted condition has a correct form, but gives another result than the old engine. | Plan decision 3. A form without a row in the spec gives a stop script. |
| An `AllowList` repeats its left value for each part, and the text grows without a limit. | The writer stops at the limit of an expression, and the condition becomes a stop script. |
| A deep or very long condition fills the stack or the memory. | The reader stops at the levels of an expression. It reads no text above 2 times the limit of an expression. |
| A reference reads the element of another object than its LOOP. | The converter compares the 2 converted references, and a difference gives a stop script. |
| A busy computer makes the check of correct code too slow, and the code becomes a stop script. | Accepted. The response has the warning, and the OpenCelium user can upload the file again. |
| Many large patterns are above the limit of a draft, and each examination repairs only 1. | Accepted. After 10 examinations, the upload refuses the file. The 105 real files together have 14 such patterns with 167 characters, and the limit of 1 draft is 10,000 characters. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done. They convert the reviewer's own old files on the computer of the reviewer, and the report gives only counts.
- The reviewer confirms that the new sample file has no customer data, host name or credential.
- The description of the upload endpoint names the conditions and the old code.
- The architecture document needs no change.
