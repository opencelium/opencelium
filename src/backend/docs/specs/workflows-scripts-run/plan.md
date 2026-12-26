# Workflows: the run of a script: the plan

## Approach
The preparation of a run gives the code of each script to the script engine 1 time. The script engine examines the code and compiles it. When a node starts, the engine fills the inputs of its script with the values of the run. The script waits for its memory and for a thread. The engine then writes the inputs as 1 JSON text, and the script runs in a new sandbox.

The **wrapper code** is our own JavaScript around each script. It gives `Date` the time zone of the workflow, reads the inputs and calls the code. It gives back the result as a JSON text, or the error name and the line. The script node, the field or the condition gets the result with the rules of its place.

## Modules and packages

| Package | Content |
|---|---|
| `common.transport` | The 2 limits in the job message, and 2 more fields of a reported error |
| `execution.script` | The 2 contracts of a script engine, the check and the run. The script runner, which is the only caller of the run. |
| `execution.script.quickjs` | The script engine with QuickJS: the sandbox, the wrapper code, the dates, the threads and the memory. Its check moves here from `execution.script`. |
| `execution.node` | The fill of the inputs, the script node, a script as a value of a request, and the messages of the errors |
| `execution.data` | The result of a script node for the later nodes |
| `execution.engine` | The scripts in the preparation, the script node in the flow, and a script as a condition |
| `core.dispatch` | The 2 settings |
| `core.monitoring` | The 2 fields of an error in the run record |

- 1 class of `execution.script.quickjs` is public, only for `core.config.script` (decision 80). `execution.script` uses no class of it.
- The 2 deployment shapes use the same code. A worker gets no script engine from this feature.
- The condition needs the IF node, task 4 of the workflows-run feature. The stop needs its task 5. Each other part needs only tasks 1 to 3.
- The rule for `items` comes with the LOOP node, because no run executes a LOOP.

## Decisions

1. **The offset of a time zone.** QuickJS knows only UTC and has no `Intl`. Where does `Date` in a script get the offset of its time zone (WSR-05)? Options:
   - (a) From Java. The wrapper code asks the process 1 time for each period with the same offset. It replaces the methods of `Date` for the local time.
   - (b) From a JavaScript library with its own time zone data.
   - (c) From a list of all periods, which each script gets.

   Recommended: (a). It needs no dependency, and in the monolith the schedules use the same time zone data. A prototype gave the results of Node.js for 8 time zones. With (b), the data can differ from Java. With (c), each script reads hundreds of periods, and most scripts use no date.
   Held by: test: WSR-05, with a table of results from Node.js.

2. **The memory of 1 script.** By default, a script of a run has a limit of 128 MB. A check at a save has 32 MB. The 2 share an eighth of the memory (decision 81). How much of it does a script take at its start? Options:
   - (a) Its full limit.
   - (b) First 32 MB. If that is not sufficient, the script starts again with its full limit.

   Recommended: (a). With (b), code can catch the memory error of the first try and return an incorrect result. The engine cannot see this. The cost of (a): with 2 GB of memory, only 2 scripts of a run work at the same time. A small script needs approximately 1 millisecond.
   Held by: test: WSR-07 and the limits in the test strategy.

3. **The license texts.** The jars of QuickJS4J and Endive have no license text. How does the delivery get the texts? Options:
   - (a) 1 text file in the jar of `execution`. It has the full license text, the copyright lines and the version of each named part.
   - (b) A Gradle plug-in that collects the licenses of all libraries.

   Recommended: (a), because a plug-in does not find the parts inside a library. The file has only the parts that the library names:
   - Apache-2.0: QuickJS4J 0.2.0 and Endive 1.3.0, with the notice file of Endive
   - Apache-2.0 with the LLVM exception: Javy 8.1.0
   - MIT: rquickjs 0.12.2 and QuickJS-NG 0.15.1

   Held by: test: it compares the versions in the file with the library. The library names Javy and rquickjs, and the version of rquickjs gives the version of QuickJS-NG.

4. **The known vulnerabilities of QuickJS-NG 0.15.1.** 8 published vulnerabilities apply to this version, 4 of them high. Version 0.16.0 repairs them, but QuickJS4J 0.2.0 does not have it. Options:
   - (a) Use this version, and update the library when it has the repair.
   - (b) Run no script until then.
   - (c) Compile a newer QuickJS in our own build.

   Recommended: (a), the accepted risk of decision 80. If Endive has no defect, an attack damages only the sandbox of its own script. That sandbox has no file, no network and no secret. The check at a save uses the same version. With (c), the project must maintain a Rust build.
   Held by: review: a person reads the published vulnerabilities before each release, because no scan finds the QuickJS in the jar.

## Interfaces and contracts

**The script engine.** Core puts its own rules around the check at a save, so the check and the run are 2 contracts (decision 80). 1 object gives both, so that they use the same JavaScript. The run has 2 operations:

