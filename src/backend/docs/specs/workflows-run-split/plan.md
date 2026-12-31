# Workflows: a list in more than 1 request: the plan

## Approach
The action of a node divides the list itself, and it sends the requests in sequence, as the pages of a list. First it fills the element form 1 time for each element of the source list. The execution data gives the values of all elements in 1 answer, and each element gets its own view of them. Then the action divides the filled list and examines the size of each element, before the first request goes out. After each request, the action gives the result to the run intake through a new contract. The execution data keeps only the values that later nodes read, and the number of the request is 1 more level after the rounds. Core and the engine find the source list of a reference with the same block.

## Modules and packages
No new package and no new module. The division is in the engine library, for the 2 deployment shapes (decision 3).

| Package | Change |
|---|---|
| `core.workflow.rules` | The rules of `split` and of the element form |
| `core.monitoring` | The new fields of the run record, with the sum in a LOOP |
| `common.transport` | The report at the end of a node, the error, the job message |
| `execution.path` | The values of a path for each element of its source list, the steps of a definite path |
| `execution.reference` | The source list of a reference, the count with a request selector |
| `execution.data` | The values of each request, the values of each element |
| `execution.node` | The fill of the element form, the division, the requests, the check of the paging |
| `execution.authentication` | A stop that prevents the next request, the message of `element-too-large` |
| `execution.engine` | The run intake reads `split` and connects the action with the execution data. The flow accepts more than 1 failed request for a node. |

The division stays in `execution.node`, because it uses the filled fields of that package. Core and the engine each have the limits as constants, as for `retry`.

## Decisions

1. **The place of the requests.** Which block sends the requests? Options: (a) the action of a node, as for the pages of a list. (b) the flow, as for the rounds of a LOOP. Recommended: (a), because 1 execution keeps the step values and the place of the open node. With (b), each request is an execution of its own in the run record.
   Held by: test SPL-01, SPL-07.
2. **The way of a result to the execution data.** Options: (a) the action gives each result directly after its request, through a contract. (b) the action gives all results at the end of the node. Recommended: (a). With (b), 50 responses of 20 MB use 1 GB until the last request ends. With (a), the action holds 1 response, and the execution data keeps only the values for later nodes (decision 69).
   Held by: a test of the action: the result of request 1 comes before request 2 goes out.
3. **The number of a request in the execution data.** Options: (a) 1 more level after the rounds. (b) a map of its own for the requests. Recommended: (a), because `[*]`, `[0]`, `no-round` and the end of the reads then have 1 implementation. Only the end of the node gives the number of the requests, because a failure can prevent the next ones. Thus, for `[-1]`, the execution data keeps the result of each request and deletes the one before it.
   Held by: test SPL-08.
4. **The kept values of the elements.** What does the execution data keep for a reference in the element form? Options: (a) for each element, its value or the reason of the missing value. (b) the full elements of the source list. (c) the list of the found values, as for a reference in another field. Recommended: (a). With (c), 1 ticket without a title moves each later title to the wrong ticket. With (b), the full tickets stay in the memory, against decision 69. 1 evaluation gives the values of all elements for 1 reference.
   Held by: test SPL-04, SPL-05.
5. **The values of 1 element.** How does an expression or a script read them? Options: (a) a view of the execution data for 1 element, which implements the contract of the values (decision 68). (b) a text for each element, with `[17]` in the place of `[*]`. Recommended: (a), because the engine prepares each text 1 time (decision 72). With (b), the engine reads each text 10,000 times, and a filter has no such number.
   Held by: test SPL-04.
6. **The element form in the prepared node.** Options: (a) it stays an array with 1 entry. Only the fill and the list of the references know its meaning. (b) it is a new kind of value in the body. Recommended: (a). The preparation looks for placeholders, secrets, scripts and numbers in each array, so it also finds the ones in the element form. With (b), each of these examinations must know the new kind. If 1 of them does not, a node can send a secret.
   Held by: a test: each of these 4 parts gives the same result in the element form and in another array.
7. **The text of a request.** When does the action write the JSON text of a request? Options: (a) directly before the request goes out. (b) for all requests before the first one. Recommended: (a). With (b), the memory holds the full list 2 times, and also the value of each placeholder (decision 13). The division writes each element 1 time to count its bytes, and keeps no text. Thus an element with too many levels is an error before the first request.
   Held by: test SPL-02, SPL-05.

## Interfaces and contracts

**The endpoints.** None is new. The nodes in the workflow endpoints get `split`. The read of a run gets the fields of the run record below. The OpenAPI document describes them and the codes.

**The codes of a save.** The numbers are the cases of the spec:

| Code | Case |
|---|---|
| `unknown-field` | 1 |
| `split-list-place` | 2, the place |
| `split-body-format` | 2, the format |
| `split-element-form` | 3 |
| `split-source-list` | 4 |
| `round-selector-count` | 5, in core and in the engine |

