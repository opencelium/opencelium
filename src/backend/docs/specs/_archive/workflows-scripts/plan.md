# Workflows: the scripts: the plan

## Approach
The rules of a workflow in core get 1 more part: the rules of the scripts. This part finds each script of a draft and examines its fields and its place. It gives the inputs to the existing rules for references, expressions and global variables. The code goes to the script engine, a contract in `execution.script`. The implementation with QuickJS compiles the code in its sandbox and never runs it. It has its own threads, and it stops at the limits of the spec. Core makes this implementation only in the self-host mode. A reference gets 1 more kind of data, the result of a script node. Until the engine can run a script, the preparation of a run fails a run with a script.

## Modules and packages

| Package | Content |
|---|---|
| `common.workflow` | The type of a script node, and its kind of entry in the order |
| `common.transport` | The report of a run that the preparation fails |
| `execution.script` | The contract of the script engine with its results, the form of an input name, and the implementation with QuickJS. It also finds the scripts in the JSON of a node. |
| `execution.reference` | The reference to the result of a script node, and the rule for its reader |
| `execution.data`, `execution.node` | The cases for the new kind of reference and the new node type. The action of a node refuses a script node, the same as an IF. |
| `execution.engine` | The first step of the preparation: it looks for a script |
| `core.config.script` | The script engine of the installation, from the deployment mode |
| `core.monitoring` | The code `script-not-supported` in the run record |
| `core.workflow.rules` | The rules of the scripts, with their codes and their warnings |
| `core.workflow.store` | It gives the script engine to the rules. |
| `core.workflow.shared` | The field `line` of an error |

- The check and the run of a script use the same form of the code and the same sandbox, so `execution` has both. `common` is not possible, because no job message holds a type of the script engine.
- `core.config` is below `core.workflow` and `core.dispatch`, which both use the script engine. The selection needs only the deployment mode.
- The 2 deployment shapes have the same check, because only core saves a workflow. A worker makes no script engine in this feature.

## Decisions

1. **The selection of the script engine.** Only core knows the deployment mode. How does each caller keep decision 80? Options:
   - (a) `core.config.script` makes the implementation with QuickJS only in the self-host mode. In the cloud mode, core has no script engine, and the rules give error 6.
   - (b) `execution` always makes it, and each caller examines the deployment mode first.

   Recommended: (a). A caller cannot forget the question, because the cloud mode gives it no script engine. The feature of the script service decides the place of the second implementation.
   Held by: build: only `core.config.script` makes the implementation with QuickJS. Test: WSC-01 in the cloud mode, and no script engine in the cloud mode and in a worker.

2. **The check without a run.** How does QuickJS find a syntax error and code that closes its function (WSC-02)? Options:
   - (a) It compiles the code 2 times and runs nothing: 1 time as a function, and 1 time as a method of an object. After the end of a function, a new statement must come. After the end of a method, a comma or the end of the object must come. Thus no code that closes its function is correct in the 2 forms.
   - (b) A fixed JavaScript program in the sandbox makes a function from the code.
   - (c) A reader in Java counts the braces.

   Recommended: (a). With option (b), the code behind a closed function runs during the check. Option (c) must know each text, comment and regular expression of JavaScript. Option (a) needs the strict mode, which the spec has. The object is the value of a variable: QuickJS refuses some correct code after a parenthesis. The run uses the form of the function.
   Held by: test: WSC-02, with a set of correct code and a set of code that closes its function.

3. **The threads and the memory of the checks.** QuickJS stops when its thread gets an interrupt. Options:
   - (a) The script engine has its own platform threads: 1 for each processor or less. The memory limits of all threads together are an eighth of the memory of the process or less, with 1 thread as the minimum.
   - (b) The threads and the memory budget of the path evaluations.
   - (c) The thread of the request, with a second thread that interrupts it.

   Recommended: (a). The interrupt never reaches the thread of a request. With option (b), many saves in the monolith take the threads of the runs. The run of a script uses the same threads later. Decision 81 is the record.
   Held by: test: WSC-03, and a test of the number of threads.

4. **A run with a script.** The spec refuses such a run before its first request. Where? Options:
   - (a) The preparation of the run, after the engine accepted the job message (engine document, section 3). It looks for a script in all nodes and fails the run with `script-not-supported`.
   - (b) Each part of the engine refuses a script at its own place.
   - (c) Core refuses the start of the run.

   Recommended: (a). 1 place covers a script node, a field, a URL, an IF and a LOOP. Option (b) finds some of them only after a request. Option (c) does not know the version of the engine in a worker.
   Held by: test: a run with a script at each place.

## Interfaces and contracts

**The script engine.** The contract has 1 operation in this feature: examine a code with its input names. The result is 1 of these:

- The code is correct.
- The code is incorrect, with the cause and, when QuickJS gives it, the line.
- The check is above a limit, or the code is too deep.
- No thread was free in the time that the caller gives.

