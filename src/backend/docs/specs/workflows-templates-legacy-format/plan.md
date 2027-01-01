# Workflow templates: the legacy format: the plan

## Approach
The upload gets 1 more step before its examination. When the body is an old template file, the converter makes the body of a template file from it, in memory. Then the upload continues with this body as with each other template file. The converter works in 3 steps. It reads the old steps and gives each one its place in the order and its alias. Then it converts the requests, the references and the field bindings, because a reference can name each alias only after the first step. At the end, the rules of a save examine the converted draft, and each refused part becomes a stop script. Thus the converter repeats no rule of a save. Each stop script and each removed part gives a conversion warning, and the response of the upload shows them.

## Modules and packages

| Package | Change |
|---|---|
| `core.workflow.legacy` (new) | The converter: the order, the requests, the references, the LOOPs, the field bindings, the stop scripts |
| `core.workflow.template` | The upload calls the converter, and the response gets its warnings |
| `core.workflow.rules` | The 2 warning codes and the list of the conversion warnings. 1 operation gives the place of a stop script for the path of an error. 1 examination of a draft accepts each code, only for the converter |
| `core.workflow.shared` | The 2 new errors, and the description of the 2 warning codes |
| `core.invoker.names` (new) | The ID of an old operation name and the decoding of an old query, with the published name `invoker::legacy-names` |

The converter is in `core`, because only the upload uses it, and no worker reads a template file. It is not in `core.workflow.template`: that part has the endpoints, the service and the repository, and the converter uses none of them. `template` uses `legacy`, and `legacy` uses `rules`, never the reverse.

The feature `workflow` adds `invoker::legacy-names` to its list. This makes no dependency cycle, because `invoker` does not use `workflow`.

The 2 deployment shapes have no difference, because a run gets a normal workflow.

The workflows-templates-legacy-logic spec changes 4 places of the converter. They are a condition, the `items` of a LOOP, the script of a field binding, and a reference to the element of a LOOP. Each one is 1 class in `legacy`. An interface is not necessary.

## Decisions

1. **The ID of an operation.** A node must name the operation with the ID that the old-invoker converter gives to it. Where is this rule? Options: (a) `invoker` opens it with the name `invoker::legacy-names`, and the 2 converters use it. (b) it moves to `common.invoker`. (c) `core.workflow.legacy` has a copy. Recommended: (a), because the rule then exists 1 time, in the feature that owns the invokers. `common` holds the contracts of core and the workers, and no worker needs this rule. With (c), a change of 1 copy gives nodes without an operation, and no error shows it.
   Held by: test WTL-05. It converts an old invoker file and an old template file with the same operation names, and compares the IDs. Build: the test of the feature boundaries permits this name only for `workflow`.
2. **The parts that a save refuses.** How does the converter find them? Options: (a) it examines the converted draft with the rules of a save, and puts a stop script at the path of each error. It repeats this until no error is left. (b) it examines each part itself before it writes the part. Recommended: (a). With (b), the converter has a second copy of many rules. Each new rule of a save then refuses old files without a stop script. The largest real file needs approximately 5 examinations, and 10 is the fixed limit for a hostile file. When an error returns, the repair goes 1 place up: the value around the part, the `script` node before the node, then the node. An error without a place, or after examination 10, refuses the file (the refused files of the spec, number 3).
   Held by: test WTL-03, with more than 100 refused parts in 1 file. More cases are an error that returns, for example for a key with U+0000, and a file at examination 10.
3. **The script engine during the conversion.** The examination of a save checks the code of each script, and this check can wait for a thread. Options: (a) only the last examination, which the upload does itself, uses the script engine. (b) each examination uses it. Recommended: (a), because 1 upload then waits for the script engine only 1 time. The code of a stop script is always correct, so the earlier examinations accept each code. The workflows-templates-legacy-logic feature converts real code, and its plan decides this point again for that code.
   Held by: a full-application test that counts the checks of the script engine.
4. **The sample files.** Options: (a) small files that we write, with the structure of the real files and with invented names and values. (b) real files of customers, with replaced values. Recommended: (a). In a real file, a person must find each customer name, host name and credential, and 1 missed value stays in the git history. Each pair is 1 old file and 1 expected file in the test resources, as for the old invoker files. A person writes the expected file from the spec. A file that the converter writes proves nothing.
   Held by: test WTL-09 for the result. Review for the content.
5. **The size of the result.** A short old reference can become a long one, because each finished LOOP around the method adds a round selector. With many LOOPs in each other, 10 MB can become 200 MB. Options: (a) the converter counts the characters that it writes, and stops above the limit of a template file. (b) only the upload measures the complete result. Recommended: (a), because with (b) 1 upload can fill the memory of core before the check. The count includes the stop scripts of the repairs, and it is never above the real size.
   Held by: 2 unit tests. 1 file grows above the limit. 1 file directly below the limit has repairs, and the upload accepts it.