**The contracts, by responsibility:**

- **The source list of a reference** (`execution.reference`): it gives the source list, or tells that the reference has none, and it compares 2 source lists. It finds a LOOP through the order, so 2 nodes of 1 LOOP have the same source list.
- **The rule of the reader** (`execution.reference`): it gets the aliases of the nodes with `split`. It counts the request selector, and it permits `failed` with and without one.
- **The path dialect** (`execution.path`): it gives the steps of a definite path, and core and the action find the place of `list` with them. A second operation gives the value of a path for each element of its source list. `$` in a filter stays the root of the full body.
- **The start of a run** (`execution.data`): the preparation names the references of the element form apart from the other references of the node. It also names `failed` of a node whose rounds or requests are the source list, because this value tells which of them give no element.
- **The values of the elements, and the result of a request** (`execution.node`): 2 contracts of the action. The run intake implements them, because `execution.node` does not use `execution.data`. The reads of the node end only after its last request.
- **The result of a node** (`execution.node`): a new kind for a divided list, with the 3 numbers, the errors and the number of the repeats. It holds as many errors as a run record permits.
- **The step values** (`execution.authentication`): all requests of the node share them, and each request counts as a page (decision 76).
- **The stop** (`execution.authentication`): a stop that prevents the next request counts as prevented work, also after a failed request. Thus the run gets the state of the stop, and the node stays `failed`.
- **The check of the paging** (`execution.node`): the preparation gives `split-with-paging`, because the job message holds the invoker operation (decisions 72, 73).
- **The report at the end of a node** (`common.transport`): it gets the 3 numbers. An error gets `request` and `element`.
- **The job message** (`common.transport`): its nodes get `split`. The format number stays, because no engine is released (decision 78).

**The run record.** In the collection `runs`, a node gets 3 optional number fields, 1 for each number of `requests`, and an error gets `request` and `element`. A stored node has no nested field, because an alias can be equal to its name. A run record without them stays readable.

**The settings and the bootstrap properties.** None.

## Test strategy

| Criteria | Kind of test |
|---|---|
| SPL-01, SPL-02, SPL-03, SPL-07 | Unit tests of the division, and of the action with a WireMock server. 1 full-application test for each criterion |
| SPL-04, SPL-05 | Unit tests of the path dialect, the execution data and the fill. 1 full-application test with a LOOP before the node |
| SPL-06 | Unit tests of the rules. 1 full-application test of a save |
| SPL-08 | Unit tests of the execution data and of the rule of the reader. 1 full-application test with a later node |
| SPL-09 | Unit test of the preparation. 1 full-application test with an invoker with paging |

More tests:

- **The size:** the calculated size and the size of the real body are equal. The table has umlauts, characters with an escape, large numbers, an empty list and the path `$`.
- **The place of a value:** without a title in ticket 2, the title of ticket 3 stays at ticket 3.
- **2 forms of 1 reference:** a field outside the element form reads the same path and gets the full list.
- **The source lists:** 2 nodes of 1 LOOP, a filter, a slice, an element of a LOOP, and the number of a round. 1 test has a filter with `$` after the source list.
- **The selectors:** `[*][*]` after a LOOP, `[-1]` in a LOOP and after a failure with `stop`, 0 requests, and a node that did not execute.
- **The stop:** during the fill, during request 2, and between 2 requests. In the last case, 1 test has a failed request 1.
- **The authentication steps:** they go out 1 time for 3 requests. Each request has its own repeat after 401.
- **The errors:** 101 failed requests give 100 errors, and `failed` is 101.
- **The secrets:** a raw request node asks for the secret of a header at each request. No log line, message or run record holds a value of an element.
- **The limits:** a run starts with the lowest and with the highest values that a save accepts.

The tests use the held threads, the fake secrets, the fake wait, the fake values and the recorded reports of `testsupport`. A new fake records the result of each request.

## Risks

| Risk | How the plan handles it |
|---|---|
| The source values, the filled list and the text of 1 request are in the memory together, until the last request. | Accepted in the spec for the full list. The source values are only the fields that the element form reads. |
| The fill of 10,000 elements holds a processor, and other runs wait. | The fill makes the same pauses as the flow. A stop ends it between 2 elements and in a calculation. |
| The calculated size is smaller than the real body. | 1 writer gives both. The test of the size compares them. |
| A script or an expression fails in each element. | After the first error of a field, the fill does not calculate this field again. |
| A node with very many requests holds 1 of the 20 places of its run. | Accepted, as for many pages. A wait before a next try gives the place back. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- In architecture section 3.3, the rows of the flow and of each changed `execution` package name the divided list.
- These specs agree with the feature: workflows, workflows-request, workflows-run, workflows-run-errors, workflows-run-retry, workflows-run-loop, workflows-scripts-run and execution-data.
