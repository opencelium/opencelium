# Workflows: the scripts

## User story
As an OpenCelium user, I want to write JavaScript in a workflow, so that a node can use a value that an expression cannot calculate.

## Context
An expression has no arithmetic, no loops and no dates (workflows-expressions spec). A workflow often calculates a price or joins 2 lists. A script with a mistake cannot run, so core refuses it at the save. Sections 3.3, 3.4 and 6.1 of the architecture document apply, and section 12 of the [engine document](../../execution-engine-arch.md).

## Scope
This spec gives the form of a script, and its check at each save and in the check endpoint. The workflows spec gives a save, and the form of an error and of a warning.

A **script** is JavaScript code with a list of its inputs. It has 2 forms:

- A **script node** gives its result to later nodes.
- A `$oc_script` object gives its result to 1 field, the condition of an IF or the list of a LOOP.

The **script engine** is the program that reads and runs the code (decision 80). In the self-host mode, it is QuickJS by default. In the cloud mode, it is a separate script service.

```json
{
  "nodes": {
    "script_1": {
      "type": "script", "name": "Count the open tickets",
      "inputs": { "tickets": "{#getTickets_1.rs.body.$.result}" },
      "code": "const open = tickets.filter(t => t.state === 'open');\nreturn { open: open.length };"
    },
    "createReport_1": {
      "type": "operation", "connector": "8b20d4", "method": "POST", "url": "{url}/reports",
      "request": { "body": {
        "Open": "{#script_1.result.$.open}",
        "Phone": { "$oc_script": {
          "inputs": { "raw": "{#getUser_1.rs.body.$.phone}" },
          "code": "return raw.replace(/[^0-9+]/g, '');"
        } }
      } }
    }
  }
}
```

1 text can hold the results of more than 1 script node:

```json
"createTicket_1": {
  "type": "operation", "connector": "8b20d4", "method": "POST",
  "url": "{url}/{#script_1.result.$.area}/{#script_2.result.$.type}/tickets",
  "request": {
    "header": { "X-Source": "{#script_1.result.$.system}-{#script_3.result.$.version}" },
    "body": {
      "title": "{#script_2.result.$.title}",
      "text": "Host {#script_1.result.$.host}, owner {#script_3.result.$.owner}",
      "items": "{#script_4.result}"
    }
  }
}
```

A script can also be the full URL or a condition:

```json
"url": { "$oc_script": {
  "inputs": { "base": { "$oc_expr": "{url}" }, "ticket": "{#getTicket_1.rs.body.$}" },
  "code": "const kind = ticket.type === 'incident' ? 'incidents' : 'requests';\nreturn base + '/' + kind + '/' + encodeURIComponent(ticket.id);"
} }

"condition": { "$oc_script": {
  "inputs": { "old": "{#getUser_1.rs.body.$.phone}", "current": "{#getContact_1.rs.body.$.phone}" },
  "code": "const clean = p => p.replace(/[^0-9+]/g, '');\nreturn clean(old) !== clean(current);"
} }
```

| Field | Value |
|---|---|
| `code` | Necessary. The body of 1 JavaScript function. `return` gives the result. |
| `inputs` | Optional. An object with 1 field for each input. The code reads an input as a variable with this name. |

- The code uses the strict mode of JavaScript. Thus each variable must have a declaration, and some old forms are syntax errors, for example `with`. The reason: core can then examine the code without a run.
- A script node has no field in `order`, and it can have a `name`.
- A `$oc_script` object has only the key `$oc_script`. It is 1 of these values:
  - 1 path parameter, query parameter or header
  - the full `body`, or a value in it
  - the full `url`, `condition` or `items`
- `contentType` accepts no script, but it can hold a reference to a result.

**A script as the `url`.** The script gives the full URL with its address.

