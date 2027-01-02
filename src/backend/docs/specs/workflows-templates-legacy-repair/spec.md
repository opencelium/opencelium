# Workflow templates: the repair of an old template file

## User story
As an OpenCelium user who uploaded an old template file, I want to see what to repair and what to enter, so that my workflow runs again.

## Context
The converter of old template files puts a stop script where it has no rule (workflows-templates-legacy-format spec). The OpenCelium user must know the cause and the repair before the first run. Sections 3.4, 6.1 and 6.2 of the architecture document apply.

## Scope
An **open place** is a place of a workflow or of a workflow template with a stop script. Core names each open place with its **cause** and its **repair text**, until an OpenCelium user repairs it.

**The stop script.** Its last line has the cause. Core finds an open place only by this line. The comment above it shows the old part:

```js
// {%#FFCFB5.(response).body.$.devices.device[0].name%}
// #FFCFB5: getDevices_1
throw new Error('Not converted: xml-response. Replace this script.');
```

- For old code, 1 line gives the reference of each variable, for example `// VAR_0 = #FFCFB5.(response).body.$.name`. Without it, the code is not clear.
- 1 line gives the alias of the node for each color. An OpenCelium user does not know the colors of the old file. An unknown color has no line, and a step without an HTTP method or a URL has none.
- When the comment is too long for a script, core cuts the old text, not these lines. When these lines alone are too long, the last ones are absent (assumption).
- A stop script can stand before a node, because a field of that node accepts no script. Then 1 line names each missing field, for example `// Missing in createCI_1: /request/header/Authorization`. The value of the field is not in the code, because it can be a credential.

**The warning.** Each open place gives 1 warning:

```json
{
  "alias": "createCI_1",
  "path": "/draft/nodes/createCI_1/request/body/Name",
  "code": "stop-script",
  "cause": "xml-response",
  "message": "The value comes from an XML response, and a path reads only JSON.",
  "repair": "Read the full response as a text in an input of a script, for example {#getUser_1.rs.body.$}. Find the value in this text, and return it."
}
```

- For a workflow, the make, each change, the read, the check endpoint and the use of a workflow template give these warnings.
- For a workflow template, the make, the upload, the change and the read give them.
- Each OpenCelium user who can read the nodes gets them.
- The limits for the warnings of the workflows spec apply. An open place above a limit comes into the list after other repairs.
- For a workflow, `stop-script` comes after the warnings of the settings, of the connectors and of the global variables, and before the other ones (assumption).
- For a workflow template, `possible-credential` comes first, then `part-removed`, then `stop-script` (assumption). The reason: an open place can do no damage, and each later read names it again.
- An open place stops no save, no use, no share and no download. A template file holds its stop scripts, so an upload in another installation gives the same warnings.

**The repair.** An open place is repaired when its stop script is not there. The OpenCelium user enters a value, an expression or another script, or removes the script node. The content of a workflow template does not change, so the repair is in the workflow.

**The causes.** The texts are fixed and have no value of the file. When a place has more than 1 cause, the first one in this table counts:

