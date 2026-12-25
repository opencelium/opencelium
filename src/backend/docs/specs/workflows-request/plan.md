# Workflows: the request of a node: the plan

## Approach
The action of a node is a new package of `execution` with 3 operations. The first one prepares a node 1 time for a run. It divides each text into its parts and finds the errors that need no value of the run. The second one fills the parts with the values of 1 execution and examines the address. The third one gets the secrets, sends the request and reads the response. A value stays a part of its own until a writer encodes it, so no code reads it as a placeholder. The third operation uses the building blocks of the connector test: the Request Builder, the request client and the authentication steps (decisions 49, 53). Paging is a loop in this operation. Each result is a type, not an exception.

## Modules and packages

| Package | Content |
|---|---|
| `execution.node` | The 3 operations of the action, their input, their results and their errors, and the body writers for a node, which give these errors |
| `execution.paging` | The next value, the last page and the 1 response of WRQ-08. It sends nothing. |
| `execution.request` | The parts of a URL and of a header, the format that counts, and the full response |
| `execution.authentication` | The authentication steps before the request of a node, the kept values of a run, and the messages of a failed request |
| `execution.path` | The error conditions and the paths of a page, with the limits of a run |
| `core.dispatch` | The definition of `runs.max-pages` |

- The action is an execution feature that sends requests. So it cannot be in `core`, `worker` or `common`.
- `execution.node` gets each value through the contract of `execution.ocel`, and it does not know `execution.data`. Only the engine uses `execution.node`.
- The kept values of a run implement the contract of `common.connector`, as the connector session of core does (decisions 53, 73).

The 2 deployment shapes use the same packages.

## Decisions

1. **The request after the authentication steps.** The run of the authentication steps takes an operation of an invoker as its last request. What does it take for a node? Options:
   - (a) A last request from its caller, in 1 form for the connector test and for a node. The Request Builder gives its item names and its address, and makes it from the item values.
   - (b) An operation of an invoker that the action makes from the node.

   Recommended: (a). The steps, the kept values and the repeat after a 401 keep 1 implementation (decision 53). With option (b), a value `{token}` becomes a placeholder again, and a JSON value loses its type (WRQ-01, WRQ-03).

2. **The full response.** Decision 53 says that no body leaves the request client. But a later node reads the response (WRQ-09). How does the action get it? Options:
   - (a) 1 more operation of the request client gives the full response. Only the last request of a node uses it.
   - (b) Each operation of the request client gives it.

   Recommended: (a). The response to an authentication step holds a token, and it then stays in the request client. Candidate for section 7, in record 76: it changes a clause of decision 53.

3. **The authentication steps of many pages.** No request keeps the value of a step item without a `lifetime`. Which values do the pages of 1 node use? Options:
   - (a) The steps go out before the first page, and all pages use their values until a `lifetime` ends. A 401 for an earlier value sends the steps again and repeats that page 1 time.
   - (b) Each page sends the steps again, as a request of its own.

   Recommended: (a). Option (b) doubles the requests, and some external systems limit the tokens. The repeat applies to each page, because a token can end in the middle of a long list. Candidate for section 7, in record 76.

4. **The messages of a failed request.** The fixed messages of the reasons were in the connector feature of core, but a worker has no core. Where does a node get its message? Options:
   - (a) The messages move to `execution.authentication`, and the connector test uses them there. The messages that name the connector get a second form for a `request` node.
   - (b) The action has its own messages.
   - (c) The engine gives the code, and core makes the message for the run log.

   Recommended: (a). The same failed step then gives the same message in a connector test and in a run. With option (b), 2 texts for 1 reason get out of step. With option (c), an error in a report has no message (engine document, section 9). Candidate for section 7, in record 76: it changes a clause of decision 53.

5. **The types of the input.** The job message has no contract. Where are the types of a node and of the data of its connector? Options:
   - (a) In `execution.node`. The feature of the engine reads the job message into them.
   - (b) In `common`, as the first part of the job message.

   Recommended: (a). The spec of the job message can then select its own form (decision 73).

## Interfaces and contracts

**The input.** The preparation gets the data that are the same for each execution:

- the JSON of the node, with its alias, its type and its path in the workflow
- the items, the authentication steps and the operation of the invoker
- the public values, the addresses and the limits of the connector
- the name and the addresses of each secret global variable
- the limits of the run.

Each execution gets 4 more parts:

- the values for the node and its rounds, through the contract of decision 68
- the kept values of the run for this connector
- an operation that gives the protected values of the connector
- an operation that gives the proxy with its password.