The line is from 1 to the number of the lines of the code, also when QuickJS finds the error after the last line. The time limit is for the 2 forms together, and it starts when a thread starts.

An input name examines its own form, because it becomes a part of the compiled text. An implementation keeps the code out of each exception and each log line. The feature `workflows-scripts-run` adds the operation for a run.

**The errors.** The feature adds no endpoint. The make, the 2 changes and the check endpoint give these new codes. They also get the status code 503 with the code `scripts-busy`, the same as the icons.

| Code | Case of the spec |
|---|---|
| `invalid-input-name` | Error 1, for the name of an input |
| `script-syntax` | Error 2, with the field `line` |
| `script-outside-limits` | Error 3 |
| `script-not-permitted` | Errors 4 and 5 |
| `script-service-missing` | Error 6 |
| `reference-in-code` | Warning 1 |
| `placeholder-in-script-input` | Warning 2 |

- The other cases of error 1 use the codes of the fields that exist, for example `unknown-field`.
- `rs` of a script node and `result` of another node give `invalid-reference`.
- A secret global variable gives `secret-not-in-header` in an input, and `secret-address-refused` when `url` is a script.

**The failed run.** The contract of the reports gets 1 more operation: the preparation fails a run, with the reason. The run record shows the reason as its code (workflows-run-start spec).

**The order of the rules.** The check of the code comes after each other rule, because it needs the most time. A read of a stored workflow gives only the 2 warnings and compiles nothing.

**The build rules.** In each module, only `execution.script` uses the libraries QuickJS4J and Endive. Another class can start a sandbox without the limits. Only `core.config.script` makes the implementation. These rules become rule 11 of section 6.9.

**The dependency.** `execution` gets `quickjs4j-core`, version 0.2.0, with the Endive libraries (decision 80). They have 1.3 MB, the licence Apache-2.0 and no native code. The feature adds no setting and no bootstrap property.

## Test strategy
A fake script engine gives each result to the tests of the rules. The full-application tests use QuickJS and the fixtures of `testsupport` for workflows, connectors, global variables and the cloud mode.

| Criterion | Test |
|---|---|
| WSC-01 | Unit in core: each field, each place of a script. Full application: a make and a read, also after a patch, and the cloud mode. |
| WSC-02 | Unit in `execution`: the cause and the line of each kind of error, correct code of each kind of statement, each way to close the function, each line end, and `while (true) {}` as proof that nothing runs. Full application: the make and the check endpoint. |
| WSC-03 | Unit in `execution`: code above the time limit, code above the memory limit, code that is too deep, a correct check directly after each, and no free thread. Unit in core: each number, the stop after the first limit, a node without a change. Full application: the status code 503. |
| WSC-04, WSC-06, WSC-08 | Unit in core. Full application for the warnings of a read. |
| WSC-05 | Unit in `execution`: the form of the reference and its reader. Unit in core: the codes. |
| WSC-07 | Unit in core. Full application: a secret global variable in an input, and with a script as `url`. |
| WSC-09 | Full application: each access level, and an owner without a role. |

- An input name: unit in `execution` compiles each refused name and each kind of permitted name.
- The run with a script: unit in `execution` for each place of a script, and full application for the run record.
- The log: a full application with the log level TRACE makes a workflow with an incorrect script. No log line holds the code.

## Risks

| Risk | How the plan handles it |
|---|---|
| QuickJS4J gives the cause and the line only in a text for a person. A new version can change this text. | 1 class reads it, and a test holds each kind of error. The spec has the rule for a text that it does not know. |
| The exception of QuickJS4J holds the full code. | The implementation makes its own result, and keeps no cause. |
| The first check in a new process needs more time: 0.25 seconds on a developer computer. | Before the first check, the script engine compiles a small fixed code. That time does not count for the limit. |
| A slow computer refuses a correct script because of the time limit. | The slowest tested code inside the limits needs 0.34 seconds for the 2 forms on a developer computer. The pool has no more threads than processors. |
| Many slow scripts come at the same time. | A save examines its scripts 1 after the other, so it uses 1 thread. The wait has a limit (WSC-03). |
| The permitted depth of a code depends on the JVM. The same deep code can pass 1 time and fail 1 time. | The threads have a fixed stack size, far above the depth of usual code. |
| A vulnerability of QuickJS becomes public (decision 80). | QuickJS4J and Endive have 1 fixed version in 1 build file, and their names are in the public lists. QuickJS in the jar has no name there. Thus a comment at the version says: read the releases of QuickJS4J before each release of OpenCelium. |
| QuickJS fails for a different reason. | The save gets 500 and keeps nothing. The log line has only the class of the failure. |
| A rule for texts reads `code` as a text with references. | 1 operation gives the inputs of a script to all rules. A test puts `{#` and `{token}` into the code. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 6.9 and CONTRIBUTING.md have the build rules.
- The descriptions of the OpenAPI document name the new codes and the field `line`.
