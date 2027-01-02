# Workflows

## User story
As an OpenCelium user, I want to make, read, change and delete my workflows, so that I can connect my systems.

## Context
An invoker only helps an OpenCelium user to fill a node. A workflow with a wrong reference or a broken order cannot run, so core refuses it. Sections 3.4, 6.1, 6.3 and 6.7 of the architecture document apply.

## Scope
Each endpoint uses only the workflows of the current tenant (decision 15). A session JWT is sufficient, but the make needs the role `MEMBER` or `ADMIN`.

```http
POST   /api/workflows          the make
GET    /api/workflows          the list
GET    /api/workflows/{key}    the read
PUT    /api/workflows/{key}    the change of the full workflow
PATCH  /api/workflows/{key}    the change of some parts
DELETE /api/workflows/{key}    the delete
POST   /api/workflows/check    the check without a save
```

A **save** is a make or a change. The make and `PUT` have this body:

```json
{
  "name": "Sync tickets to CMDB",
  "description": "Makes a CI for each open ticket.",
  "draft": {
    "nodes": {
      "getTickets_1": {
        "type": "operation", "name": "Get tickets", "connector": "6f1c2a", "operation": "getTickets",
        "method": "GET", "url": "{url}/tickets",
        "request": { "query": { "state": "new" }, "header": { "Authorization": "{token}" } }
      },
      "loop_1": { "type": "loop", "items": "{#getTickets_1.rs.body.$.result[*]}", "concurrency": 10 },
      "if_1": { "type": "if", "condition": "{#loop_1.item.$.state} == 'open'" },
      "createCI_1": {
        "type": "operation", "connector": "8b20d4", "operation": "createConfigItem",
        "method": "POST", "url": "{url}/objects",
        "request": {
          "body": {
            "Title": "Ticket {#loop_1.item.$.id}",
            "Email": { "$oc_expr": "{#loop_1.item.$.email} orElse 'none'" }
          }
        }
      },
      "parallel_1": { "type": "parallel" },
      "updateTicket_1": {
        "type": "operation", "name": "Close ticket", "connector": "6f1c2a", "operation": "updateTicket",
        "method": "POST", "url": "{url}/tickets/:ticketId/close",
        "request": { "path": { "ticketId": "{#loop_1.item.$.id}" }, "header": { "Authorization": "{token}" }, "body": { "CI": "{#createCI_1.rs.body.$.id}" } }
      },
      "request_1": {
        "type": "request", "method": "POST", "url": "https://chat.example.com/channels/:channel",
        "request": { "path": { "channel": "support" }, "body": { "text": "CI {#createCI_1.rs.body.$.id}" } }
      }
    },
    "order": [
      { "alias": "getTickets_1" },
      { "alias": "loop_1", "body": [
        { "alias": "if_1",
          "then": [
            { "alias": "createCI_1" },
            { "alias": "parallel_1", "branches": [ [ { "alias": "updateTicket_1" } ], [ { "alias": "request_1" } ] ] }
          ],
          "else": [] }
      ] }
    ],
    "layout": { "getTickets_1": { "x": 80, "y": 120 } }
  }
}
```

- `name` and `description` follow the rules of the connectors spec.
- `settings` is optional. The workflows-settings spec gives its fields, their rules, and the `path` of their errors and warnings. It also gives the field `appliedSettings` of the read form.
- `nodes` holds 1 node or more, by alias. An **alias** is an ID of the invoker-format spec, but not `global`, `webhook` or `run`.
- `order` holds each alias 1 time, in 20 levels or less.
- `layout` is optional and holds drawing data by alias. Core removes the entries of unknown aliases.

| `type` | Fields | Fields in `order` |
|---|---|---|
| `operation` | `connector` (its key), the fields of `request`, optional `operation` (the ID of an operation of the invoker), `timeoutSeconds`, `retry`, `onError` and `split` | None |
| `request` | `method`, `url` (`http`, `https` or a reference at the start, or a script), optional `protocol` (only `http`), `contentType`, `request`, `timeoutSeconds`, `retry`, `onError` and `split` | None |
| `if` | `condition` | `then`, `else` |
| `loop` | `items`, optional `concurrency` (1 to 50, assumption) | `body` |
| `parallel` | None | `branches`, 2 or more |
| `script` | `code`, optional `inputs` (workflows-scripts spec) | None |

A node can have a `name` of 100 characters or less. The workflows-run-errors spec gives the values of `onError`, and the workflows-run-retry spec the ones of `timeoutSeconds` and `retry`. The workflows-run-split spec gives the fields of `split` and its errors at a save. `request` can have `path`, `query`, `header` and `body`. Its values are JSON. A text in these values, `url` and `contentType` can hold references. `method` and the name of a header or of a `body` field hold no reference and no placeholder. The engine sends such a text without a change. In an `operation` node, a **placeholder** `{name}` gives the value of that item of the connector at an execution, also at the start of `url`. Without that item, the engine sends it as text.

**The format of the body.** `contentType`, the header `Content-Type` and `application/json` can give the format of `request.body`. The first one with a format counts. The body kinds of the invokers-format spec are the formats. A media type with a reference or a placeholder has no format.

