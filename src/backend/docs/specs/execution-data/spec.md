# Execution data

## User story
As an OpenCelium user, I want each reference in a workflow to give the correct value during a run, so that each node sends the correct data.

## Context
A workflow holds references, for example `{#createCI_1.rs.body.$.id}` (workflows spec). The calculation of an expression asks 1 contract for each value (decision 68), and this feature answers it. Sections 3.3, 6.1, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
The **execution data** holds the values of 1 run: the data from its start, and the values that later nodes read from each result. The node that asks with a reference, or with a placeholder in an expression, is the **reader**.

**The answer.** The answer is a value, the value `null`, **missing** with a reason, or an **error**. A value keeps its JSON type, and a number keeps each digit.

| Question | Value |
|---|---|
| `{#createCI_1.rs.status}`, `{#createCI_1.rs.header.$.Location}`, `{#createCI_1.rs.body.$.id}` | The status code as a number, a header as a text, a value of the response body |
| `{#createCI_1.rq.body.$.Title}` | A part of the `request` of the node, with the value of each reference and expression |
| `{#createCI_1.failed}` | `true` after a failed request, `false` after a correct one (workflows-run-errors spec) |
| `{#loop_1.item.$.id}`, `{#loop_1.index}` | The element and the number of the current round. The first round is 0. |
| `{#createCI_1[*].rs.body.$.id}` | A list with 1 value for each round |
| `{#createTickets_1[*].rs.body.$.id}` | For a node with `split`, a list with 1 value for each request (workflows-run-split spec) |
| `{#webhook.body.$.id}` | A value of the start data: `query`, `header` or `body` |
| `{#global.limit}` | The value at the start of the run |
| `{url}` in an expression | An item of the connector of the reader that is public at the time of the run |

With paging, the response is the 1 response of the invokers-pagination spec.

**The path.**

- A reference without a path gives the full value.
- A definite path gives the value at its place.
- Each other path, for example with a wildcard, gives a list. For a list of names, each element is 1 object with these names (assumption). An element form of a divided list gets 1 element of this list at a time (workflows-run-split spec).
- An index in a path, for example `[{#loop_2.index}]`, is the number of the current round.
- A path reads a body with a JSON media type and correct JSON. Each other body is a text. The body of a request is always a JSON value.
- The header rules of the invoker-format spec apply to each `header` part. A header with 2 values gives 1 text, with `, ` between them.

**The rounds.**

- In a LOOP, a reader gets the values of its own round.
- `[*]` gives the values in the order of the rounds. A round with a missing value gives `null`. A LOOP with 0 rounds gives an empty list.
- `[*][*]` gives 1 list for each outer round.
- `[0]`, `[-1]` and `[{#loop_2.index}]` give the value of 1 round. `[-1]` is the last round of the LOOP, also when that round has no value.
- For a node with `split`, a request selector selects requests as a round selector selects rounds (workflows-run-split spec).
- In an element form, the rounds of `[*]` can be the source list. A skipped round then gives no element (workflows-run-split spec).

**The reasons of a missing value.**

| Reason | Case |
|---|---|
| `not-executed` | The node or its LOOP did not execute, for example in the other branch of an IF. Or it has no response for the later nodes, for example after a timeout (workflows-run-errors spec). |
| `no-round` | The LOOP does not have that round, or the node with `split` does not have that request. |
| `no-part` | The request, the response or the start data does not have that part. |
| `no-variable` | The run has no global variable with that name (case-sensitive). |
| `no-item` | The node has no connector, or the placeholder names no public item with a value. |
| `not-readable` | A path other than `$` reads a body of a response or of the start data that is a text. |
| `no-place` | The path gives no result, also in a text or a number. |

**An error.** `?` and `orElse` do not hide an error. 2 cases give an error:

1. `secret-in-request`: the reference reads a part of a request that got an answer with the secret mark.
2. `above-limit`: the evaluation goes above a limit.

**The limits.** 3 installation settings (settings-and-secrets spec):

| Setting key | Limit | Default | Valid value |
|---|---|---|---|
| `runs.max-response-size-mb` | A body that a path reads | `20` | 1 to 100 |
| `runs.max-path-seconds` | Time of the evaluations of 1 answer or 1 kept value | `5` | 1 to 60 (assumption) |
| `runs.max-path-memory-mb` | Memory of the evaluations of 1 answer or 1 kept value | `1000` | 128 to 10000 (assumption) |