- Such a `url` has no `:name` part. Thus a path parameter is error 4 of the workflows spec.
- Core cannot examine its address at a save. Thus a secret global variable in the same node is error 4 of the global-variables spec.
- The engine refuses a username or a password in it at a run, because core cannot find them (workflows-request spec).
- The code must encode the value of another system, for example with `encodeURIComponent`. A `/` in such a value changes the URL.

**The inputs.**

- An input name is an ID of the invoker-format spec, but without `-`. It is not a reserved word of the strict mode of JavaScript, for example `class` or `let`, and it is not `eval`, `arguments` or `await`. The script engine reads the code as a JavaScript module, and a module reserves `await`.
- The value of an input is a JSON value. A text in it can hold references. A `$oc_expr` object in it is an expression.
- A script gets no secret. Thus a reference to a secret global variable in an input is error 3 of the global-variables spec, also in a header.
- In an input, a placeholder is only text. An expression gives the value of a public item, for example `{ "$oc_expr": "{url}" }`.
- The engine reads no reference in `code`. The list of the inputs is necessary, because the engine must know which values it keeps.

**The result of a script node.** `result` is a new part of a reference:

| Reference | Value | Rule for the reader |
|---|---|---|
| `{#script_1.result}` | The full result | After that node |
| `{#script_1.result.$.open}` | A part of the result | After that node |
| `{#script_1[*].result.$.open}` | The value of each round | After the LOOP of that node |

Each other rule for a reference of the workflows spec applies. Only a script node has `result`, and it has no `rs` and no `rq`.

**The errors.** Core refuses a save in these cases:

1. A field of a script is unknown, missing or incorrect, or `code` has only white space.
2. `code` has a syntax error. Code that closes its function has one too, because the code after it is outside the script.
3. A script or its check is above a limit, or the code is too deep for the script engine.
4. A `$oc_script` object is in an input of a script, or it is the full `path`, `query` or `header`.
5. A `$oc_script` object is the value of a header `Authorization`, `Proxy-Authorization` or `Cookie`. Core cannot examine the result of a script, so it cannot apply the rule of a clear-text credential there.
6. In the cloud mode, a script is new or changed, and the installation has no script service (assumption). QuickJS never replaces it, because a tenant must not get a path to the secrets of another tenant.

| Fixed limit (assumption) | Value |
|---|---|
| Characters of the code of 1 script | 50,000 |
| Characters of the code of all scripts of a draft | 500,000 |
| Scripts of a draft | 500 |
| Inputs of 1 script | 50 |
| Time of the check of 1 script | 1 second |
| Memory of the check of 1 script | 32 MB |
| Requests of 1 OpenCelium user whose scripts core examines at the same time | 1 |
| Wait of 1 request for a free place, for all its scripts together | 5 seconds |

- For each script, core gives the first error of its code.
- Core examines the code only in a new or changed node (workflows spec). Thus a new script engine does not stop the save of a stored script.
- After the first check above the time or the memory limit, core examines the code of no more scripts.
- Core examines only a few scripts at the same time. A request that waits longer than the limit gets the status code 503, and core keeps nothing. The reason: saves that wait must not hold each thread of core.
- A second request of the same OpenCelium user waits for the end of the first check. This wait is a part of the wait for a free place. The reason: 1 OpenCelium user must not use all places.
- Error 2 also has the field `line`, the number of the line in the code, from 1. An error in a regular expression can have no `line`, because the script engine gives none.
- Core uses the script engine that also runs the script. Thus each installation has 1 JavaScript for the check and for the run.
- The `message` of error 2 gives the cause as the script engine gives it. It can hold a word of the code, because only the sender reads it.
- This `message` has 200 characters or less (assumption). When core cannot read the cause, the `message` is fixed, and the error has no `line`.
- Core examines the code together with its input names. Thus `const tickets` with an input `tickets` is a syntax error.
- The check does not run the code. An unknown variable, a variable without a declaration or a missing `return` gives no error at a save.

**The warnings.** Core keeps the workflow with a warning in these cases:

1. `code` holds `{#`. The engine does not replace such a text.
2. In an `operation` node, a text in an input holds a placeholder outside an expression.