| `cause` | `message` | `repair` |
|---|---|---|
| `credential` | The old file has a typed credential, and a workflow does not accept it. | Enter the missing header with a placeholder of the connector, for example {token}. In a request node, use a secret global variable with the address of the node. Then remove this script node. |
| `refused` | The converted part breaks a rule of a workflow. | Enter this part again. A save names each error. Then remove the script node, if there is one. |
| `xml-response` | The value comes from an XML response, and a path reads only JSON. | Read the full response as a text in an input of a script, for example {#getUser_1.rs.body.$}. Find the value in this text, and return it. |
| `xml-request` | OpenCelium cannot make an XML body from fields. | Enter the XML as 1 text in the body. Set contentType to text/plain, and the header Content-Type to application/xml. Ignore the warning about the 2 formats. |
| `global-variable-write` | Core has no rule for a change of a global variable. | Remove this change, and keep the other code. An OpenCelium user can change the value in the global variable. |
| `other-language` | The old code is not JavaScript. | Write the code again in JavaScript, and return the value. |
| `unknown-source` | The old file does not tell correctly which step or field gives the value. | Enter the reference to the node and its field. |
| `unknown-round` | The reference reads a LOOP that is not around this node, or that goes through other data. | Enter a reference to the correct LOOP, or move this node into that LOOP. |
| `two-lists` | The condition compares 2 lists. | Select 1 element of 1 list, for example with [0], or examine each element in a LOOP. |
| `dates` | The condition compares dates, and an expression has no dates. | Compare the dates in a script that returns true or false. |
| `condition` | Core has no rule for this condition. | Enter an expression, or a script that returns true or false. |
| `list` | Core has no rule for the list of this LOOP. | Enter a reference to a list, or a script that returns a list. |
| `code` | Core cannot convert this code. | Correct the code in the comment, give each variable as an input, and return the value. |
| `jump` | A workflow has no jump. | Build the same order with an IF or a LOOP. Then remove this script node. |
| `webhook-step` | A webhook is not a node of a workflow. | Make a webhook for this workflow, and read its data with a reference, for example {#webhook.body.$.id}. Then remove this script node. |
| `unknown-step` | Core does not know this type of step. | Add the correct node. Then remove this script node. |
| `other` | Core has no rule for this part. | Enter this part again. |

More cases of a cause:

- `refused`: each converted part that a save refuses, also a condition and a `url` with a password, but not code.
- A full body or all headers without a rule: always `xml-request` or `other`, also when this part reads an XML response. The reason: the repair is for the full part (assumption).
- `global-variable-write`: an entry of `globalWrites`, and code with `set(...)`.
- `other-language`: also code without a language.
- `unknown-source`: an unknown color, an incorrect reference, and a field binding with 2 references and no code. The color of a step without an HTTP method or a URL gives it too.
- `unknown-round`: also an unknown letter.
- `two-lists`: also `ContainsSubStr` with a list on the right side.
- `code`: code that a save refuses, a call such as `VAR_1(VAR_0)`, and a `ref(...)` or a line of a variable in another form.
- `other`: a `fail.` reference, and a last line with a text that is no cause of the table.

**The start of a run.** At the turn of a run, core examines the workflow for open places (workflows-run-start spec). Each open place gives 1 error with the fields of the warning, and the run fails before its first request. The reason: an external system must not get only a part of the data.

- This applies to each start, also of a test run, by a schedule and by a webhook.
- An open place counts also in a branch that the run possibly does not reach.
- These errors come after the errors of the other checks, and the limits of that spec apply.
- To do a test of the first nodes, an OpenCelium user can put another script into the open place.

**Accepted risks.**

- Core knows only how to repair a place, not the correct value.
- The comment keeps an old alias when an OpenCelium user changes the alias of that node.
- A schedule or a webhook of such a workflow gives 1 failed run for each start.
- An OpenCelium user can change the form of the last line. Then a run stops there with `script-failed`.
- A node with paging fails at an XML response (workflows-request spec). There, the repair of `xml-response` does not help.
- The texts are only in English. An HTTP client can show its own text for each `cause`.

## Acceptance criteria

### The guide

- **WLR-01** Given a workflow with an open place, when an OpenCelium user reads it, then a warning must give its repair.
  1. It has the `cause` and the 2 texts.
  2. A save, a check and a read of its workflow template give the same warning.
- **WLR-02** Given an open place, when the owner of the workflow repairs it, then a save must not name it.
  1. Each other open place keeps its warning.
- **WLR-03** Given an old part without a rule, when core converts it, then the warning must have its cause.
  1. A value from an XML response gives `xml-response`, also in a condition and in a LOOP.
  2. A step with an XML body gives `xml-request`, and the upload gets 201.
- **WLR-04** Given a reference with a known color, when core makes a stop script, then its comment must name the node.
  1. For old code, it gives the reference of each variable.
- **WLR-05** Given a typed credential in `Authorization`, when core converts the file, then the comment must name the missing field.
  1. It names the node too.
  2. No response and no application log line has the value.

### The start of a run

- **WLR-06** Given a workflow with 2 open places, when a run gets its turn, then it must name both places.
  1. It is `failed`, and no external system gets a request.
  2. A test run gives the same result.
  3. An open place in a branch that is not reached counts.
- **WLR-07** Given a workflow whose open places are all repaired, when a run gets its turn, then it must start.

### The template file

- **WLR-08** Given a template file with an open place, when an OpenCelium user uploads it, then a warning must name it.

## Out of scope
- A conversion rule for more old parts.
- An XML body from fields, and a path into an XML response.
- An automatic repair.
- The warning `part-removed` at a later read.
- The screens of the frontend.

## Decisions that apply
Decisions 6, 19, 23, 40, 61, 62, 64, 70, 73, 75, 80 and 82.

## Open questions
None.
