# Workflows: a run that continues after a failed request

## User story
As an OpenCelium user, I want my workflow to continue after a failed request, so that 1 failed request does not stop all other work.

## Context
A failed request always stops the full run of the workflows-run spec. For some nodes, the OpenCelium user can accept a failure, for example for a chat message. Sections 3.3 and 3.4 of the architecture document apply, and sections 4, 5, 6 and 9 of the [engine document](../../execution-engine-arch.md).

## Scope
The OpenCelium user selects for each node what a failed request does. The node types `operation` and `request` have the optional field `onError`:

```json
"createCI_1": { "type": "operation", "onError": "continue", "connector": "8b20d4", "method": "POST", "url": "{url}/objects" },
"if_1": { "type": "if", "condition": "{#createCI_1.failed}" }
```

| `onError` | After a failed request |
|---|---|
| `stop` | The stop procedure of the workflows-run spec fails the run. This is the default. |
| `continue` | The node ends with the state `failed`, and the next entry starts. |

A save refuses another value, and it refuses the field in another node type. The rules of the workflows spec for an incorrect and an unknown field apply. Core does not add the default to the stored workflow. At a run, an `onError` that no save accepts stops the run before its first request, with `internal-error`.

**What continues.** `continue` applies to each reason of a failed request in the workflows-request spec. The reason: the OpenCelium user accepts the failure of this node, so its cause makes no difference. Examples are a timeout, no connection to the host, the status code 404, an error condition and a failed authentication step. A node with `retry` continues only after its last try (workflows-run-retry spec). Then the engine sends no other request of that node, for example no next page. For a node with `split`, `split.onError` decides about its next requests, and `onError` applies after them (workflows-run-split spec). In a Parallel node, the branch of the node continues. In a LOOP, the round of the node continues.

After a failure in the second page or a later page of a list, a later node gets no response part. The reason: a part of a list looks like the full list. A workflow that deletes each CI without a ticket then deletes too much.

**What always stops the run.** `continue` applies only to a failed request. An incorrect node, an error in a condition or in a script, and an internal error stop the run. These errors show a mistake in the workflow or a defect. A run that hides them can write incorrect data.

**The values for the later nodes.**

| Reference | Value |
|---|---|
| `{#createCI_1.failed}` | `true` after a failed request, `false` after a correct one. For a node with `split`, `true` if 1 request or more failed. |
| `{#createCI_1.rs.status}`, and each other response part | The value from the error response |
| `{#createCI_1.rq.body.$.Title}`, and each other request part | The value from the request, as for a correct one |

- `failed` has no path. The rules of the workflows spec for the reader, the round selector and `?` apply to it.
- For a node with `split`, a reference with a request selector gives the values of this table for each selected request (workflows-run-split spec).
- Only an `operation` node and a `request` node have `failed`. A save refuses `failed` of another node type, as it refuses `rs` of a script node (workflows-scripts spec).
- After each execution of a node without `continue`, `failed` gives `false` for the later nodes.
- A node that did not execute has no value for `failed`, for example in the other branch of an IF. The reason is `not-executed`.
- A later node can read a response part only after the reasons `status-code` and `error-condition`, and only from a full response.
- In each other case, the response part is a missing value with the reason `not-executed`. Examples are a timeout and `too-many-pages`.
- A failed authentication step also gives no response part, because the response to that step can hold a credential.
- An `http` request through a proxy with a proxy username also gives no response part after `status-code`. The proxy can write that response, and it can repeat the proxy password there.
- A later node that reads a missing value without `?` is an incorrect node, and it stops the run. Thus an IF node must read `failed` before that node.

**The run record.**

- The node shows `failed`, and `errors` holds its error at the end of the run.
- If no other reason stops the run, the run shows `completed`. The reason: the OpenCelium user selected `continue`, so this failure is not a failure of the run.
- During the stop procedure, an open request of a node with `continue` can fail. The node shows `failed`, `errors` holds its error, and its next entry does not start.
- The errors of the nodes that continued come after all other errors, in the order in which their executions ended. Thus the limit of 100 errors never hides the reason of a failed run.
- In a LOOP, `errors` holds 1 error for each failed execution of the node (workflows-run-loop spec). A node with `split` has 1 error for each failed request (workflows-run-split spec).
- Above this limit, `errors` does not hold the last errors. `nodes` still shows `failed` for each of these nodes.

**Accepted risks.**

- After a timeout, the external system possibly did its work. The run continues without a proof.
- `completed` does not tell that each node is correct. A reader of the run record must also examine `errors`.
- An error response can have a value at the place that a later node reads. Without an IF node, the run then uses that value.
- An error response can repeat a credential of its request, and it has no secret mark (execution-data spec). A later node can then send that credential to another address.
- A proxy can write a `2XX` response, or a response in an `https` tunnel that it opens. If that response repeats the proxy password, a later node can read it.
- After a failed authentication step, each later node of that connector sends the step again. An external system can lock an account after many failed authentication steps.

## Acceptance criteria

- **WRE-01** Given a node with `continue`, when its request fails, then the next entry must start.
  1. A timeout and the status code 404 give this result.
  2. The run shows `completed`, and `errors` names the node.
  3. With `stop`, without the field, or with an incorrect node, the run fails.
- **WRE-02** Given a failed node with `continue`, when an IF node reads `{#createCI_1.failed}`, then the value must be `true`.
  1. After a correct request, it is `false`.
  2. After the status code 404, `{#createCI_1.rs.status}` gives 404.
  3. After `too-many-pages`, a later node gets no element of the list.
- **WRE-03** Given a script node with `onError`, when the owner saves, then core must refuse the workflow.
  1. An `operation` node with another value than `stop` or `continue` gives the same result.
  2. A reference `{#script_1.failed}` gives the same result.

## Out of scope
- The repeat of a failed request (workflows-run-retry spec).
- A reference to the error code of a failed node.
- `onError` of a LOOP node, and a stop after many failed rounds.
- The number of the failed nodes in the run record. The states in `nodes` show each failed node.
- A message to an OpenCelium user about a failed node.

## Decisions that apply
Decisions 3, 39, 43, 53, 61, 62, 68, 69, 72, 73, 75, 76 and 78.

The feature changes 1 clause of decision 69: the content.

## Open questions
None.
