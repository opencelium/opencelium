# Workflows: the repeat of a failed request

## User story
As an OpenCelium user, I want a node to send a failed request again and to have its own time limit, so that a short problem of an external system does not stop my run.

## Context
A short problem of an external system fails a request, but the same request can succeed some seconds later. A slow request can also fail, because all nodes of a connector have the same time limit. Sections 3.3 and 3.4 of the architecture document apply, and sections 4, 5, 9 and 13 of the [engine document](../../execution-engine-arch.md).

## Scope
The node types `operation` and `request` have 2 more optional fields:

```json
"createCI_1": {
  "type": "operation", "connector": "8b20d4", "method": "POST", "url": "{url}/objects",
  "timeoutSeconds": 120,
  "retry": { "maxAttempts": 3, "delaySeconds": 5 }
}
```

A **try** is the first request or 1 repeat of it, with the authentication steps that it needs.

| Field | Meaning | Permitted | Without the field |
|---|---|---|---|
| `timeoutSeconds` | The time limit of each request of the node | A whole number from 1 to 300 | The time limit of the connector, or 30 seconds in a `request` node |
| `retry.maxAttempts` | The largest number of tries | A whole number from 2 to 10 | An error |
| `retry.delaySeconds` | The wait before the second try, in seconds | A whole number from 1 to 300 | An error |

`timeoutSeconds` limits the same parts of a request as the time limit of the connector (connectors-test and proxy specs). Without `retry`, a request has 1 try.

A save refuses another value, and it refuses the 2 fields in another node type. The rules of the workflows spec for an incorrect and an unknown field apply. Core does not add a default to the stored workflow. At a run, a value that no save accepts stops the run before its first request, with `internal-error`.

**The warning.** A save accepts `retry` with each method. With the method `POST` or `PATCH`, core gives a warning of the workflows spec, and its `path` names `retry`. The reason: the external system can do the work of such a request 2 times. Only the OpenCelium user knows if this does damage, so the OpenCelium user decides.

**The failures with a repeat.**

| Result of a try | Is a next try possible? |
|---|---|
| `no-connection` or `timeout` | Yes |
| `status-code` with 408, 429, 500, 502, 503 or 504 | Yes |
| `status-code` of a refusal in an `operation` node, with each status code (connectors-limits spec) | Yes |
| `request-lost`: the process ended during the request (workflows-run-restart spec) | Yes |
| Each other reason of the workflows-request spec, for example the status code 404, an error condition or `tls` | No, because the same request fails again |

- A repeat has the same values as the first try. The engine calculates no expression and no script again. Thus an external system can find a second request by an ID in a header.
- A secret is the exception: the engine puts it in directly before each try. It keeps no plaintext of a secret during a wait (decision 13). The start number of a list is the 1 exception: from the second page on it stays, because the next numbers continue from it.
- For a list with pages, each page has its own tries. The engine keeps the pages before the failed page, and it repeats only the failed page. Each request of a divided list also has its own tries (workflows-run-split spec).
- An authentication step with a result of the first 3 rows also ends its try, and the next try sends that step again. 2 nodes with the same step each use their own tries, and no node waits for the wait of the other one.
- The time limit of an authentication step stays the one of the connector, because more than 1 node uses its value (decision 53).
- The automatic repeat after the status code 401 (workflows-request spec) is not a try. A page, or a request of a divided list, has it 1 time for all its tries.
- In a LOOP, each execution of the node has its own tries.

**The wait.**

- The first wait is `delaySeconds`. Each next wait is 2 times the wait before it, for example 5, 10 and 20 seconds. A wait has 3,600 seconds or less.
- If the response has a correct header `Retry-After`, the wait is the time of that header, in seconds or as a date. The reason: the external system knows best when it accepts a request again. The header replaces only this 1 wait: 5 seconds, then the time of the header, and then 20 seconds. It has no effect in the response to an authentication step.
- If that time is longer than 3,600 seconds, no next try starts. An earlier try gets the same response.
- During a wait, the node shows `running`. It has no open request, so it does not count for the limit of the open nodes (workflows-run spec). Before the next try, it waits for a free place again. After a refusal, the next try also waits for its connector (connectors-limits spec).
- The wait before a repeat is a part of the run time. Thus the longest run time also ends a run with such a wait.

**The result.** A correct try gives the usual result of the node. After the last try, the node has a failed request with the reason of that try, and `onError` applies (workflows-run-errors spec). A later node reads only the response of the last try. The message of the error has the number of tries.

