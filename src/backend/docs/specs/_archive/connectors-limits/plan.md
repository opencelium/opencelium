# Connectors: the limits of the requests: the plan

## Approach
The engine gets 1 count for each connector of each tenant in its process. It knows the open requests, the times of the last requests and the end of a wait after a refusal. Before each request of an `operation` node, also an authentication step, the node asks the count for a **turn**. A request goes out only with a turn, and the end of the request gives the turn back. The block of the authentication steps asks for each turn through a contract. The flow implements the wait: it gives back the place of the run and obeys the stop. The request client decides if a response is a refusal, because only it reads each response. Core keeps `limits` in the connector and the refusal rules in the invoker. The job message brings both to the engine, so the 2 deployment shapes behave equally.

## Modules and packages
| Package | Change |
|---|---|
| `common.connector` | The limits of a connector, a value that examines its own numbers |
| `common.invoker` | The refusal rules in the invoker model, the description, the XSD file and the JSON schema |
| `common.transport` | The limits and the refusal rules in the data of a connector |
| `execution.engine.limits` (new) | The counts of the process |
| `execution.engine` | The wait for a turn in the flow. The run intake connects a run with the counts. |
| `execution.authentication` | The contract of the turn, the question before each request, the message of a refusal |
| `execution.request`, `execution.path` | The decision on a refusal |
| `execution.node` | The next try after a refusal |
| `core.connector` | The field in the make, the change, the read and the storage, and in the data of a run |
| `core.invoker` | The rules of the check, the XML form, the JSON form, the storage, and the data for a run |

The counts are not in `execution.request`, because the request client knows no run, no stop and no place. They are not in `core`, because a worker has no `core` (decision 3).

## Decisions

1. **The first wait of a node.** When does a node wait for its first turn? Options: (a) before it reads its values. (b) after it filled its request. Recommended: (a).
   - The node shows `not-started` in the wait and `running` in the calculation of its values, as CLM-09 and the workflows-run spec say. With (b), a node with a long script shows `not-started`, or a node in the wait shows `running`.
   - A node in the wait holds no filled request. With (b), a LOOP with many open rounds holds the body of each round. The limit of 20 open nodes does not help, because a node in the wait does not count.
   - The cost: the node keeps its turn during the calculation. A slow script, or a calculation that waits for memory, makes the other requests of the connector wait. A node with an incorrect value shows its error only after the wait, and it gives the turn back without a request.

   Held by: test CLM-09, and a test: a node in the wait asks for no value.
2. **The wait before an authentication step.** 1 node sends a step, and the other nodes of the run wait for its value (decision 53). Where does the node wait for a turn? Options: (a) outside this wait of the other nodes: the node leaves it, gets a turn and comes back. (b) inside it. Recommended: (a). With (b), the other nodes hold places of the run without a request, and a stop does not end their wait. After 1 time limit, each of them sends the step itself.
   After the wait, the request uses the step values that it has, as the spec says. The cost of (a): with 2 or more steps, another node can send the first step again. The spec accepts this risk.
   Held by: 2 tests: 2 nodes with the same step send it 1 time and end at a stop. A lifetime that is shorter than the wait gives 1 repeat only.
3. **The place of the decision on a refusal.** Options: (a) the request client, for each response. (b) the action of the node for its own response, and the request client for an authentication step. Recommended: (a), because the 2 kinds of response then have 1 rule. No body of an authentication step leaves the request client (decision 53). No text of an error through a proxy with credentials leaves the client. Thus only the client knows that a refusal rule with `contains` must not apply to that error.
   Held by: test CLM-06, CLM-08, each with a node and with an authentication step.

## Interfaces and contracts

**The endpoints.** None is new. The permissions stay.

| Endpoint | Change |
|---|---|
| `POST /api/connectors`, `PATCH /api/connectors/{key}` | The body accepts `limits`. |
| The read of 1 connector | The response has `limits`. |
| The endpoints of the invokers with a file or a JSON form | They accept, keep and give `tooManyRequests`. |

An incorrect field gets the codes of the other fields, with a name such as `limits.pace.seconds`. An empty `limits` gets `missing-field`.

The check of an invoker file gets 1 new code, `invalid-refusal-rule`, for the status code and for `contains`. The number of the rules uses the codes `missing-element` and `repeated-element`. The value of `formatVersion` stays, because the element is optional (decision 37).

**The contracts, by responsibility:**