The engine sends a header `Content-Type` as typed. If a request with a body does not have it, the engine sends the media type that counts. The stored workflow does not change.

A draft has 100 levels or less. A number has 34 digits or less, and an exponent that the database keeps without a change. A text and a key have no half of a surrogate pair. A key does not hold the character U+0000.

An **expression** (OCEL) is an object with only the key `$oc_expr` and a text. A text in `condition` or `items` is always an expression. The workflows-expressions spec gives its errors and its warnings, and tells which references and placeholders in it count.

A **script** is JavaScript code with its inputs, in a `script` node or in an object with only the key `$oc_script`. Such an object can also be the full `url`, `condition` or `items`. The workflows-scripts spec gives its errors and its warnings, and tells which references and placeholders in it count. Another `$oc_` key is an error.

**The references.** The **reader** is the node with the reference.

| Reference | Value | Rule for the reader |
|---|---|---|
| `{#createCI_1.rs.body.$.id}` | A response part: `status`, `header` or `body` | After that node |
| `{#createCI_1.rq.body.$.Title}` | A part of the `request` of the node: `path`, `query`, `header` or `body` | After that node |
| `{#createCI_1.failed}` | `true` or `false`: the request of an `operation` or a `request` node failed (workflows-run-errors spec) | After that node |
| `{#loop_1.item.$.id}`, `{#loop_1.index}` | The element and the number of the round | In that LOOP |
| `{#createCI_1[*].rs.body.$.id}` | The value of each round | After the LOOP of that node |
| `{#script_1.result.$.open}` | The result of a script node, or a part of it (workflows-scripts spec) | After that node |
| `{#webhook.body.$.id}`, `{#global.limit}` | Start data (`query`, `header` or `body`), or a global variable | None |

- "After" is later in `order`, but not in another branch of the same IF or Parallel.
- A **round selector** is `[*]`, a number (`[-1]` is the last round) or an index, for example `[{#loop_2.index}]`. A reference has 1 round selector for each LOOP around the node that is not around the reader. For a node with `split`, the workflows-run-split spec also gives a **request selector** after them.
- A reference can end without a path. It gives the full value: `{#loop_1.item}` is equal to `{#loop_1.item.$}`. A path starts with `$`: `{#loop_1.item.id}` has a wrong form.
- After `$`, the path rules of the invoker-format spec apply, and a bracket can hold an index. Only a filter of a path can hold a function, and only `length()`. In a path with a filter, core also refuses a quoted text that looks like another function, for example `'a.sum(x)'`. Such a text has a function name with `(` directly after `.`, `]`, `)` or `*`. An expression has its own functions (workflows-expressions spec). `?` at the end permits a missing value. `{##` gives the text `{#`.
- The references of a draft have 1,000 **filter conditions** or less together (assumption). A filter condition is 1 test in a filter: `[?(@.a == 1 && @.b)]` has 2. Core counts each `?`, `&&` and `||` of a path, also in a quoted text of the path. Core examines no reference after this limit, and no reference in a text after one with a wrong form.

**The errors.** Core refuses a save in these cases:

1. A field is unknown, missing or incorrect.
2. `order` breaks its rules or does not agree with the node types.
3. A reference has a wrong form, an unknown node or a wrong reader. Or the references have too many filter conditions.
4. `url` and `request.path` have different `:name` parts. Or a query name holds a reference or occurs 2 times.
5. A node has a clear-text credential. This is a username or a password in `url`, or a value of a header `Authorization`, `Proxy-Authorization` or `Cookie`, without a reference. In an `operation` node, a placeholder also passes, with each name.
6. A new or changed node has an unknown connector, or the sender has no `execute` on it.

Core compares no node with an invoker. Thus the type of a value, a field of a body and the value of `operation` give no error and no warning. The exception is a placeholder in an expression (workflows-expressions spec).

**The warnings.** Core keeps the workflow with a warning in these cases:

1. A node without a change has error 6. A node has a change when a field other than `name` differs from the stored node of its alias. For a change by a sender who is not the owner, the workflows-access spec gives the exception.
2. An IF, a LOOP or a branch of a Parallel holds no node.
3. `contentType` and the header `Content-Type` of a node have different formats.
4. A node has `retry`, and a repeat of its request can do damage (workflows-run-retry spec).
5. A node has a stop script from an old template file (workflows-templates-legacy-repair spec).

Core keeps the nodes and the order as built, and adds no default value.

**The response.** A refused save gets 400 and the problem-details form (decisions 19, 23). `path` is a JSON Pointer:

```json
{ "code": "...", "warnings": [], "errors": [
  { "alias": "createCI_1", "path": "/draft/nodes/createCI_1/connector", "code": "...", "message": "..." } ] }
```