**The stop.** The stop procedure ends a wait immediately, and no next try starts. The node shows `failed` with the error of its last try, also when the next try waits for its connector or for a free place. The reason: without this error, nobody sees why the node waited. A planned stop of core also ends the wait, but the node gets no end state. The workflows-run-restart spec gives its continuation.

**The run record.** A node in `nodes` has the field `repeats`, the number of its repeats:

```json
"createCI_1": { "state": "done", "startedAt": "2030-01-02T02:00:02Z", "endedAt": "2030-01-02T02:00:18Z", "statusCode": 201, "repeats": 2 }
```

- `repeats` counts the repeats of all pages, and in a LOOP the ones of all executions that ended. For a divided list, it counts the repeats of all requests. The automatic repeat after 401 does not count.
- A next try after `request-lost` is a repeat. A `GET` request that goes out again after a crash is no new try (workflows-run-restart spec).
- The node gets the field at the end of an execution. A node without a repeat does not have it.

No message, run record or application log line holds the value of `Retry-After`, because a header is a value of the external system.

**Accepted risks.**

- After a timeout or the status code 500, the external system possibly did its work, also when it sent a success status before the timeout. A repeat of a `POST` then makes a second object.
- A run with a wait keeps its place among the open runs. Runs with long waits thus make other runs wait longer in the run queue.
- An external system can make a run longer with `Retry-After`. The longest run time is the limit.
- When an external system is down, a LOOP with `continue` repeats the request of each round. Only the longest run time or an OpenCelium user ends such a run early.
- Rounds that fail together also repeat together. The external system then gets these requests at the same time.

## Acceptance criteria

### The save

- **WRT-01** Given a `POST` node with `retry`, when the owner saves, then the response must have a warning.
  1. Core keeps the workflow.
  2. A `GET` node gives no warning.
- **WRT-02** Given `maxAttempts` 11, when the owner saves, then core must refuse the workflow.
  1. `retry` without `delaySeconds` gives the same result.
  2. `timeoutSeconds` 301 gives the same result.
  3. `retry` in a script node gives the same result.

### The repeat

- **WRT-03** Given a node with `retry`, when its first try gets 503, then the engine must repeat the request.
  1. The 2 requests are the same.
  2. After a correct second try, the node shows `done` and `repeats` 1.
  3. A timeout also gives a repeat.
- **WRT-04** Given 3 tries and `delaySeconds` 1, when each try gets 503, then the node must fail after the third request.
  1. The waits are 1 second and 2 seconds.
  2. With `continue`, the next entry then starts.
- **WRT-05** Given a node with `retry`, when it gets the status code 404, then the engine must send no second request.
  1. An error condition gives the same result.
  2. Without `retry`, the status code 503 gives the same result.
- **WRT-06** Given the header `Retry-After: 3`, when a try gets the status code 429, then the wait must be 3 seconds.
  1. A header with a date gives the wait until that date.
  2. With more than 3,600 seconds, the node fails without a repeat.
- **WRT-07** Given a list, when its second page gets the status code 503, then the engine must repeat only that page.
  1. The response holds the elements of all pages 1 time.
- **WRT-08** Given a node in a wait, when an OpenCelium user stops the run, then no request must follow.
  1. The run ends before the end of the wait.
  2. The node shows `failed`, and `errors` holds its last error.

### The time limit

- **WRT-09** Given a node with `timeoutSeconds` 2, when the response needs 5 seconds, then the request must fail with `timeout`.
  1. Without the field, the time limit of the connector applies.
  2. The connector does not change.

## Out of scope
- The limits of the requests of a connector, and the wait of all its requests after a refusal (connectors-limits spec).
- A choice of the status codes with a repeat, and a repeat after an error condition.
- A reference or an expression in the 2 fields, and a setting of an admin for their limits.
- A repeat in a connector test, and `retry` of an IF, a LOOP, a Parallel or a script node.
- A reference to the number of tries, and the result of each try (the run log).
- The repeat of a full run, and a run that continues after a restart (workflows-run-restart spec).

## Decisions that apply
Decisions 3, 13, 19, 39, 48, 49, 53, 61, 62, 69, 72, 73, 74, 75, 76 and 78.

The feature changes 3 clauses, and decision 76 holds the 3 changes:

- Decision 49: the time limit of the connector, for the time limit of a node.
- Decision 76: the time limit of a raw request node.
- Decision 76: the status code 401, for all tries of a page.

## Open questions
None.
