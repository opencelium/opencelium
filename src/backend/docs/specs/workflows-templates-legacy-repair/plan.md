# Workflow templates: the repair of an old template file: the plan

## Approach
The rules of a workflow get the list of the causes and the form of the last line of a stop script. The converter writes this line, and each examination of a draft reads it. Thus core stores no open place, and a repaired place leaves the list by itself. Each examination already collects the scripts of the draft, so the search needs no second walk through the nodes. The same search gives the open places to the turn of a run, next to the connectors and the global variables. There, each open place becomes 1 error. In the converter, a part without a rule ends with its cause. The stop script gets this cause, and its comment gets the lines for the nodes, the variables and the missing fields.

## Modules and packages

| Package | Change |
|---|---|
| `core.workflow.rules` | The list of the causes with their 2 texts, the last line of a stop script, the search for open places, and the warning |
| `core.workflow` | The open places in the data for the start of a run |
| `core.workflow.store` | The open places of the stored workflow, for the turn of a run |
| `core.workflow.shared` | The 2 new fields of a warning |
| `core.workflow.template` | The warnings of a workflow template and their order |
| `core.workflow.legacy` | The cause of each part without a rule, and the lines of the comment |
| `core.dispatch.job` | The errors at the turn |
| `core.monitoring` | The 2 new fields of an error in the run record |

All parts stay in `core`. No worker reads a template file, and core does the checks before a run (decision 73). `execution` and `common` get no change, and the job message keeps its form. The 2 deployment shapes have no difference, because the turn of a run is in core in both.

The list of the causes is in `rules`, not in `legacy`. `legacy` uses `rules`, never the reverse, and a read of a workflow must not use the converter. No feature gets a new dependency.

## Decisions

1. **The way of a cause to its stop script.** A small rule finds that a part has no conversion. The stop script is made some steps above this rule. How does the cause get there? Options: (a) a rule without a result ends with an exception that holds the cause. The place that makes the stop script catches it. (b) each operation gives a result with the value or the cause. (c) a separate search reads the old part again and finds the cause. Recommended: (a). The conditions already end in this way, and each cause stays next to its rule. With (b), each operation between the rule and the stop script gets a second case. With (c), each rule is in 2 places, and the 2 places can disagree.
   Held by: test WLR-03, with 1 example for each cause of the spec.
2. **More than 1 cause at 1 place.** The converter does not always find the causes in the order of the table of the spec. An example is a Python script that reads an XML response. Which cause does the stop script get? Options: (a) for each stop script, it also examines each reference and each comparison of the old part alone. Then it takes the first cause in the order of the table. (b) each rule continues after its first cause and collects all causes. Recommended: (a). Only a part without a rule needs the second look, and the comment needs the same references for its lines. With (b), each rule must work with parts that have no value. Old code has no comparison, so its rule looks for `set(...)` before it examines the language.
   Held by: test WLR-03, with these pairs in the 2 sequences: a reference and its condition, 2 comparisons, and `set(...)` in a Python script.
3. **The alias in a comment.** A reference can name a later step of the old file. At that time, the node of this step has no alias. How does the comment get this alias? Options: (a) the converter gives each method its alias before it converts the first step. (b) the converter completes the comments after the last step. Recommended: (a). A stop script is then complete when it is made, so the converter counts its size 1 time. With (b), a second walk changes stop scripts that are already in the draft, and their size is counted again.
   Held by: test WLR-04, with a step before the reference and a step after it.

## Interfaces and contracts

- **The list of the causes** gives the code and the 2 texts of each cause, in the order of the table of the spec. It writes the last line of a stop script, and it reads the cause from a code. No other place knows the form of this line, so the function that `rules` gets from `legacy` for it goes away in the same task.
- **The open place** is a new value in the API of the workflow feature. It has the alias, the path, the cause and the 2 texts. The data for the start of a run holds 100 of them or less. A long path follows the rule for the path of a global variable (workflows-run-start spec).
- **The warning** gets the optional fields `cause` and `repair`. Only the code `stop-script` has them.
- **The error of a run** gets the same 2 optional fields, in the response and in the `runs` collection. A stored error without them stays correct. The run record keeps the 2 texts, as it keeps each message. The run records cannot use the list of the causes: the build refuses this use of a sub-package of another feature.
- **The result of the converter** has only the warnings for the removed parts. The open places come from the examination of the draft, also at an upload.
- **The cause of a refused part** comes from the error code of the save and its place. Thus the converter has no copy of a rule of a save.

