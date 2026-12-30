# Connectors: the limits of the requests

## User story
As an OpenCelium user, I want to limit the requests of a connector, so that the external system does not refuse the requests of my runs.

## Context
Many external systems accept only some requests at the same time or in a period. The nodes and the runs that use 1 connector send their requests independently, so together they go above such a limit. The repeat of 1 node does not help, because the other nodes continue to send. Sections 3.3, 3.4 and 6.1 of the architecture document apply, and sections 5 and 13 of the [engine document](../../execution-engine-arch.md).

## Scope
**The limits of a connector.** A connector has the optional field `limits`:

```json
"limits": { "maxParallelRequests": 5, "pace": { "requests": 60, "seconds": 60 } }
```

| Field | Meaning | Permitted | Without the field |
|---|---|---|---|
| `maxParallelRequests` | The largest number of open requests at the same time | A whole number from 1 to 100 | No such limit |
| `pace` | The largest number of requests that go out in 1 period | The 2 fields below | No such limit |
| `pace.requests` | The number of requests | A whole number from 1 to 10,000 | An error |
| `pace.seconds` | The length of the period, in seconds | A whole number from 1 to 3,600 | An error |

- The make of a connector (connectors spec) and `PATCH /api/connectors/{key}` (connectors-edit spec) accept `limits`. A change replaces the full field, and `null` removes it.
- An incorrect value gets the status code 400, as each other incorrect field. An empty `limits` is incorrect (assumption).
- The read gives `limits`, or `null` for a connector without it.
- A change of `limits` keeps the test result, because a connector test does not use the field.

**The refusal rules of an invoker.** Some external systems refuse a request with another status code than 429. Thus the root element of an invoker file has the optional element `tooManyRequests`:

```xml
<tooManyRequests>
  <response status="403" contains="rateLimitExceeded"/>
  <response status="503"/>
  <response status="200" contains="THROTTLED"/>
</tooManyRequests>
```

```json
"tooManyRequests": [
  { "status": "403", "contains": "rateLimitExceeded" }, { "status": "503" }, { "status": "200", "contains": "THROTTLED" }
]
```

- Each `response` is 1 **refusal rule**. The element has 1 to 10 refusal rules. They apply to each operation and each authentication step of the invoker.
- `status` is 1 status code from 200 to 299 or from 400 to 599. 2 refusal rules can have the same status code.
- `contains` is a text of 1 to 200 characters. The refusal rule applies only when the response body has this text. An error condition with `contains` finds its text in the same way (connectors-test spec).
- A refusal rule for a status code in `2XX` must have `contains`. Without the text, each correct response is a refusal. For an error, `contains` is optional.

**A refusal.** A response is a refusal in 1 of these 3 cases:

1. The status code is 429.
2. The status code is from 400 to 599, and the response has a correct header `Retry-After`.
3. A refusal rule of the invoker applies.

Each other response is no refusal. An example is the status code 403 alone, because it usually tells that a permission is missing.

**The requests that count.**

- Each request that the engine sends for an `operation` node counts. Examples are a page, a try, a request of a divided list, a repeat after the status code 401 and an authentication step.
- The requests of all runs in 1 process count together, for each connector of each tenant. Each process counts only its own requests (decision 72).
- 2 connectors count separately, also when they use the same external system.
- A `request` node has no connector. Thus it has no such limit, and it waits only for its own `retry`.
- A connector test does not count and does not wait, and its response starts no wait (assumption). The reason: an OpenCelium user waits for the result.
- A change of `limits` or of a refusal rule applies to a new run only. Each run obeys its own limits, but the requests of all runs count (assumption).

**The wait at a limit.** At a limit, the next request waits and gets no error.

- The requests go out in the sequence in which they started to wait (assumption).
- In each period of `pace.seconds`, `pace.requests` requests or less go out. They can go out together at the start of the period (assumption).
- A node that waits for its connector shows `running` (assumption). It has no open request, so it does not count for the limit of the open nodes (workflows-run spec).
- `timeoutSeconds` starts when the request goes out.