## Interfaces and contracts

**The contracts, by responsibility:**

- **The converter** gets the body of the upload and the examination of a draft. It gives the converted body with its warnings, or a refusal. The refusals are an unknown version, an incorrect or incomplete old template, and a result above the limit. It has no state and no access to the database.
- **The recognition of an old file** looks only at the fields `connection` and `format`. It comes before the refusal of an unknown `format`.
- **The old names** of `invoker::legacy-names` give the ID for 1 operation name, and the decoded pairs of 1 old query. They read no invoker. The old-invoker converter adds the number for 2 equal IDs, because only it knows all operations.
- **The conversion warnings** use the entry form of the other warnings, with the limits of the number and of the characters of the paths. The path is the JSON Pointer in the converted template file. For a removed part, it is the path that the part would have.

No type of `core.workflow.legacy` shows a value of the file in its text form, because a log line can show the text of a record.

**The endpoint.** `POST /api/workflow-templates/upload` keeps its path, its permission rule "member" and its status codes. Its description gets the old template file, the 2 warning codes and these errors:

| Status | Code | Case |
|---|---|---|
| 400 | `invalid-old-template` | The refused files of the spec, number 2. The field `index` has the index of the step, or `null` without one. |
| 400 | `incomplete-old-template` | Number 3. `index` and `step` name the step. |

The fields `index` and `step` repeat texts of the file. Thus core cuts each one to 100 characters, and its text form is empty. Spring writes this text form to the log at the levels DEBUG and TRACE.

**The errors of a converted file** have the code `invalid-workflow-template` and the path in the converted template file.

There is no new collection, no setting, no bootstrap property and no new dependency.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WTL-01 | Full-application tests with MongoDB: the upload, the download, the name in use. 1 log test with the web log at the level TRACE, also for each refusal |
| WTL-02 | Unit test for each incorrect index, each version and each incorrect field binding. 1 slice test for the form of the errors |
| WTL-03 | Unit tests of the converter with the real rules of a save. 1 full-application test: the upload, the use, and a run with the fake external system. This test also shows that a read has no conversion warning |
| WTL-04 | Unit test for each header with a credential and for a credential in `url`. It looks for the value in the full result |
| WTL-05, WTL-06, WTL-07, WTL-08 | Unit tests, with 1 example for each row and each rule of the spec |
| WTL-09 | 1 unit test for all pairs of the folder, so a new pair needs no code. 1 full-application test for the use |

More tests:

- **The code of a stop script:** with the real script engine, each stop script is correct and always stops. The comments in this test have a carriage return, U+2028 and U+2029, because JavaScript ends a comment line there.
- **The size and the time:** 3 files of 10 MB. They have very many references, opening braces, or LOOPs in each other.
- **An incorrect form:** each old field with another JSON type. It never gives an internal error. 1 more file has no method, and 1 has the key `$oc_script` in an old body.

A new fixture makes old template files for the tests: 1 correct file, and 1 operation for each change of it. The fake script engine and the fake external system of `testsupport` stay as they are.

## Risks

| Risk | How the plan handles it |
|---|---|
| A converted value is incorrect, and a run writes it into an external system. | A form without a rule gives a stop script, also when the converter can guess its meaning. The tests have an example for each such form. |
| A text of the old file becomes code, because it ends the comment of a stop script. | The writer of the stop script divides the text at each line end of JavaScript. The test above runs each such text. |
| A typed credential moves into the code of a stop script. | The writer takes only an old script, a condition or a reference. Each other part gives only its fixed message. |
| An old file has thousands of LOOPs in each other, and a recursion fills the stack. | The converter refuses an order that has more levels than a draft permits, before the conversion of the requests. |
| A hostile old reference needs much time. | The reader goes through a text 1 time and uses no regular expression. |
| A decoded text of a query makes a reference or a placeholder, for example `%7B%23`. | The escapes of the spec come after the decoding. A test has this text. |
| The sample files do not show a form that customers use. | The hand test converts the reviewer's own old files on the computer of the reviewer. The repository and the report get no content of them. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Architecture 3.4, block "Workflow templates", has this text in place of its sentence on the invoker feature: "It reads no invoker (decisions 44, 62). For an old template file, the converter uses the old names of the invoker feature, with the name `invoker::legacy-names`."
- Architecture 3.4, block "Invoker check", names the old names and their published name.
- The description of the upload endpoint names the old template file, its errors and its warnings.
- The reviewer confirms that no sample file has customer data, a host name or a credential.
