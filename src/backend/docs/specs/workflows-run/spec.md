# Workflows: the run

## User story
As an OpenCelium user, I want to run my workflow, see the state of each node and stop the run, so that my systems exchange their data.

## Context
The engine can execute 1 node, but nothing executes a full workflow. Sections 3.3, 3.4 and 6.2 of the architecture document apply. Sections 3 to 5, 7, 9, 10, 13, 14 and 17 of the [engine document](../../execution-engine-arch.md) apply too.

## Scope
The engine in the process of core executes each run that core gives it (workflows-run-start spec).

```http
POST /api/runs/{run}/stop    the stop of a run
GET  /api/runs/{run}         the read of a run record
```

**The preparation.** The engine examines the full workflow before the first request of the run. 1 mistake fails the run, also at a node that the run possibly does not reach. If not, a run can fail in the middle and leave incomplete data. The engine gives all errors together:

| Mistake | Code |
|---|---|
| A field that needs no value of the run is incorrect. | The codes of the workflows-request spec |
| The engine cannot read an expression or a reference. | The code of the same error at a save |
| A script has a mistake that needs no value of the run, or the engine has no script engine. | The codes of the workflows-scripts-run spec |

**The flow.** The engine executes the entries of `order` in sequence, each one after the end of the entry before it.

- **A node with a request.** The workflows-request spec gives its request and its result, and the workflows-run-retry spec gives its repeats. The workflows-run-split spec gives the requests of a node with `split`.
- **A script node.** The workflows-scripts-run spec gives its run and its result.
- **An IF node.** The engine calculates `condition` and executes the entries of `then` or of `else`. Another value than `true` or `false` gives `wrong-result`.
- **A LOOP node.** The workflows-run-loop spec gives its list, its rounds and its result.
- **A Parallel node.** All branches start at the same time, and each one executes its entries in sequence. The next entry starts after the end of all branches. An empty branch of an IF or of a Parallel is correct. The engine keeps no order between the requests of 2 branches.
- **The limit of the open nodes.** A run has 20 nodes or less with an open request or script at the same time (assumption). The next node waits and shows `not-started`. It does not start after a stop. A node in the wait before a repeat has no open request, and it shows `running` (workflows-run-retry spec). A node in the wait for its connector also has no open request. The connectors-limits spec gives its state.

A run starts immediately after the engine accepts its job message, also when the workflow has an open run (assumption).

**The states of a run:**

| `state` | Meaning |
|---|---|
| `waiting` | The run did not start. |
| `running` | The engine executes the run, also during the stop procedure. |
| `completed` | The flow came to the end of `order`. `errors` can hold the errors of nodes that continued after a failed request (workflows-run-errors spec). |
| `failed` | An error stopped the run. `errors` holds the reasons. |
| `stopped` | An OpenCelium user stopped the run. |

The last 3 are the **end states**, which do not change.

**The stop procedure.** 1 procedure applies to each reason that stops a run:

1. No new node, no new script and no new round of a LOOP starts.
2. The engine sends no new request, no repeat, no next page of a list and no request after an authentication step. It also sends no next request of a divided list. A wait before a repeat (workflows-run-retry spec) and a wait for a connector (connectors-limits spec) end immediately.
3. An open request can end, because nobody knows if the external system already did its work. After its last request, a node gets its usual result. An open script can end too (workflows-scripts-run spec).
4. The run gets its end state when no request and no script is open.

The first reason gives the end state (assumption). `errors` also holds each error that comes after it. A lost database that is not the first reason adds no error for the full run (assumption). If a stop prevents nothing, the run keeps the state of its usual end (assumption).

**The stop by an OpenCelium user.** The request has no body. The response has the status code 202 and the run record, which can still show `waiting` or `running`.

- A run that still waits when it gets the stop shows `stopped` and sends nothing.
- A second stop gives the same response, and `stop` keeps the first sender (assumption).
- A stop after the end of the run gets 409 with `run-ended`.
- Each core instance accepts the stop. The run gets it 5 seconds later or earlier (assumption).

**The run record.** The run record (workflows-run-start spec) also has `startedAt`, `stop`, `restarts` and `nodes`.