**The wait after a refusal.** After a refusal, no request of the connector goes out until the end of the wait. This also applies to a connector without `limits`. An open request gets its usual end. The first row that applies gives the length of the wait:

| Case | Wait |
|---|---|
| The response has a correct header `Retry-After` with a time in the future. | The time of the header, but 3,600 seconds or less (assumption) |
| The connector has a `pace`. | 1 period, `pace.seconds` |
| Each other case | 60 seconds |

A later refusal can make the wait longer, but not shorter (assumption).

**The refused node.** A refusal is a failed request.

- The reason is `status-code`. For a status code in `2XX` it is `error-condition` (assumption).
- With `retry`, a next try is possible after each refusal, also when the workflows-run-retry spec does not repeat its status code. The next try goes out after the wait of the node and the wait of the connector. Thus the longer wait counts.
- Without `retry`, the node fails immediately, and `onError` applies. The other nodes only wait.

**The stop.** The stop procedure and the longest run time end each of these waits immediately. The node shows `stopped`. After a failed try, it shows `failed` with the error of that try (workflows-run-retry spec).

No message, run record or application log line holds the text of a refusal rule or the value of `Retry-After`.

**Accepted risks.**

- With 3 workers, a connector with `maxParallelRequests` 5 can have 15 open requests.
- A `request` node, another connector or another program can use the same limit of the external system. The engine knows this only after a refusal.
- With `pace.seconds` 3,600, a refusal without a time stops the connector for 1 hour.
- After the wait, the requests of a connector without `limits` go out together. The external system can then refuse some of them again.
- The requests of 2 periods can arrive together at the external system, because the network has different delays.
- A refusal rule without `contains` can stop the full connector when only 1 operation has a fault.
- A run that waits keeps its place among the open runs. Thus other runs can wait longer in the run queue.
- After a restart, a process knows no earlier request and no wait.

## Acceptance criteria

### The fields

- **CLM-01** Given a body with `limits`, when the owner makes or changes a connector, then the read must give these limits.
  1. `null` in a change removes them.
  2. The test result stays.
- **CLM-02** Given a `pace` without `seconds`, when the owner saves a connector, then core must keep nothing.
  1. The status code is 400.
  2. `maxParallelRequests` 101 gives the same result.
- **CLM-03** Given an incorrect refusal rule, when core examines the invoker file, then the check result must name the error.
  1. The status code 200 without `contains` is an error.
  2. The status code 503 without `contains` is correct.

### The limits

- **CLM-04** Given `maxParallelRequests` 5, when 2 runs use the connector, then it must have 5 open requests or less.
  1. No request fails because of the limit.
- **CLM-05** Given a pace of 10 requests in 1 second, when 40 rounds start, then no second must have more requests.
  1. Each page, each try and each authentication step counts.
  2. The nodes of another connector do not wait.

### The refusal

- **CLM-06** Given `Retry-After: 3`, when a request gets the status code 429, then the connector must send nothing for 3 seconds.
  1. The status code 403 with this header gives the same result.
  2. An open request gets its usual end.
- **CLM-07** Given a refusal without a time, when the connector has a pace, then the wait must be 1 period.
  1. Without a pace, the wait is 60 seconds.
- **CLM-08** Given a refusal rule for the status code 200, when the body has its text, then the request must fail.
  1. The connector waits.
  2. A node with `retry` sends the request again.
  3. Without the text, the node shows `done`.

### The stop

- **CLM-09** Given a node that waits for its connector, when an OpenCelium user stops the run, then no request must follow.
  1. The run ends before the end of the wait.
  2. The node shows `stopped`.

## Out of scope
- A limit that all workers share.
- A limit for a `request` node, and a setting for the open requests of 1 run.
- A pace for 1 operation, and a limit in another unit than requests, for example the cost of a query.
- A limit of the open sessions of an external system.
- A look at the headers with the number of requests that remain.
- A field of the run record that shows the wait for a connector.
- A refusal rule from the conversion of an old invoker file.
- The screens of the frontend.

## Decisions that apply
Decisions 3, 9, 13, 15, 37, 40, 41, 49, 53, 72, 73, 76 and 78.

## Open questions
None.