The action calls the last 2 only after the check of the address, and it keeps no plaintext after the request. The building block for the secrets of a run is behind them (decision 73).

**The results.** The preparation gives a prepared node or its errors. The prepared node also gives its references, for the list of readers (decision 69). The fill gives a filled node or its errors. The send gives 1 of the 3 results of the spec, with the filled request for the execution data. A placeholder stays a placeholder there. With a secret, the header part is only a mark, so a later read of it gives `secret-in-request` (execution-data spec).

**The secrets.** The preparation finds each reference to a secret global variable, also in an expression. The send asks for the value of such a header, not the fill. The fill refuses a value with the secret mark as an error of the engine.

**The engine features.** The wait for a free place goes between the fill and the send. The loop of the pages is the 1 place for the stop and for a report. The action has no parameter for them.

**The text of a value.** `execution.ocel` has the operation, with its limits and the secret mark. In a text with other characters, the operation gets the reference and holds no value during a wait. A full text value needs no operation. It gets only a number, `true` or `false` as a value.

**The work without the calculation.** Only the fill and a header with a secret need the calculation. Each other part can come before it: the setting, the preparation, the body writers, the full response, the authentication steps and the paging.

**The request client and the Request Builder.** The operation of decision 2 reads the body for each status code. The fill and the client examine a header with 1 shared rule. The body writers of an invoker stay as they are, because they write default values.

**The paths of a response.** With 1 parse, 1 operation reads the error conditions and the paths of a page. It uses the limits of the run. A connector test keeps its limit of 1 MB, where a condition on a larger body does not apply.

**The paging.** The first page keeps its body as a text. Each other page keeps only the text of its page array, because 20 MB need up to 249 MB as JSON values.

**The setting.** `runs.max-pages` is a runtime setting of the installation (decision 20). Core can reach the database without it, and it gives no access (section 6.4). Its definition is next to the other `runs.*` settings.

The feature adds no endpoint, no bootstrap property, no transport change and no dependency.

## Test strategy
`execution` has unit tests only. Its tests of the request client send real HTTP requests to WireMock on the loopback address and to the test proxy (section 6.8). The tests of the send do the same: "Real HTTP" in the table. 1 fake of `testsupport` implements the contract for a value, also for the calculation. Another fake gives the plaintexts and records each call.

| Criterion | Test in `execution` |
|---|---|
| WRQ-01 | Unit: each row of the table of the values, with each JSON type and each place. |
| WRQ-02 | Unit: each code, 2 incorrect fields, and the limit of the errors. |
| WRQ-03 | Unit: a value `{token}` in each place, next to a placeholder. |
| WRQ-04 | Unit: each format. Real HTTP: the received body and its media type. |
| WRQ-05 | Unit: each part of a URL that can change the host. A refused address gives 0 calls for a plaintext. |
| WRQ-06 | Real HTTP: 2 nodes on 2 threads, the end of a lifetime, a 401 for 2 nodes, and an address that changes after a step. |
| WRQ-07 | Real HTTP: the test proxy, a direct host, and an unknown TLS certificate. |
| WRQ-08 | Unit: each paging kind and each end. Real HTTP: 3 pages, and each limit. Full application in `core`: the setting. |
| WRQ-09 | Real HTTP: a 404 with a body, an error condition in a body above 1 MB, and all log lines at the level TRACE. |

The tests of the connector test keep their expected values. For the hand tests, an example test executes the nodes of a small workflow. It prints each received request and each result.

## Risks

| Risk | How the plan handles it |
|---|---|
| Each page opens a new HTTP connection. With a round trip of 50 ms, 10,000 pages need approximately 17 minutes more. | Accepted here. The HTTP client of a run stays an open decision (engine document, section 17). The time limit closes the client, so 1 client for many requests needs another stop. |
| 2 nodes get a 401 at the same time, and the second one ends the new token. | A node ends only the kept values that it used. |
| A filled body with many large values uses much memory. | Each value has the limits of its evaluation. The limit of the sum is an open decision of the engine. |
| A value of the connector breaks a header or a limit of the computed items. | The send gives a result, not an exception: an incorrect node before the first request, else a failed request. |
| A message or a log line shows a value. | The code that makes a message gets names, types and codes, but no value. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The folder `docs/decisions/` has the record 76, with decisions 2, 3 and 4 and the points that the spec names for it.
- The 3 open decisions of the spec are closed or name only their open part.
- Section 3.3 has a block for the paging. Sections 3.4 and 6.4 name the setting, and section 6.8 names the tests of the send.
- The feature of the engine gets 2 inputs. The job message holds the value of `runs.max-pages`. The workflow check and the engine find the references of a node through 1 building block.
