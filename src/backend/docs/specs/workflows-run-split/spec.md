# Workflows: a list in more than 1 request

## User story
As an OpenCelium user, I want a node to send a long list in parts, so that my external system gets 100 tickets in 1 request.

## Context
Many external systems accept a list of objects in 1 request, but they limit its length. With a LOOP, a run needs 1 request for each element. Sections 3.3, 3.4 and 6.1 of the architecture document apply, and sections 4 to 6, 8, 9, 13 and 17 of the [engine document](../../execution-engine-arch.md).

## Scope
The node types `operation` and `request` have the optional field `split`:

```json
"createTickets_1": {
  "type": "operation", "connector": "8b20d4", "method": "POST", "url": "{url}/tickets/bulk", "onError": "stop",
  "request": { "body": {
    "source": "opencelium",
    "tickets": [ {
      "id": "{#getTickets_1.rs.body.$.result[*].id}",
      "title": "{#getTickets_1.rs.body.$.result[*].title}"
    } ]
  } },
  "split": { "list": "$.tickets", "maxItems": 100, "maxBytes": 1000000, "onError": "stop", "whenEmpty": "skip" }
}
```

With 250 tickets, the external system gets 3 requests with 100, 100 and 50 tickets, each with the same `source`.

| Field | Meaning | Permitted | Without the field |
|---|---|---|---|
| `list` | The place of the list in the body of the node | A definite path (invokers-pagination spec), for example `$.tickets` or `$.tickets[0].notes`. `$` is the full body. | An error |
| `maxItems` | The largest number of elements in 1 request | A whole number from 1 to 100000 | No limit |
| `maxBytes` | The largest body of 1 request, in bytes | A whole number from 1000 to 100000000 | No limit |
| `onError` | The effect of a failed request on the next requests of the node | `stop` or `continue` | `stop` |
| `whenEmpty` | The effect of an empty list | `skip`: no request. `send`: 1 request with the empty list. | `skip` |

The rules of the workflows spec for a field apply. Core stores no default. At a run, a `split` that no save accepts stops the run before its first request, with `internal-error`.

**The list.** The place at `list` has 1 of 2 forms:

- An array with 1 entry, the **element form**. It describes each element: an object, or a single value such as `"{#getTickets_1.rs.body.$.result[*].title}"`.
- A reference, an expression or a script that gives the full list. `null` is an empty list, and another value is an error.

All other fields and arrays of the body follow the usual rules, also an array in the element form.

**The element form.** The **source list** of a reference is the list at its first `[*]`, filter or slice. In `{#createCI_1[*].rs.body.$.id}`, it is the list of the rounds.

- The list gets 1 element for each element of the source list, in the same order. A filter thus selects elements.
- A reference with a source list gives its value from the current element. After a second `[*]`, it gives a list: `result[*].tags[*]` gives all tags of 1 ticket.
- A reference without a source list gives the same value in each element.
- An expression and a script in the element form follow these rules. The engine calculates them 1 time for each element.
- A missing value in 1 element is an error without `?`. With `?`, it is `null`.
- A round gives no element if each node of these references failed or did not execute in it. The same applies to a failed request of an earlier node with `split`.
- In a LOOP, a node with `split` counts as failed in a round after 1 failed request of this round.
- In a round of an outer LOOP, only the executions that the reference selects count.
- If the source list has no value, the engine examines the element form 1 time, only for its errors. These errors have no `element`, and no script runs. Without an error, the list is empty.

**The errors of a save.** Core also refuses a save in these cases:

1. Another node type has `split`.
2. `list` names no place in the body, or a place in a value of the run. Or the format of the body is not JSON.
3. An array at `list` does not have exactly 1 entry.
4. The element form has no reference with a source list, or its references have different source lists.
5. A reference to the request or the response of a node with `split` does not select a request.

If only the run knows the format, another one is an incorrect node.

**The requests.** The engine calculates all values of the node before its first request. Thus 1 incorrect element sends no request.

- A request gets the next elements until 1 more element goes above `maxItems` or `maxBytes`.
- `maxBytes` counts the full body as UTF-8. A placeholder counts with its text in the node, because its value comes later.
- The engine never cuts an element. An element that is too large alone counts as a failed request of its own, but the engine does not send it. With `send`, the same applies to an empty list if the body without an element is too large. An incorrect field in the first request that goes out still gives an incorrect node.
- The next request starts after the result of the one before it. It can wait for its connector (connectors-limits spec).
- With `retry`, each request has its own tries. It fails after its last try.
- The authentication steps go out before the first request, and each request uses their values. The automatic repeat after the status code 401 applies 1 time to each request.
- `runs.max-response-size-mb` limits each response.
- The stop procedure sends no next request.

**The paging.** A node cannot divide a list and read pages. If the invoker operation has paging, the run stops before its first request with `split-with-paging`. A save cannot find this, because it reads no invoker (decision 62).

**A failed request.** `split.onError` applies to the next requests, and `onError` of the node to the run:

| `split.onError` | `onError` of the node | After a failure of request 2 of 3 |
|---|---|---|
| `stop` | `stop` | Request 3 does not go out, and the run fails. |
| `continue` | `stop` | Request 3 goes out, and then the run fails. |
| `continue` | `continue` | Request 3 goes out, and then the next entry starts. |
| `stop` | `continue` | Request 3 does not go out, and the next entry starts. |

A failed authentication step, and the status code 401 after the automatic repeat, always end the list, also with `continue`. The next request sends the same credential again, and the external system can then lock the account.