- An error of an expression also has a `position` (workflows-expressions spec).
- A response has 100 errors or less and 100 warnings or less. It has fewer when their paths have more than 1,000,000 characters together.
- In the warnings of a draft, the ones of the connectors come first, and then the ones of the global variables. The other warnings of the draft come after these 2 groups, so they do not hide them.
- A body with another media type than JSON gets 415.
- A make gets 201 and a change gets 200, with the read form and the header `ETag`.
- A read gives `key`, `name`, `description`, `owner`, `settings`, `appliedSettings`, `draft` and the `warnings` for the sender at that time. The list follows the connector list (connectors spec), without `invoker`.
- The check endpoint takes the body of a make and gives `errors` and `warnings`. With a `key`, it compares the nodes and the settings with that workflow.
- A workflow name in use gets 409. A workflow larger than 5 MB (assumption), or too large for the database, gets 413.
- No application log line holds a value of a node.
- Core handles 1 workflow request at a time for each OpenCelium user, until it sent the full response. This applies to the list, the read, the check, the make and the 2 changes. Another such request of the same user waits. After 5 seconds it gets 503 with the code `workflows-busy`, and core keeps nothing. When 10 requests of the user wait, the next one gets this response immediately.

**The change.** A change follows decision 40 with the header `If-Match`.

- `PUT` and the make ignore `key`, `owner`, `appliedSettings` and `warnings`.
- `PATCH` takes a JSON Patch (RFC 6902) with `add`, `remove`, `replace`, `move` and `test`, on `/name`, `/description`, `/settings` and `/draft`. It has 1,000 operations or less. Core applies all operations or none, and then examines the full workflow. A failed patch operation gets 409. More operations, or another operation, `path` or `from`, get 400.

**The access.** The workflows-access spec gives the access level for each endpoint, the workflows in the list and the field `access`. It also gives the response to a deleted sender. A delete examines no `If-Match`. Decision 60 gives the move to a new owner, with the name rule of the users-delete spec.

## Acceptance criteria

### The save

- **WFL-01** Given a valid workflow, when an OpenCelium user makes it, then the status code must be 201.
  1. The response holds the read form with a new workflow key.
  2. The sender is the owner.
  3. A workflow name in use gets 409.
  4. A deleted sender gets 401.
- **WFL-02** Given a workflow with 2 errors, when an OpenCelium user saves it, then the response must name the 2 errors.
  1. The status code is 400, and core keeps nothing.
  2. The check endpoint gives the same errors with 200.
- **WFL-03** Given a node that differs from its invoker, when the owner saves it, then core must keep it.
  1. A read gives the same nodes, order and layout.
  2. Outside an expression, the difference gives no error and no warning.
  3. Another format in the header `Content-Type` gives a warning.

### The errors

- **WFL-04** Given a node that is not in `order`, when the owner saves, then core must refuse the workflow.
  1. An alias that occurs 2 times gives an error.
  2. `then` in a LOOP entry gives an error.
- **WFL-05** Given a reference to a later node, when the owner saves, then core must refuse the workflow.
  1. An unknown alias and another branch give an error.
  2. `item` outside its LOOP gives an error.
  3. A wrong number of round selectors gives an error.
- **WFL-06** Given a new node with an unknown connector, when the owner saves, then core must refuse the workflow.
  1. A connector without `execute` gives only the same error.
  2. A clear-text credential gives an error.
  3. A node without a change gives a warning.

### The change, the delete and the access

- **WFL-07** Given a stored workflow, when its owner sends a change, then core must keep the full change or nothing.
  1. `PATCH` changes only the parts of its paths.
  2. A failed patch operation gets 409.
  3. An old revision number gets 412, before 409. No `If-Match` gets 428.
- **WFL-08** Given a workflow, when its owner deletes it, then the status code must be 204.
  1. A read gets 404.
- **WFL-09** Given no access to a workflow, when an OpenCelium user uses it, then the status code must be 404.
  1. An unknown workflow key gives the same response.
  2. The tenant admin has access.
  3. After the delete of its owner, the new owner has access.

### The requests of 1 user

- **WFL-10** Given a workflow request in progress, when the same OpenCelium user sends another one, then it must get 503.
  1. The other request waits 5 seconds or less. When the first one ends before that, core handles the other one.
  2. A request of another OpenCelium user does not wait.
  3. A delete and a request to the access do not wait.

## Out of scope
- The other node types, jumps, and a LOOP over an object.
- The form and the errors of a script (workflows-scripts spec).
- The effect of `timeoutSeconds` and `retry` on a request (workflows-run-retry spec), and the paging of a node.
- The effect of `onError` on a run (workflows-run-errors spec).
- The effect of `split` on the requests of a node (workflows-run-split spec).
- The share, the release, the history, the autosave and the execution of a workflow.
- A change of `layout` without a new revision number.
- The delete of a connector in use.
- The screens of the frontend, and the workflows of an earlier OpenCelium version.

## Decisions that apply
Decisions 3, 7, 8, 13, 15, 18, 19, 22, 23, 37, 38, 40, 41, 43, 48, 50, 55, 56, 60, 61 and 62.

Error 5 closes a part of the open decision "Credential safety of the raw request node". A `request` node gets its credential from a secret global variable in a header (global-variables spec).

## Open questions
2. Which values can the `method` of a node have? Assumption until the answer comes: each text (assumption).
