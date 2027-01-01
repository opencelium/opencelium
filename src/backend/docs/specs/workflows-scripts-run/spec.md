# Workflows: the run of a script

## User story
As an OpenCelium user, I want my scripts to run in a workflow, so that a node can send a value that an expression cannot calculate.

## Context
Core examines and keeps a script (workflows-scripts spec), but no run can use it. The code must not reach other data and must not stop other runs. Sections 3.3, 6.4 and 6.5 of the architecture document apply. Sections 3 to 6, 9, 12, 13 and 16 of the [engine document](../../execution-engine-arch.md) apply too.

## Scope
The engine runs each script node and each `$oc_script` object in the script engine of the installation (decision 80).

**The preparation.** These mistakes fail the run before its first request (workflows-run spec):

| Mistake | Code |
|---|---|
| An input reads a global variable that is secret at the turn of the run. | `secret-place` (workflows-request spec) |
| A number in an input needs more than 1,000 digits as a text. | `incorrect-value` (workflows-request spec) |
| The code has an error of the workflows-scripts spec. | The code of the same error at a save |
| The engine has no script engine, for example in the cloud mode without a script service. | `script-not-supported` (workflows-run-start spec) |
| The Java of the engine does not know the time zone of a workflow with a script, for example after a change of Java. | `incorrect-value` with the `path` `/settings/timeZone` and no `alias` (assumption) |

- A global variable can become secret after the save. Thus the engine examines each input again.
- The engine examines the code again, because an update of OpenCelium can change the script engine. This check has the limits of a run (assumption).
- After the first code above a limit, the engine examines the code of no more scripts, as core does at a save (assumption). The reason: many slow scripts of 1 run must not hold the threads of all scripts.
- The `message` of an error in the code is fixed, and the error keeps its `line`. The reason: the run record must not hold a word of the code.

**The inputs.** An input follows the rules of a body value in the workflows-request spec, but a placeholder in it is only text.

- An input that is only 1 reference or 1 expression keeps its JSON type. With `?`, a missing value gives `null`.
- If an input is incorrect, the script does not start. The `path` of the error shows the full place in that input, as for a body value. The engine gives the errors of all inputs together.
- A number above 9007199254740991 or below -9007199254740991 comes in as a text, as the function `text` gives it. The reason: JavaScript changes the last digits of such a number, and the script then uses an incorrect ID.
- Each other number has the precision of JavaScript, approximately 15 digits.

**The code.** The code can use the standard objects of JavaScript without `Intl`. It can print a text with `log`, `info`, `warn`, `error` and `debug` of `console` (assumption).

- It has no file, no network, no environment variable, no timer, no Java class, no secret and no other value of the run.
- Each call starts clean: it finds no data of another call.
- Without `Intl`, `toLocaleString` ignores a language and a time zone that the code gives it.

**The dates.** The local time zone of `Date` is the `timeZone` in the applied settings of the workflow (workflows-settings spec). The reason: a script in a schedule at 08:00 must read 8 as the hour.

- With this time zone, `Date` follows the JavaScript standard, also for the summer time.
- `toISOString()` and the JSON form of a `Date` use UTC.

**The result.** The result is the JSON value that `JSON.stringify` makes from the value of `return`. These values give `wrong-result`:

- no value, for example because the code has no `return`. The reason: a forgotten `return` must not send an empty field. `return null;` gives `null`.
- a function, a symbol or a Promise (assumption)
- `NaN` or an infinite number, also in a list or in an object (assumption). JavaScript changes them to `null` without an error.
- a value that has no JSON form, for example an object that contains itself

| Place of the script | Rule for its result |
|---|---|
| Script node | Each JSON value. `{#script_1.result}` reads it as a JSON body of the execution-data spec, with the limits of a body. |
| A value in `request` | The rules for a value that is only 1 expression (workflows-request spec) |
| `url` | The full URL. The rules of the workflows-request spec for the value of a reference in `url`, for the address, and for a username or a password apply. |
| `condition` | `true` or `false` |
| `items` | A list. `null` gives 0 rounds. |

- The engine reads no reference, no placeholder and no `:name` in a result.
- A script runs 1 time for each execution of its node. Each page and a repeated request use the same result. A script in an element form of a divided list runs 1 time for each element (workflows-run-split spec).
- A reference to `rq` gives the result at the place of the `$oc_script` object.

**The errors.** An error of a script has the form of the workflows-request spec. Its `path` is the script node or ends with `/$oc_script`.

| Code | Case |
|---|---|
| `script-failed` | The code stops with an error. The field `line` has the line in the code, from 1, if the script engine gives it. The field `error` has the error name. |
| `wrong-result` | The list above has the result, or `condition` or `items` refuses it. |
| `above-limit` | The script is above a limit. |

- The error name is a standard name of JavaScript, for example `TypeError` or `ReferenceError`. Each other name gives `Error`, because the code can put a value of the run into a name.
- With QuickJS, some errors have no `line` or have the line of an earlier part of the code, for example an error in a `return`.
- Too many calls in each other give `script-failed` with `RangeError`, as in Node.js. With QuickJS, this error has no `line`.
- The `message` tells the cause and the repair. It never has the error text of the script. The reason: each OpenCelium user with `view` can read the run record.
- An error of a script makes its node incorrect. The node sends no request, and the run fails.
- The other fields of the node give their errors too. After a script above a limit, no other script of the node starts (assumption).