**The values for the later nodes.** A reference selects a request as it selects a round:

| Reference | Value |
|---|---|
| `{#createTickets_1[*].rs.body.$.id}` | A list with 1 value for each request |
| `{#createTickets_1[0].rs.status}`, `{#createTickets_1[-1].rs.status}` | The value of the first or the last request |
| `{#createTickets_1[1].rq.body.$.tickets}` | The elements of the second request |
| `{#createTickets_1[*].failed}` | `true` or `false` for each request |
| `{#createTickets_1.failed}` | `true` if 1 request or more failed |

- This **request selector** comes after the round selectors of the LOOPs. After a LOOP, `[*][*]` gives 1 list for each round.
- `[*]` gives `null` for a request without a value, for example after a timeout. The workflows-run-errors spec gives the response parts after a failure.
- A request that did not go out after a failure has no value in the list. An element that is too large gives `null`.
- After an empty list with `skip`, `[*]` gives an empty list and `failed` gives `false`.
- A number without a request gives the reason `no-round`.

**The run record.** This is a node with 3 requests:

```json
"createTickets_1": { "state": "failed", "startedAt": "2030-01-02T02:00:02Z", "endedAt": "2030-01-02T02:00:09Z",
  "requests": { "total": 3, "done": 2, "failed": 1 } }
```

- `requests` holds the number of requests, also for each result. `total` also counts a request that did not go out after a failure or a stop. In a LOOP, each number is the sum of all executions.
- The node has no `statusCode`, because each request can have another one. Its state is `failed` after a failed request, also after a stop.
- An empty list with `skip` gives `done` and `total` 0.
- `errors` has 1 error for each failed request, with its number in `request`. The first request is 0.
- An error of an element has its number in `element`. The first element is 0. A round without an element does not count. An element that is too large gives `element-too-large`. An empty list that is too large gives this code without `element`. A field with more than 1 incorrect element has only the first error.
- No run record, message or application log line holds a value of an element.

**Accepted risks.**

- After a failure or a stop, the external system has only a part of the list. A new run sends that part again.
- An external system can give a success status and refuse some elements. Without an error condition, the node shows `done`.
- A response without `result` gives an empty list for `result[*]`, and no error.
- The full list is in the memory, and the number of requests has no limit.
- For 10,000 elements, a script in the element form runs 10,000 times. Other runs then wait longer for a script thread.
- With `continue`, each request goes out also when the external system is down, if no authentication step fails.
- With `continue`, an incorrect proxy password goes out again with each request (assumption).
- With `continue`, a credential in a request goes out again if the external system refuses it with another answer than 401, for example 403 (assumption). The same answer can come from 1 incorrect element.
- A pagination that the invoker operation gets later fails each next run of the node.
- When the value of a placeholder is longer than its text, a body can go above `maxBytes`.

## Acceptance criteria

### The requests

- **SPL-01** Given 250 elements and `maxItems` 100, when the node executes, then the external system must get 3 requests.
  1. They have 100, 100 and 50 elements, in the order of the list.
  2. Each other field of the body is the same.
  3. No 2 requests are open together.
- **SPL-02** Given `maxBytes`, when the node executes, then no body must be larger.
  1. The first limit that applies ends a request.
  2. An element that is too large does not go out, and the error has its number.
- **SPL-03** Given an empty list, when the node executes, then the engine must send no request.
  1. The next entry starts.
  2. With `send`, 1 request has an empty list.

### The list

- **SPL-04** Given an element form, when the node executes, then each source element must give 1 element.
  1. A single reference gives a list of single values.
  2. A filter selects elements.
  3. An expression and a script give 1 result for each element.
  4. A skipped round gives no element.
- **SPL-05** Given an element without a value, when the node executes, then the engine must send no request.
  1. The error has the number of the element.
  2. With `?`, the field is `null`.
- **SPL-06** Given an element form with 2 source lists, when the owner saves, then core must refuse the workflow.
  1. An element form without a source list gives the same result.
  2. A `list` without a place in the body gives the same result.

### The failures and the values

- **SPL-07** Given a failed second request, when `split.onError` is `continue`, then the third request must go out.
  1. With `stop`, it does not go out.
  2. `onError` of the node decides if the run fails.
  3. The run record shows the number of failed requests.
  4. After a failed authentication step or the status code 401, the third request does not go out.
- **SPL-08** Given a node with 3 requests, when a later node reads `[*]`, then it must get 3 values in order.
  1. A timeout gives `null`.
  2. `failed` without a request selector is `true` after 1 failed request.
  3. A save refuses `rs` without a request selector.
- **SPL-09** Given an operation with paging, when its node has `split`, then the run must fail before its first request.
  1. The error names `split`.

## Out of scope
- 1 request of a node in a LOOP for more than 1 round.
- An element form in another array, and more than 1 divided list in a node.
- Requests of 1 node at the same time, and a limit for their number.
- The limits of the requests of a connector (connectors-limits spec).
- A list in the query, and a body in another format.
- The state of each request (the run log), and a run that continues after a restart (workflows-run-restart spec).

## Decisions that apply
Decisions 3, 39, 49, 53, 61, 62, 68, 69, 71, 72, 73, 75, 76, 78, 80 and 81.

The feature changes these parts:

- Decision 69: the content and the kept values.
- Decision 76: the authentication steps of many pages, the status code 401, and a response above the limit.

## Open questions
None.