No endpoint is new, and each one keeps its path, its permission rule and its status codes. These responses get the new fields:

| Endpoint | Purpose | Access |
|---|---|---|
| `POST /api/workflows` | The make of a workflow | The rule "member" |
| `GET`, `PUT` and `PATCH /api/workflows/{key}` | The read and the change | View, Edit |
| `POST /api/workflows/check` | The check | A session JWT, and Edit with a workflow key |
| `POST /api/workflow-templates` | The make of a workflow template | The rule "member", and View on the workflow |
| `POST /api/workflow-templates/upload` | The upload | The rule "member" |
| `GET` and `PATCH /api/workflow-templates/{key}` | The read and the change | View, Edit |
| `POST /api/workflow-templates/{key}/workflows` | The use | The rule "member" and View |
| `GET /api/runs/{run}` | The run record | View on the workflow |

The OpenAPI document describes the 2 fields and names each cause. There is no new collection, no index, no setting, no bootstrap property and no new dependency.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WLR-01 | Unit tests of the rules: a stop script in each field that accepts a script, and the order and the limits of the warnings. 1 full-application test for each endpoint of the table |
| WLR-02 | Full-application test: a repair with `PUT` and with `PATCH`, and a second open place that stays |
| WLR-03 | Unit tests of the converter with the real rules of a save: 1 example for each cause. 1 full-application upload with an XML body |
| WLR-04 | Unit tests of the converter |
| WLR-05 | Unit tests of the converter. 1 full-application test that reads each response and the application log |
| WLR-06 | Unit tests of the checks at the turn. 1 full-application test with the fake external system, which must get no request |
| WLR-07 | Full-application test: the repair of each place, and a run that sends its requests |
| WLR-08 | Full-application test: the download of a template file and its upload |

More tests:

- **A hostile file:** very many references without a rule in 1 text, very many variables, and 1 large code with very many targets. The converter must end in a short time, and the size limit of a template file must stop it.
- **A hostile name:** a header name, a variable line and a reference with a line end of JavaScript. Each line of the code except the last one must stay a comment.
- **The last line:** an unknown text gives `other`, and a changed form gives no open place. A converted script never gives one.
- **100 warnings:** typed credentials, removed parts and open places together keep the order of the spec.
- **The expected sample files** get the new last lines and the new comment lines.

The tests use the sample template files, the fixture of the old template files, the fake script engine and the fake external system of `testsupport`. The workflows-test-run spec gives the endpoint of a test run, and a test run gets the same turn as each other run (decision 75). Thus the test of WLR-06.2 is in that feature.

## Risks

| Risk | How the plan handles it |
|---|---|
| A new comment line shows a typed credential. | A line has only a color with hexadecimal digits, an alias, a reference that is the full text, or the path of a field. A text around a reference and the value of a field never go there. |
| A text of the file ends a comment line, and the rest becomes code. | Each line goes through the same step that makes the comment of the old text. |
| The lines alone are longer than the code of a script can be. | The spec says which lines stay. The converter counts the last line of the code first, so it always stays. |
| A field binding has very many targets, and each one gets its own comment. | Each stop script counts for the size of the converted file, and above the limit the upload refuses the file. |
| A step without an HTTP method or a URL becomes a stop script, so its alias names no node. | The spec gives its color no line. The converter knows these steps before the first conversion. |
| The early aliases get other numbers than the aliases of the nodes in the expected sample files. | The converter gives them in the order of the steps. The sample files show a difference. |
| A very large workflow makes each read slower. | The search reads only the end of each code, and the examination has the list of the scripts already. |
| A rule without its own cause gives an incorrect repair text. | It gives `other`, whose text is always correct. |

## Definition of done
- Each criterion of spec.md has a test that passes. The 1 exception is the test run of WLR-06.2, whose test is in the feature workflows-test-run.
- `./gradlew build` is green.
- The hand tests of tasks.md are done. They upload the reviewer's own old files on the computer of the reviewer, and the report gives only counts.
- The OpenAPI document names `cause`, `repair` and each cause.
- The architecture document names the open places in the workflow storage, the workflow templates and the Execution Dispatcher. The document of the execution engine names the check before a run.
