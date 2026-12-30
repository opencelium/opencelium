# Workflows: the repeat of a failed request: the plan

## Approach
The action of a node repeats a failed request itself, for 1 page. Thus the values, the scripts and the earlier pages stay, and only the request goes out again. Between 2 tries, the action asks the flow for a wait through a new contract. The flow gives the place of the open node back, waits, and takes a place again. The stop procedure and the end of the longest run time end this wait. The request client reads the header `Retry-After` into a time and gives no text of it. The engine puts a secret into the request only directly before each try. Core examines the 2 fields at a save, and the engine examines them again before the first request. The number of the repeats travels in the report at the end of a node.

## Modules and packages
No new package and no new module. The repeat is in the engine library, so the 2 deployment shapes have the same behaviour.

| Package | Change |
|---|---|
| `core.workflow.rules` | The rules of the 2 fields, and the warning |
| `core.monitoring` | `repeats`: the storage, the sum in a LOOP, the read |
| `common.transport` | The number of the repeats in the report at the end of a node |
| `execution.request` | The time of `Retry-After`, only in the operation with the full response |
| `execution.authentication` | The state of a page for all its tries, and the messages |
| `execution.node` | The tries, the length of a wait, the contract of the wait, the time limit of a node |
| `execution.engine` | The flow implements the contract. The run intake reads the 2 fields. |

The contract of the wait is in `execution.node`, because `execution.engine` uses that package and not the reverse. Core and the engine each have the limits of the 2 fields as constants, as for `concurrency`.

## Decisions

1. **The place of the repeat.** Which block repeats a request? Options: (a) the action of a node, for 1 page. (b) the flow, which executes the full node again. (c) the request client. Recommended: (a). With (b), the node loses its pages and calculates each value again. With (c), the authentication steps are not a part of a try.
   Held by: test WRT-03, WRT-07.
2. **The wait between 2 tries.** How does the action wait without a place? Options: (a) it asks for the wait through a contract, and the flow implements it. (b) it ends with the result "try again", and the flow calls it again after the wait. Recommended: (a). With (b), the flow must keep the state of the pages between 2 calls. The contract has 1 operation: a length goes in, and the answer tells if the run goes on. The limits of a connector can use the same contract, with an operation of their own. This feature builds nothing for them.
   Held by: a test of the flow: 20 nodes that wait let the next node start.
3. **The end of a wait.** What ends a wait before its time? Options: (a) the interrupt that ends a calculation at a stop. (b) a second signal for a wait. (c) a look at the stop each second. Recommended: (a), because the stop already knows the threads without an open request (decision 72). With (c), 1,000 waits give 1,000 looks each second. Nothing wakes a thread at the end of the longest run time. Thus the flow never waits longer than the time that is left for the run.
   Held by: test WRT-08.
4. **The form of `Retry-After`.** Which block reads the header? Options: (a) the request client reads only this header and gives a number of seconds or a date. (b) the action reads the headers of the full response. Recommended: (a). A response with a body that is too large, and an error response through a proxy with credentials, reach the action without headers. A time holds no text of the external system, so no message can show it. The answer to an authentication step and to a connector test has no such field (decisions 49, 53). HTTP has 3 date forms. The date parser of Spring reads 2 of them, so the client reads the form without a time zone itself.
   Held by: test WRT-06.
5. **A secret in a header.** How does a next try get the secret? Options: (a) the action keeps the filled node without the secret and fills only these headers again. (b) the action keeps the headers encrypted with the key of the run. Recommended: (a), because the first try uses the same step. All functions of an expression give the same result for the same values. Only `execution.secrets` uses key material (decision 73), so (b) needs a new contract. The filled request of a try, with its secrets, ends before the wait starts.
   Held by: a test of the action: the fake secrets get a new question before each try, and the 2 headers are the same.
6. **The time in the tests.** How does a test wait for 1 hour? Options: (a) the wait is 1 part that a test replaces, next to the clock of the run. (b) the tests use short waits. Recommended: (a). A fake writes each length down and moves the clock, so a test has no real wait and no unstable time. Production uses the clock of the run for a date in `Retry-After`, and only 1 time for each wait.
   Held by: test WRT-04, WRT-06.
7. **The way of `repeats` to core.** Options: (a) a number in the report at the end of a node. (b) 1 report for each repeat. Recommended: (a), because the run record has the field only at the end of an execution. With (b), a LOOP with many failures gives many reports that nobody reads.
   Held by: test WRT-03.

## Interfaces and contracts

**The endpoints.** No new endpoint. The nodes in the workflow endpoints get `timeoutSeconds` and `retry`. The read of a run gets `repeats`. The OpenAPI document shows the 3 fields.