```json
{
  "run": "r-81f2",
  "state": "failed",
  "requestedAt": "2030-01-02T02:00:00Z",
  "startedAt": "2030-01-02T02:00:01Z",
  "endedAt": "2030-01-02T02:00:04Z",
  "stop": null,
  "restarts": 0,
  "nodes": {
    "getTickets_1": { "state": "done", "startedAt": "2030-01-02T02:00:01Z", "endedAt": "2030-01-02T02:00:02Z", "statusCode": 200 },
    "if_1": { "state": "done", "startedAt": "2030-01-02T02:00:02Z", "endedAt": "2030-01-02T02:00:02Z", "branch": "then" },
    "createCI_1": { "state": "failed", "startedAt": "2030-01-02T02:00:02Z", "endedAt": "2030-01-02T02:00:04Z", "statusCode": 404 },
    "chat_1": { "state": "not-started" }
  },
  "errors": [
    { "alias": "createCI_1", "path": "/draft/nodes/createCI_1", "code": "status-code", "statusCode": 404, "message": "..." }
  ]
}
```

The names are assumptions (assumption). `stop` holds `username` and `requestedAt`.

| `state` of a node | Meaning |
|---|---|
| `not-started` | The node did not start. |
| `running` | The node has no result yet. |
| `done` | The node has its result. |
| `failed` | The node has an error. `errors` holds it, with the alias. |
| `stopped` | The stop procedure ended the node before its result, for example between 2 of its requests, during a condition, before a script, or between a script and the request (assumption). A stop in the wait before a repeat gives `failed` (workflows-run-retry spec). |

- `nodes` has each node of the workflow version of the run. It is `null` until the end of the preparation (assumption).
- `startedAt` is `null` until the start of the flow.
- An IF node shows `done` after its condition, and a Parallel node immediately (assumption). An error in an entry belongs to its own node.
- The workflows-run-loop spec gives the states, the times and the numbers of a LOOP node and of each node in a LOOP.
- `statusCode` comes from the last response of the node, without the authentication steps (assumption). A node with `split` has no `statusCode` (workflows-run-split spec).
- The workflows-run-restart spec gives the field `restarts` of the run. The workflows-run-retry spec gives the field `repeats` of a node. The workflows-run-split spec gives the field `requests` of a node, and the fields `request` and `element` of an error.
- A read shows a change 2 seconds later or earlier (assumption). If the database does not answer, the run continues, and core writes the states later. If core cannot write the run record for 4 minutes, the stop procedure fails the run with `database-lost` (assumption). Thus a `failed` run sends no new request.
- `errors` has 100 errors or less (assumption), each with the form of the spec that gives it. It is empty until the end of the run (assumption). The errors of the nodes that continued come last.

**The other errors of a run:**

| Code | Case |
|---|---|
| `internal-error` | The engine has a defect, core has a defect at the turn of the run, or the memory is not sufficient. The application log has the cause, with the `errorId` of the error. |
| `process-ended` | The process of the engine ended between the turn and the end of the run, and the run did not continue. |
| `database-lost` | Core did not write the run record for 4 minutes, because the write was not possible. |

**The end of the process.** At a planned stop, core first waits 10 seconds or less for the runs in their turn (assumption). Then no new node, round or request starts. The engine waits 30 seconds or less for the open requests and scripts (assumption). A run that comes to its end in this time gets its usual end state. If the database does not answer, core waits 10 seconds or less for this last write (assumption). Each other run keeps its state.

After a planned stop or a crash, an open run continues at the next start of core (workflows-run-restart spec). If core does not start again, the run gets `failed` with `process-ended` 5 to 6 minutes later, when another core instance is active (assumption). A later start gives the same result. Each node with the state `running` then gets `failed`, with 1 more error `process-ended` that has its alias. For a node in a LOOP, the rules of the workflows-run-loop spec apply. The message tells that the external system possibly got the request. `endedAt` of the run and of these nodes is the last time at which core wrote the run record (assumption). A run without a turn fails with `start-too-late` at its latest start time (workflows-run-start spec).

**The protection.** No run record, response, error message or application log line holds a value of the run, a credential, a header or a body. The exceptions are the status code of a node and the branch of an IF node. The numbers of the repeats and of the requests of a node, and the numbers of the rounds and of the executions in a LOOP, are exceptions too. The same applies to the number of the request and of the element in an error. The workflows-run-log spec gives the 1 response that holds values of a run. At the end of a run, the engine deletes its execution data, the kept values of its authentication steps and the plaintext of its key. Core writes each state in the tenant of the run record.