- A body has 1,000 levels or less, and each number in it has 1,000 digits or less.
- Each part of a request, the query of the start data and a global variable have the limits of a body (assumption).
- The limits of a filter in the connectors-test spec apply.
- All evaluations at the same time, also of connector tests, use half of the application memory or less. The connectors-test spec has 1 exception for less than 512 MB. An evaluation of a run waits for free memory, and the wait does not count as its time.
- A small part of that half is only for small evaluations. An evaluation that needs more than the rest gives `above-limit`, and also one without a memory measure. A setting above that half is not an error, because the default must also apply to a small application.

**The connector items.** Only an `operation` node can read the config of a connector, and only of its own connector. An item that is not public, an unknown item and a value in the secret storage give `no-item`.

**The secrets.**

- Each answer from a secret global variable has the secret mark, with each path (decision 68).
- The execution data keeps no plaintext of a value with the secret mark, and no part of a request that got such an answer.
- In `rq`, a placeholder outside an expression stays a placeholder (decision 62). A credential that a response shows has no secret mark (decisions 62, 64).
- An answer is only data. A text in it, for example `{token}`, is never a placeholder or a reference.
- No application log line, no reason and no error message holds a value of the execution data.

**The life of the execution data.** The execution data is in memory, only during 1 run. Of a result, it keeps only the values that later nodes read, until no node can read them again. For a node with `split`, each request has its own result. A kept value does not change. The monolith and a worker give the same answers.

A path with the number of a round keeps the value at its definite part before that number, not the full body. For example, `$.items[{#loop_1.index}].id` keeps the value at `$.items`. The definite part ends before the first step that can give more than 1 value. A full body stays only for a reference to it, or when the path has no such part or reads the root in a filter.

## Acceptance criteria

### The values

- **EXD-01** Given a JSON response, when a later node reads `{#createCI_1.rs.body.$.id}`, then the answer must be the value at that place.
  1. The value keeps its JSON type and each digit.
  2. A wildcard gives a list, also with 0 values.
  3. Only that value stays, until its last read.
- **EXD-02** Given the request of a node, when a later node reads `{#createCI_1.rq.body.$.Title}`, then the answer must be that value.
  1. A placeholder outside an expression stays a placeholder.
- **EXD-03** Given a changed global variable, when a node reads it, then the answer must be its value at the start.
  1. `{#webhook.body.$.id}` gives its value from the start data.

### The rounds

- **EXD-04** Given 2 rounds at the same time, when each reads `{#loop_1.item.$.id}`, then each must get its own element.
  1. The same applies to a node in the LOOP and to `{#loop_1.index}`.
- **EXD-05** Given a LOOP with 3 rounds, when a later node reads `[*]`, then it must get 3 values in order.
  1. A round with a missing value gives `null`.
  2. `[-1]` gives the value of the last round.

### The missing values and the errors

- **EXD-06** Given a node that did not execute, when a later node reads its response, then the reason must be `not-executed`.
  1. Each other case of the table gives its reason.
  2. A JSON `null` at the place gives the value `null`.
- **EXD-07** Given a path above a limit, when a node reads it, then the answer must be an error.
  1. The answers of the other runs continue.
  2. The error names the limit.
  3. Changed settings apply only to new runs.
  4. Until that read, the error has no effect.

### The protection

- **EXD-08** Given a public item, when an expression of an `operation` node reads it, then the answer must be its value.
  1. Each other item and each other node type give `no-item`.
  2. A text `{token}` in a response stays that text.
- **EXD-09** Given a secret global variable, when a node reads it, then the answer must have the secret mark.
  1. A read of the part of a request with that value gives `secret-in-request`, with each path, for example in `Bearer {#global.token}`.
  2. No application log line holds the value.

## Out of scope
- The calculation of an expression, and the text that a request gets from a value.
- The JSON form of an XML body.
- The run log, the files of a run, and a run that continues after a restart (workflows-run-restart spec).
- The checks of the access rights, the workflow limit, the place and the addresses at a run.
- The content of the start data, for example a credential of a webhook.
- The change of a global variable by a workflow, scripts, and a binary body.
- The failure of a node with a too large response, and the limits of paging and of all data of 1 run.

## Decisions that apply
Decisions 3, 9, 11, 13, 20, 22, 24, 37, 38, 39, 44, 46, 48, 51, 61 to 65, 68, 69 and 72 to 74.

The feature closes a part of 3 open decisions:

- "The source of the values of an expression at a run": the building block that implements the contract.
- "Credential safety of the raw request node": the read of a request with a secret.
- "The size limit of a response body at an execution": the limit is a runtime setting.

## Open questions
None.