- The preparation takes the code, the input names and the 2 limits. It gives the prepared script or an error of the code.
- The run takes that script and the time zone, and it asks for the inputs as a JSON text. It gives a JSON text, a failed script, a wrong result or the exceeded limit.

**The script runner.** It changes a large number into a text (WSR-04), and it writes the inputs as a JSON text. Code can change the objects that the wrapper code uses. Thus the script runner examines each value that a script engine gives back: the JSON text, the line and the error name. A prepared script never comes from outside.

**No script engine.** The host application gives the engine a script engine or none, as core does for a save. Without one, the preparation fails a run with a script (WSR-09).

**The sandbox:**

- Before the code starts, the wrapper code removes each name that leads to the process. It keeps only the question for an offset, and the process examines its number.
- The 5 functions of `console` do nothing until the run-log spec. The error output of QuickJS has a small fixed limit.
- The sandbox ends at `return`. After that, no work of a Promise runs.

**The execution data.** It gets 1 more operation: the end of a script node, with its result as a JSON text.

**The stop.** A script that waits for its memory or its thread reads the stop sign directly before it starts.

**The job message.** Its limits get the time and the memory of a script (decision 78). The format number stays, because no released engine knows the form.

**The settings.** `runs.max-script-seconds` and `runs.max-script-memory-mb` are runtime settings of the installation. Core can start without them, and they give no access (section 6.4).

**The run record.** An error gets the optional fields `line` and `error`, also in the OpenAPI document.

**The workflows-run spec.** The PR that removes the refusal of each script changes 5 places of that spec:

- The table of mistakes: a mistake in a script, or no script engine, with the codes of this feature.
- "The flow": a script node.
- The stop procedure: the run gets its end state when no request and no script is open.
- The node state `stopped`: also before a script, or after a script and before the request.
- "Out of scope": only the LOOP node.

The feature adds no endpoint, no bootstrap property and no dependency.

## Test strategy
The tests of a script engine get it as a parameter, so the script service must pass them too (decision 80). The tests of `execution.node` and `execution.engine` use a fake script engine. The full-application tests use QuickJS and WireMock.

| Criterion | Test |
|---|---|
| WSR-01 | Unit: a script node between 2 nodes, a part of its result, a result above the limits of a body. Full application: the run record. |
| WSR-02 | Unit: each place with each JSON type, 1 run of the script for all pages. Full application: a body, a URL and a condition. |
| WSR-03 | Unit: 2 incorrect inputs, a missing value with `?`. The fake script engine gets no call. |
| WSR-04 | Unit: the 2 limits, negative numbers, numbers in a list, more than 1,000 digits. |
| WSR-05 | Unit: the results of Node.js for each method of `Date`. The time zones include an offset of 30 minutes and a missing day. The times include the hours that occur 2 times or never. |
| WSR-06 | Unit: each value of the list of `wrong-result`, an error in an inner function, an own error class, a text as the error, too many calls. Full application: `line` and `error`. |
| WSR-07 | Unit: code without an end, also in a pattern; each way to fill the memory; the limit of the process. Full application: the setting key, and a second run at the same time. |
| WSR-08 | Unit: each name that the code can see, 2 calls, a long printed text. Full application: a search for each value in the run record and in the log lines at the level TRACE. |
| WSR-09 | Unit: a secret in an input at each place, a syntax error, no script engine. Full application: a global variable that becomes secret after the save. |

These unit tests hold the limits of decision 81 and the stop procedure:

- 2 scripts with their full limits never have more than an eighth of the memory together.
- A process with little memory runs 1 script of 32 MB.
- A check waits for a script of a run, and the wait counts for its request.
- A stop during the wait starts no script, and a stop during a script sends no request.

## Risks

| Risk | How the plan handles it |
|---|---|
| The texts of the inputs and of the result use memory outside the sandbox. | The sandbox gets the limit without the size of the input text. A test measures the memory of the process with an input of 20 MB. |
| 1 slow script holds the only place of a small installation. The preparation of another run then waits too. | The spec accepts this risk. The installation admin can set lower limits. |
| Code catches its memory error and returns a value. | The value counts as the result, because the script had its full limit. |
| A new version of QuickJS changes the text of an error or of its lines. | 1 class reads this text. The tests of the script engine find a change. |
| The time zone data of Java is older than a new rule of a country. | An update of Java repairs it, also for the schedules. |
| A prepared script with many patterns can have 800 times the size of its code. | The engine keeps 5 MB of them or less for 1 run, outside the eighth of decision 81. It prepares each other script again before each use. |
| The workflows-run and workflows-run-limits features change the same classes. | The 2 limits and the 2 fields go in with the first task. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Sections 3.4 and 6.4 of the architecture document describe the 2 settings.
- Build rule 11 permits the libraries only in `execution.script.quickjs`: section 6.9, CONTRIBUTING section 8, and the rule tests of the 3 modules.
- The comment on QuickJS4J in the Gradle file names the version of QuickJS-NG.