**The access.**

- The read needs `view` on the workflow. The stop needs `execute`, because the sender of a start must be able to stop a mistake.
- The rules of the workflows-run-start spec for the sender of a start also apply to a stop.
- The 2 endpoints use only the run records of the current tenant.

**Accepted risks.**

- After a stop, each request that went out keeps its effect in the external system.
- A request can be open for more than 30 seconds after a planned stop. The execution data and the kept values of its run then stay in memory until the process ends.
- An OpenCelium user with `execute` can stop a run that another OpenCelium user started. The run record keeps the username after the delete of that OpenCelium user.
- A lost database fails each open run, and the external systems can keep incomplete data.
- After the delete of a workflow, its run records give 404. Thus nobody can stop its open run.
- A workflow that moved to a new owner runs without a confirmation. Its nodes can send data of the new owner to an address of the deleted OpenCelium user. The spec of the confirmation repairs this.
- In the cloud mode, a node can read from the network of the installation, and a later node can send that response to another address. The engine document has the open decision.

## Acceptance criteria

### The preparation

- **WRN-01** Given a workflow with 2 mistakes, when a run starts, then the run must fail before its first request.
  1. The run record names the 2 mistakes.
  2. Each node shows `not-started`.
  3. A mistake in a LOOP gives the same result, for example an incorrect expression in `items`.

### The flow

- **WRN-02** Given a node that reads an earlier node, when the run executes, then its external system must get that value.
  1. The run shows `completed`.
  2. Each node shows `done`.
- **WRN-03** Given a condition with the result `false`, when the run executes, then only the nodes of `else` must execute.
  1. The IF node shows the branch `else`.
  2. The nodes of `then` show `not-started`.
  3. A text as the result gives `wrong-result`.
- **WRN-04** Given a Parallel node with 2 branches, when the run executes, then the 2 requests must be open together.
  1. The next entry starts after the end of the 2 branches.
  2. With 25 branches, 20 requests are open together, and the other 5 nodes wait.

### The stop procedure

- **WRN-05** Given the status code 404 of a node without `continue`, when the run executes, then no later node must start.
  1. The run shows `failed`, and its error names the node.
  2. An open request of another branch ends, and its node shows `done`.
- **WRN-06** Given an open request, when an OpenCelium user stops the run, then the engine must send no new request.
  1. The open request ends.
  2. The run shows `stopped` and the username.
  3. A list gets no next page.
  4. A waiting run sends nothing.
- **WRN-07** Given only `view` on the workflow, when an OpenCelium user stops its run, then the status code must be 403.
  1. Without access, it is 404.
  2. After the end of the run, a sender with `execute` gets 409.

### The state

- **WRN-08** Given an open run, when an OpenCelium user reads it, then the response must show the state of each node.
  1. It has the times and the status codes.
  2. No response and no application log line holds a value of the run.
- **WRN-09** Given a started run, when core does not run for 6 minutes, then the run must show `failed` with `process-ended`.
  1. No node executes after a later start.
  2. An internal error gives an `errorId` that is in the application log.

## Out of scope
- The LOOP node (workflows-run-loop spec).
- The effect of `onError` (workflows-run-errors spec), and the repeat of a failed request (workflows-run-retry spec).
- The limits of the runs and of their duration, the setting for the limit of the open nodes, and the second start.
- A run that continues after a restart (workflows-run-restart spec).
- The run log, the masking, the live view and the list of the runs.
- The start by a schedule or by a webhook, the released version, and the execution quota.
- The workers and the broker.
- The change of a global variable by a run.

## Decisions that apply
Decisions 3, 4, 7, 15, 19, 23, 39, 41, 53, 56, 60, 61, 62, 64, 68, 69, 70, 71, 72, 73, 74, 75 and 76.

The feature closes a part of 2 open decisions of the engine document:

- "The run log": the stop of a run.
- "A workflow that moved to a new owner": the confirmation is necessary.

## Open questions
- The message of a failed node names the path of an error condition or of a step reference of the invoker, with its filter. A filter can hold a text that only the readers of the invoker must see. Can an OpenCelium user with only `view` on the workflow read this filter in the run record? Until the answer, the message names the full path (assumption).