**The limits.** 2 installation settings (settings-and-secrets spec):

| Setting key | Limit | Default | Valid value |
|---|---|---|---|
| `runs.max-script-seconds` | Time of 1 script, without its waits | `5` | 1 to 60 |
| `runs.max-script-memory-mb` | Memory of 1 script, with its inputs and its result | `128` | 32 to 1000 |

- With the default memory, a script can read an input of 20 MB, the largest default response of a run. 1 character such as `€` makes the text larger in the memory, and the limit is then approximately 13 MB. More than 400,000 objects, or a result of the same size, can need a higher setting.
- In QuickJS, all scripts together use an eighth of the memory of the process or less, also with a higher setting (decision 81). If this part is smaller than the setting, it is the limit of 1 script, but 32 MB always stay possible (assumption).
- The `message` of `above-limit` has the setting key and the limit. For the limit of the process, it names the process.
- The result for a value in `request`, for `url` or for `items` also has the limits of a calculation (workflows-expressions-calculation spec). Above them, the script gives `above-limit`, the `message` names the possible causes, and no other script of the node starts (assumption).
- A script without a free place waits. A changed setting applies only to a new run.

**The stop procedure.** After a stop, no script starts. An open script can end, as an open request does, and its node then sends no request. A script node gets its usual result. Another node whose script gives a result shows `stopped`, and the engine does not examine this result (assumption). If an open script ends with an error, its node shows `failed`, and `errors` holds the error (assumption). The same applies to a script whose return value is in the list of "The result", for example no value. A node whose script waits at the stop shows `stopped`. This script ends when its turn comes, and the run gets its end state after that (assumption).

**The printed text.** The text that the code prints with `console` has no effect on the run, also when it is very long.

**The protection.** No run record, response or application log line holds the code, an input or the result of a script. The same applies to its printed text and its error text. Only the run log shows them (workflows-run-log spec).

**Accepted risks.**

- The scripts of the runs and the check of a script at a save use the same threads (decision 81). Thus many slow scripts can give the status code 503 for a save with a changed script. The sender can save again.
- No limit applies to the scripts of 1 OpenCelium user or of 1 tenant. Thus their slow scripts can make the scripts of other runs wait. The limits of the runs make this risk smaller, and they do not repair it (workflows-run-limits spec).
- A large number is a text, but a small number in the same field is a number. `+` then joins 2 texts, and another system gets a text.
- A credential that a response shows has no secret mark (execution-data spec). Thus an input can hold it, and the result can send it to another address.
- The run record gives only the line and the error name. Thus a mistake in the code is difficult to find until the run log shows the error text.

## Acceptance criteria

### The values

- **WSR-01** Given a script node, when the run executes, then a later node must get its result.
  1. `{#script_1.result.$.open}` gives a part of it.
  2. The script node shows `done`.
- **WSR-02** Given a script in a body, when its node executes, then the external system must get the result.
  1. The result keeps its JSON type.
  2. As `url`, a result with an address that is not permitted gives no request.
  3. As `condition`, a text gives `wrong-result`.
- **WSR-03** Given an input with a missing value, when its node executes, then the script must not start.
  1. The error has the `path` of the place in the input.
  2. With `?`, the code reads `null`.
- **WSR-04** Given the number 9007199254740993 in an input, when the code returns it, then the result must be `"9007199254740993"`.
  1. 9007199254740991 stays a number.
- **WSR-05** Given the time zone `Europe/Berlin`, when code reads the hour of 07:00 UTC in January, then it must get 8.
  1. In July, it gets 9.
  2. `toISOString()` gives 07:00.

### The errors

- **WSR-06** Given code that stops with an error, when it runs, then the run must fail with `script-failed`.
  1. The error has the `line` and the error name.
  2. Code without `return` gives `wrong-result`, but `return null;` gives `null`.
  3. The node sends no request.
- **WSR-07** Given code without an end, when it runs, then the run must fail with `above-limit`.
  1. Code that fills the memory gives the same code.
  2. The `message` has the setting key.
  3. The other runs continue.

### The protection

- **WSR-08** Given code that prints an input, when it runs, then no application log line must hold that value.
  1. The error text and the run record follow the same rule.
  2. A second call finds no variable of the first.
  3. The code finds no file and no network.
- **WSR-09** Given a secret global variable in an input, when a run starts, then it must fail before its first request.
  1. The code is `secret-place`.
  2. Without a script engine, the code is `script-not-supported`.

## Out of scope
- The run log, with the printed text and the error text of a script.
- The rounds of a LOOP (workflows-run-loop spec).
- The script service of the cloud mode.
- Dates in an expression, and the names of months and days in a language.
- The scripts of an earlier OpenCelium version.
- An endpoint that runs 1 script, and the code editor of the frontend.
- The limits of the runs, and `onError` of a node.

## Decisions that apply
Decisions 3, 9, 13, 20, 24, 50, 61, 62, 64, 68, 69, 71, 72, 73, 75, 76, 78, 80 and 81.

The feature closes the open decision "A whole number with more than 15 digits in a script" of the engine document. It closes the part of "Dates in an expression and in a script" for a script. It changes 1 clause of 4 decisions: the content (69), the check of the place (76), the contract (80) and the accepted risk (81).

## Open questions
None.