**The access.** An OpenCelium user who can change a workflow can write a script in it (workflows-access spec). No other permission and no setting is necessary, because a script is a part of its workflow, the same as each other node. The rules for a change by another OpenCelium user also apply to a script node. No application log line holds the code of a script.

**Accepted risks.**

- Core does not find a credential that an OpenCelium user types into `code` or into an input. Each OpenCelium user with `view` on the workflow can read it. A reference to the result of a script node can also put it into the 3 headers of error 5.
- No setting turns the scripts off. In the self-host mode, QuickJS runs in the process of core and of the engine. If it has a vulnerability, an admin must install an update or stop OpenCelium.
- 2 script engines can accept different JavaScript and give a different message. Thus a self-host installation can refuse a script that the cloud mode accepts.

## Acceptance criteria

### The form

- **WSC-01** Given the 2 forms of a script, when the owner saves, then core must keep them as sent.
  1. A script without `inputs`, or as `url`, `condition` or `items`, gives no error.
  2. An unknown field gives an error.
  3. A cloud mode without a script service gives an error.
- **WSC-02** Given a syntax error in `code`, when the owner saves the workflow, then core must refuse it.
  1. The error gives the `line`.
  2. The check endpoint gives the same error.
  3. Code that closes its function gives an error, and no script engine runs it.
- **WSC-03** Given a script above a limit, when the owner saves the workflow, then core must refuse it.
  1. Core does not examine the code of a node without a change.
  2. A request with a wait above its limit gets 503.
  3. While core examines the scripts of 1 request, a second request of the same OpenCelium user waits. A request of another OpenCelium user does not wait for it.
- **WSC-04** Given a `$oc_script` object in the header `Authorization`, when the owner saves, then core must refuse the workflow.
  1. The full `header` as a script gives an error.
  2. A script in an input gives an error.
  3. A path parameter gives an error when `url` is a script.

### The references

- **WSC-05** Given a reference to the result of an earlier script node, when the owner saves, then core must keep it.
  1. A script node after the reader gives an error.
  2. `rs` of a script node and `result` of an `operation` node give an error.
- **WSC-06** Given an input with a reference to a later node, when the owner saves, then core must refuse the workflow.
  1. An incorrect expression in an input gives an error.
- **WSC-07** Given a secret global variable in an input, when the owner saves, then core must refuse the workflow.
  1. A script in a header of a `request` node gives the same error.
  2. The variable in a header gives an error when `url` is a script.
- **WSC-08** Given `{#` in `code`, when the owner saves the workflow, then the response must have a warning.
  1. A read gives the same warning.
  2. A placeholder in an input of an `operation` node gives a warning.

### The access

- **WSC-09** Given `edit`, when an OpenCelium user without a role adds a script, then core must keep it.
  1. With `view`, the status code is 403.
  2. A connector without `execute` gives the error of the workflows-access spec.

## Out of scope
- The run of a script: its inputs, its result, its errors, its limits, its log lines, and dates. An engine that cannot run a script refuses such a run before its first request.
- The scripts of an earlier OpenCelium version.
- An endpoint that runs a script, and other script languages.
- The script service of the cloud mode, and a save when it does not answer.
- The code editor of the frontend.

## Decisions that apply
Decisions 3, 13, 19, 23, 55, 61, 62, 64, 65, 68, 69, 70, 72, 73, 74, 76, 80 and 81.

A new record is necessary for the script engine: QuickJS by default, and a script service in the cloud mode (decision 80). These features must follow it: this spec, the run of a script, the script service and the change of old scripts. Rejected: GraalJS with an isolate, because it has native code for each platform, and Nashorn, because it cannot stop a script without an end. It closes the open decision "The scripts" of the engine document.

This feature changes 2 clauses of decision 61: the node types and the key `$oc_script`. It also changes the clause of decision 62 on the placeholders, and the clause of decision 64 on the place.

## Open questions
None.