- **The turn** (`execution.authentication`): 3 operations for 1 node. The first gets a turn, or tells that the run ends. When the node has a turn without a request, it only looks for a wait after a refusal. The first operation does not wait then, because the node can hold the kept values. It tells the node to leave them, and the next call waits. The second tells the end of the request, with the refusal if there is one. The third gives back a turn without a request. A connector test gives an implementation that never waits.
- **The counts** (`execution.engine.limits`): 1 object for each process. It finds the count by the tenant ID and the connector key, never by the connector key alone. It gives the time until the next turn, thus a test needs no real wait.
- **The refusal** (`execution.request`): the 2 results of the request client get it, with the time of `Retry-After`. Its text shows no value. A connector test does not use it, so a refusal rule does not change its result. The block of the authentication steps gives it to the turn only after the decision on the automatic repeat after 401.
- **The next try** (`execution.node`): a failed request knows if it is a refusal. This permits a next try with each status code.
- **The job message** (`common.transport`): the data of a connector gets the limits, which can be absent, and the list of the refusal rules. The format number stays, because no engine is released (decision 78).

**The rules of the count.** They follow from the spec:

- A request counts from the moment that it goes out. A turn without a request holds its place in `maxParallelRequests` and in `pace` until then.
- A wait after a refusal also applies to a turn without a request. The node waits again before its request, and it keeps `running`.
- All requests of a connector wait in 1 sequence. The first one examines the limits of its own run.
- Each request counts, also in a run without `pace`, because a later run can have one.
- A count stays while a request waits or has a turn, and for 1 hour after its last request or its last wait. The next start of a run removes the older counts.

**The stored documents.** A connector and an invoker get 1 optional field each. Older documents stay readable.

**The settings and the bootstrap properties.** None.

## Test strategy

| Criteria | Kind of test |
|---|---|
| CLM-01, CLM-02 | Unit tests of the limits and of the 2 bodies. 1 full-application test of the make, the change, the read and the test result |
| CLM-03 | Unit tests of the rule, of the format files, and of the round trip through each form. 1 full-application test of an upload and a download |
| CLM-04, CLM-05 | Unit tests of the count with a clock of the test. Unit tests of the flow with held threads. 1 full-application test with 2 runs, and 1 with a LOOP |
| CLM-06, CLM-07 | Unit tests of the count, of the request client and of the action of a node. 1 full-application test with `Retry-After` |
| CLM-08 | Unit tests of the request client and of the tries. 1 full-application test |
| CLM-09 | Unit tests of the flow for the 2 states and the state after a failed try. 1 full-application test |

More tests:

- **The period:** the times are random, and the test compares each period that starts at a request.
- **The sequence:** 2 runs wait in 1 sequence, 1 with `limits` and 1 without. A run with a pace counts the requests of an earlier run without one.
- **The tenants:** 2 tenants have 1 connector key.
- **The turn:** each end of a request gives it back. Examples: an incorrect value, a timeout, an internal error and a stop.
- **The place of the run:** 21 nodes in a wait do not stop a node with another connector.
- **The wait after a refusal:** a later refusal makes it longer and not shorter. A refusal comes while a node with a turn calculates its values. The table has `Retry-After` with 0, a date in the past, 3,601 seconds and an incorrect text.
- **The status code 401:** with `Retry-After` and a kept value, it starts no wait. The same response to the repeat starts one.
- **The connector test:** it sends its requests during a wait, and its refusal starts none. A refusal rule for its response keeps the result.
- **The old counts:** a count goes away after 1 hour.
- **The logs:** each place of the last scope rule stays without the text of a refusal rule and the time.

The tests use the moved clock, the held threads and the recorded reports of `testsupport`. A new fake turn records its calls for the tests of the action and of the authentication steps.

## Risks

| Risk | How the plan handles it |
|---|---|
| A turn that nobody gives back stops the connector until the end of the process. | 1 place takes and gives back each turn of a node, also after an exception. The table test of the turn has each end. |
| 2 waits hold each other: a node has a turn and waits for a place of the run. | A node with a place and without a turn never waits: it gives the place back first. Thus each place of the run becomes free. |
| A node waits for a place of the run with a turn, and the other runs of this connector wait too. | Accepted. The engine document gives this order, because else 1 slow system holds all places of the run. |
| A node between 2 of its requests holds its filled request during a wait. | Accepted, as for the wait before a next try. The pages are texts, so the node holds no part of the memory budget. |
| The times of many connectors fill the memory. | A count keeps 10,000 times or less, because `pace.requests` has this limit. This is approximately 80 KB for each connector with a request in the last hour. |
| The clock of the host moves back. | The count uses a clock that only goes forward, but not for a date in `Retry-After`. |
| The workflows-run-split feature changes the same code. | Its requests go through the same block as the pages. 2 tasks of the 2 features are not in work at the same time. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- In architecture section 3.3, the rows of the flow, the actions of the nodes, the request client and the authentication steps agree with the feature.
- In section 3.4, the rows of the 2 storages name the new fields.
- Decision 76 has the 2 rules of the spec for a wait after the authentication steps.
- These specs agree with the feature:
  - connectors, connectors-edit, connectors-test and connectors-authentication
  - invokers-format and invokers-edit
  - workflows-request, workflows-run, workflows-run-retry, workflows-run-loop and workflows-run-split
