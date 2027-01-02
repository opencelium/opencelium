# Workflows: the LOOP node in a run

## User story
As an OpenCelium user, I want my workflow to do the same steps for each element of a list, so that 1 run sends all my tickets.

## Context
A response often holds a list, for example of tickets, and each element needs the same steps. The workflows spec gives the fields of a LOOP node, and this spec gives its run. Sections 3.3, 3.4 and 6.1 of the architecture document apply. Sections 4, 6, 8, 9, 11, 13 and 17 of the [engine document](../../execution-engine-arch.md) apply too.

## Scope
The engine executes each LOOP node of a workflow. A **round** is 1 pass through `body` for 1 element of the list.

```json
"nodes": {
  "loop_1": { "type": "loop", "items": "{#getTickets_1.rs.body.$.result[*]}", "concurrency": 3 },
  "if_1": { "type": "if", "condition": "{#loop_1.item.$.state} == 'open'" },
  "createCI_1": {
    "type": "operation", "onError": "continue", "connector": "8b20d4", "method": "POST", "url": "{url}/objects",
    "request": { "body": { "Title": "{#loop_1.item.$.title}", "Position": "{#loop_1.index}" } }
  }
},
"order": [
  { "alias": "loop_1", "body": [ { "alias": "if_1", "then": [ { "alias": "createCI_1" } ], "else": [] } ] }
]
```

**The list.** The engine calculates `items` 1 time for each execution of the LOOP, before the first round:

| Result of `items` | Effect |
|---|---|
| A list | 1 round for each element, also for an element `null` |
| An empty list or `null` | 0 rounds, and the next entry starts |
| A missing value, another value, or another error | The LOOP node has the error, and the stop procedure of the workflows-run spec fails the run. |

The workflows-expressions-calculation spec and the workflows-scripts-run spec give the codes of these errors. The `path` is the field `items`, or the script in it.

**The rounds.**

- The rounds start in the order of the list. The first round is 0.
- `concurrency` is the largest number of open rounds in 1 execution of the LOOP. Without the field, it is 1, because many external systems limit their requests.
- When a round ends, the next round starts immediately. A LOOP has no groups of rounds, because 1 slow round then stops a full group.
- In a round, the entries of `body` execute in sequence, as in the workflows-run spec. `body` can hold each node type, also a LOOP.
- The entry after the LOOP starts after the end of all rounds.
- The engine keeps no order between the requests of 2 open rounds.
- The limit of the open nodes (workflows-run spec) applies to all rounds together. Thus a LOOP with `concurrency` 50 has 20 open requests or less.
- A `concurrency` that no save accepts stops the run before its first request, with `internal-error` (assumption).

The execution-data spec gives the values that a node reads in its round, and the values of all rounds after the LOOP.

**The errors.** A LOOP has no `onError`. The reason: the list is complete before the first round, so each error in a round belongs to a node.

| Error in a round | Effect |
|---|---|
| A failed request of a node with `continue` | The next entry of the round starts (workflows-run-errors spec). |
| A failed request of a node without `continue` | The stop procedure fails the run. |
| An incorrect node, or an error in a condition or in a script | The stop procedure fails the run, also when only 1 element is incorrect. |

- In the stop procedure, no new round starts. An execution in the wait before a repeat ends, and it counts as failed (workflows-run-retry spec). An execution in the wait for its connector ends too (connectors-limits spec).
- An error in a round has the field `round`. It holds the number of the round of each LOOP around the node, from the outer LOOP to the inner LOOP, for example `[3, 1]`. An error in the list of an inner LOOP has only the numbers of the outer rounds.
- The errors of the executions that continued have the order in which these executions ended, not the order of the list.

**The run record.** This is the part `nodes` after 3 tickets, with 2 open tickets and 1 failed request:

```json
"nodes": {
  "loop_1": { "state": "done", "startedAt": "2030-01-02T02:00:02Z", "endedAt": "2030-01-02T02:00:06Z",
    "rounds": { "total": 3, "ended": 3 } },
  "if_1": { "state": "done", "startedAt": "2030-01-02T02:00:02Z", "endedAt": "2030-01-02T02:00:05Z",
    "executions": { "running": 0, "done": 3, "failed": 0, "stopped": 0 } },
  "createCI_1": { "state": "failed", "startedAt": "2030-01-02T02:00:02Z", "endedAt": "2030-01-02T02:00:06Z",
    "executions": { "running": 0, "done": 1, "failed": 1, "stopped": 0 } }
}
```

The names are assumptions (assumption). The run record has no entry for each round, because its size must not depend on the length of a list.

- `rounds` of a LOOP node holds the number of its rounds and the number of the rounds that came to the end of `body`. The node does not have it until the engine knows the number of rounds (assumption).
- `executions` of a node in a LOOP holds the number of its executions in each state. A node that waits for its connector or for a free place before its first request, or that does not start, adds no execution. An execution in the wait before a repeat, or in a later wait for its connector, counts as running. A node without an execution does not have the field (assumption).
- A LOOP in a LOOP has the 2 fields. Each of its executions has a state of the column "LOOP node", and `rounds` holds the sum of all executions (assumption).
- `startedAt` of a node in a LOOP is the start of its first execution. `endedAt` is the end of its last one. The node does not have it while a LOOP around it is open (assumption).
- A node in a LOOP has no `statusCode` and no `branch`, because each round can have another value. The error of a failed request holds its status code. The workflows-run-retry spec gives the field `repeats` of such a node, and the workflows-run-split spec gives the field `requests`.