**The warning.** Its code is `retry-not-safe`. The save, the check and the read of a workflow give it, the same as the warning about `contentType`.

**The contracts, by responsibility:**

- **The wait before a next try** (`execution.node`): decision 2. After the answer "the run ends", the action gives the failure of the last try. The run then counts as stopped before its usual end, also with `continue` and also for the last node. A stop after the wait, but before the request of the next try, has the same result. If that request is open at the stop, its try gives the result of the node (decision 72).
- **The start value and the URLs of a list** (`execution.node`, `execution.paging`): a wait keeps no protected value except the start number. Each try of page 1 asks for the start value again. Each request makes its URL again.
- **The result of a node** (`execution.node`): it gets the number of the repeats. A field that is incorrect only in a later try gives a failed request, because an earlier request went out.
- **The full response** (`execution.request`): it gets the time of `Retry-After`.
- **The state of a page** (`execution.authentication`): it tells if the page used its automatic repeat after 401. A step value of an earlier try counts as a kept value (decision 76).
- **The messages** (`execution.authentication`): the message of `timeout` names the field `timeoutSeconds` of the node when the node has it. The action adds the number of tries.
- **The report at the end of a node** (`common.transport`): it gets the number of the repeats.
- **The job message** (`common.transport`): its nodes get the 2 fields. The format number stays, because no engine is released (decision 78).

**The run record.** A node in the collection `runs` gets the optional field `repeats`. A run record without the field stays readable.

**The settings and the bootstrap properties.** None: the 2 fields belong to the OpenCelium user. No new dependency.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WRT-01, WRT-02 | Unit tests of the rules, and 1 full-application test for each criterion |
| WRT-03 to WRT-07 | Unit tests of the action with a WireMock server and a fake of the wait |
| WRT-08 | Unit tests of the flow with held threads. 1 full-application test with a wait of 300 seconds and a stop |
| WRT-09 | Unit test of the action, with the real time limit. 1 full-application test for the unchanged connector |

A full-application test for WRT-03 and WRT-04 has real waits of 1 and 2 seconds. It shows `repeats` in the run record, also as a sum in a LOOP.

More tests:

- **The header:** a table with seconds, 0, a date in the past, the 3 date forms, too many digits, a negative number and a text.
- **The places:** 20 nodes wait, and node 21 starts. After the wait, a node waits for a free place, and after a stop it starts no next try.
- **The longest run time** ends during a wait. The run is failed with `run-too-long`, and the node shows its last error.
- **The authentication steps:** a page with 3 tries has 1 automatic repeat after 401. A wait of a node does not hold a second node with the same step.
- **The secrets:** during a wait, the action holds no URL from a protected item, and on page 1 no start value. No log line, message or run record holds a secret or the value of `Retry-After`.
- **The limits:** a run starts with the lowest and with the highest values that a save accepts.

The tests use the moved clock, the fake nodes, the fake secrets, the held threads and the recorded reports of `testsupport`. A new fake there replaces the wait.

## Risks

| Risk | How the plan handles it |
|---|---|
| A node keeps its filled request during a wait, and it has no place. More than 20 of these requests can be in the memory of a run. | Accepted. The branches and `concurrency` limit their number. Of the failed try, the wait keeps only the reason, the status code and the message. The earlier pages of a list stay. |
| The interrupt of a stop reaches an open request. | Only a thread in the wait gets it, and no wait starts inside a calculation. The engine removes a late interrupt before the next request. |
| A node gives its place back 2 times, or never. | The flow knows for each node if it has a place. A node that a stop ends in the wait takes no new place. |
| A step value becomes invalid during a long wait. | The external system answers 401, and the automatic repeat sends the steps again, 1 time for each page. |
| An external system accepts a step value for 1 request only, and it refuses the next try without the status code 401. | Accepted: the node fails, the same as for the next page of a list (decision 76). |
| The wait of 1 node holds other nodes with the same authentication step. | The turn for the steps ends before the wait starts. |
| The process ends during a wait. | The stop of the process ends the wait. No next try asks for the closed key of the run. |
| The clocks of the external system and of the engine differ. | Accepted: a wait until a date is wrong by this difference. |
| After the first release, an old engine ignores a new field of a node without an error. | From then on, each new field of a node gets a new format number (decision 78). |
| The limits in core and in the engine become different. | The test of the lowest and the highest values fails. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The rows of the flow, the actions of the nodes, the request client and the authentication steps in architecture section 3.3 name the repeat.
- These specs agree with the feature: workflows, workflows-request, workflows-run, workflows-run-errors, workflows-run-loop, connectors, connectors-authentication and proxy.