| `state` | LOOP node | Node in a LOOP (assumption) |
|---|---|---|
| `not-started` | The LOOP did not start. | The node has no execution. |
| `running` | The engine calculates the list, or a round is open. | The node has an execution, and a LOOP around it is open. |
| `done` | Each round came to the end of `body`, or the LOOP has 0 rounds. | Each execution is done. |
| `failed` | The list has an error, or the process ended during the LOOP and the run did not continue. | 1 execution or more failed. |
| `stopped` | The stop procedure ended the LOOP before its list, or before each round came to the end of `body`. | No execution failed, and 1 or more stopped. |

- The last 3 states of a node in a LOOP apply after the end of each LOOP around it. This also applies to a LOOP in a LOOP.
- After a planned stop or a crash, an open LOOP continues with its open rounds (workflows-run-restart spec).
- If the run does not continue, the open LOOP and each node with a running execution get `failed` and 1 error `process-ended`, without `round`. These executions count as failed (assumption). Each other node gets the state of its executions.
- `errors` has 100 errors or less (workflows-run spec). `executions` also counts each failed execution above this limit.
- Each OpenCelium user with `view` on the workflow sees these numbers and `round`. The run record holds no value of an element.

**Accepted risks.**

- 1 incorrect element stops the run in the middle of a list. The external systems then have only a part of the data.
- When an external system is down, a node with `continue` still sends its request in each round. Only the longest run time (workflows-run-limits spec) or an OpenCelium user stops the run.
- After more than 100 failed requests, the run record does not tell in which other rounds a request failed.
- 2 open rounds can write the same object of an external system. Nobody then knows the order of the 2 writes.
- A response without `result` gives an empty list for `result[*]`. The run then completes without a round and without an error.
- The number of rounds has no limit. A long list, or its values for a later node, can use all memory of core, in the cloud mode for all tenants.
- LOOPs in each other multiply their threads. 3 LOOPs with `concurrency` 50 can have 125,000 threads that wait, also in the cloud mode.
- A script in a LOOP runs in each round. 1 run can thus hold the script threads of all runs.
- Each request opens its own HTTP connection, also in a LOOP with 10,000 rounds. The engine document has the open decision.

## Acceptance criteria

### The rounds

- **WLO-01** Given a list with 3 elements, when the run executes, then each node in the LOOP must execute 3 times.
  1. Each round reads its own element and its own number.
  2. The rounds start in the order of the list.
  3. The next entry starts after all rounds.
- **WLO-02** Given 5 elements and `concurrency` 3, when the run executes, then 3 rounds must be open together.
  1. When 1 round ends, the next round starts immediately.
  2. After the LOOP, `[*]` gives the values in the order of the list.
  3. Without `concurrency`, only 1 round is open.
- **WLO-03** Given a LOOP in a LOOP, when the run executes, then each inner round must read its 2 current elements.
  1. An error in an inner round has 2 numbers in `round`.

### The list

- **WLO-04** Given an empty list, when the run executes, then the next entry must start without a round.
  1. `null` gives the same result.
  2. The LOOP shows `done`, and its nodes show `not-started`.
- **WLO-05** Given a missing value in `items`, when the run executes, then the run must fail before the first round.
  1. The error names the LOOP node.
  2. A text as the list gives `wrong-result`.

### The errors and the stop

- **WLO-06** Given a failed request in 1 round, when its node has no `continue`, then no new round must start.
  1. An open request of another round ends.
  2. The error has the `round`, and the LOOP shows `stopped`.
  3. A stop by an OpenCelium user also starts no new round.
- **WLO-07** Given a failed request in 1 round, when its node has `continue`, then all other rounds must execute.
  1. The next entry of that round starts.
  2. The run shows `completed`, and the error has the `round`.

### The state

- **WLO-08** Given an open LOOP, when an OpenCelium user reads the run, then the response must show its number of rounds.
  1. Each node in the LOOP shows its number of executions.
  2. No response and no application log line holds an element.
  3. If the run does not continue after a crash, the LOOP shows `failed`.

## Out of scope
- 1 request with many elements of a list, and the division of a list into more than 1 request (workflows-run-split spec). There, the rounds of a LOOP can be the source list of an element form.
- Groups of rounds, and a pause between 2 rounds.
- The limits of the requests of a connector (connectors-limits spec).
- The repeat of a failed request, for example after the status code 429 (workflows-run-retry spec).
- A stop after many failed rounds, and a limit for the number of rounds.
- A LOOP over an object. The function `entries` gives a list of its fields (workflows-expressions spec).
- The state, the request and the response of each round (the run log), and the live view.
- A run that continues after a restart (workflows-run-restart spec).

## Decisions that apply
Decisions 3, 8, 61, 68, 69, 71, 72, 73, 74, 75 and 80.

The feature closes the open decision "Default parallelism for each LOOP": the default is 1, without a setting.

The feature changes 1 clause of decision 72: the errors in a LOOP.

## Open questions
None.
