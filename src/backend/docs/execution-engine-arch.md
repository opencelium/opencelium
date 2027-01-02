# The architecture of the execution engine

This document tells how the execution engine executes 1 run of a workflow, from the trigger to the run log. It gives the target design. It does not tell the state of the code. The [architecture document](architecture.md) gives the design of the full backend, the decisions and the glossary. The spec of each feature gives the exact rules, the names and the values.

## Contents

- [1. The path of a run](#1-the-path-of-a-run)
- [2. The job message](#2-the-job-message)
- [3. The run intake and the preparation](#3-the-run-intake-and-the-preparation)
- [4. The flow](#4-the-flow)
- [5. The action of a node](#5-the-action-of-a-node)
- [6. The execution data](#6-the-execution-data)
- [7. The IF node and OCEL](#7-the-if-node-and-ocel)
- [8. The LOOP node](#8-the-loop-node)
- [9. The errors](#9-the-errors)
- [10. The reports and the run log](#10-the-reports-and-the-run-log)
- [11. The live view and the debugger](#11-the-live-view-and-the-debugger)
- [12. The scripts](#12-the-scripts)
- [13. The threads, the limits and the memory](#13-the-threads-the-limits-and-the-memory)
- [14. The working file, a restart and a crash](#14-the-working-file-a-restart-and-a-crash)
- [15. The global variables in a run](#15-the-global-variables-in-a-run)
- [16. The tenants and the secrets](#16-the-tenants-and-the-secrets)
- [17. Open decisions](#17-open-decisions)

## 1. The path of a run

```mermaid
flowchart LR
    S["Trigger<br/>schedule, webhook,<br/>OpenCelium user"] --> C1
    subgraph CORE["core"]
        C1["1. Keep the run in the run queue<br/>2. Examine the access levels<br/>3. Gather the data of the run<br/>4. Make the job message"]
        LC["Log collector<br/>the run record and the run log<br/>in the database of the tenant"]
    end
    subgraph ENGINE["engine, in core or in a worker"]
        E1["5. Run intake<br/>6. Preparation"]
        E2["7. Flow<br/>operation, raw request, IF,<br/>LOOP, Parallel, script"]
        E3["8. After each step:<br/>a masked report<br/>and a write to the working file"]
        E1 --> E2 --> E3
    end
    C1 -- "job message, 1 time" --> E1
    E3 -- "masked reports" --> LC
    LC --> B["Browser<br/>run history, live view,<br/>debugger"]
```

3 rules apply to each part of the engine:

1. During a run, the engine asks core for nothing, and it does not use the database of core. A worker asks core 1 question before it starts or continues a run (decision 73).
2. The monolith and a worker execute the same engine code (decision 3).
3. A report leaves the engine only after the masking (decision 75).

**The parts of the engine.** Each part knows only what it must know of the other parts.

| Part | Responsibility | It does not know |
|---|---|---|
| Run intake | It accepts a job message, prepares the workflow and starts the run. It gives a stop to its run. | The transport |
| Flow | It walks through the order of the workflow: IF, LOOP, Parallel and the stop procedure. | HTTP |
| Action of a node | It executes 1 node: fill the values, send, read. | The order |
| Values | The execution data, OCEL and the script runner give each value. | The node that asks |
| Requests | The Request Builder, the authentication steps, the request client and the paging | The workflow |
| Reports | They tell what occurred in each step. | The reader of a report |

**The terms of this document.**

| Term | Meaning |
|---|---|
| Run | 1 execution of a workflow |
| Engine | The module `execution`. Core and each worker contain the same engine code. |
| Job message | The data that core gives the engine for 1 run |
| Round | 1 pass of a LOOP, for 1 element of its list |
| Reference | `{#createCI_1.rs.body.$.id}`: a value of the run |
| Placeholder | `{token}`: a value of the connector of the node |
| Report | What the engine tells about 1 step of a run |
| Working file | The SQLite file of the engine with its open runs. A restart reads it. |
| Run log | The reports of 1 run. An OpenCelium user reads it. |
| Application log | The log of the Java process. It holds no value of a run. |

**The example of this document.** The names and the JSON fields in the examples are not a contract. The spec of each feature gives them.

```
getTickets_1                     GET   the new tickets
loop_1                           1 round for each ticket
  if_1                           is the ticket open?
    then: createCI_1             POST  a new CI
          parallel_1
            branch 1: updateTicket_1   POST  the CI number to the ticket
            branch 2: chat_1           POST  a chat message (a raw request node)
report_1                         POST  the list of the new CI numbers
```

## 2. The job message

Core makes 1 job message with all data of a run and gives it to the engine 1 time. After that, core only gets the reports (decision 73).

**Before a run**, core does these steps:

1. It gets the trigger: a schedule, a webhook or an OpenCelium user. It writes the run record, and the run waits in the run queue until its turn. The start data of a webhook waits encrypted in the database of the tenant, and the turn deletes it.
2. It examines the lock state of the sender ([workflows-run-limits spec](specs/workflows-run-limits/spec.md)). It also examines the lock state and the access levels of the owner of the workflow (decision 70). For a test run, the tester is also the owner ([workflows-test-run spec](specs/workflows-test-run/spec.md)). It also examines the required values of each connector and the workflow limit of each global variable (decisions 63, 64). For a global variable in a value of a connector, it examines the access level of the connector owner ([connectors-variables spec](specs/connectors-variables/spec.md)). It also looks for stop scripts of an old template file, which must have a repair before a run ([workflows-templates-legacy-repair spec](specs/workflows-templates-legacy-repair/spec.md)).
3. It gathers the data of the run, with the last saved version of the workflow. For a test run, it takes the content of the start.
4. It makes a new key for the run and encrypts the secrets of the run with it.
5. It gives the job message to the transport.

If a step is not successful, core writes the run record with the state `failed` and each reason. The engine gets nothing.

The engine has the data of a run from its start. Thus a later change of an ACL entry, of a connector or of a credential reaches no open run. Core also stops no open run after a lock of the owner or after the delete of a connector ([workflows-run-start spec](specs/workflows-run-start/spec.md)). Only a test run stops after a lock of its tester ([workflows-test-run spec](specs/workflows-test-run/spec.md)).

**The content of the job message:**

| Part | Source |
|---|---|
| The key, the name, the revision number, the nodes and the order of the workflow | The last saved version at the turn of the run, or the content of a test run |
| For each connector of the workflow: its name, the URL, the time limit, the TLS certificate check, the effective proxy, the accepted addresses, the public items, the authentication steps, the limits, the refusal rules and the secrets. Core replaces each reference to a global variable with its value at the turn of the run. For a connector with secret global variables, core gives only the accepted addresses that each of them also has. | The connector, its invoker and the global variables of the tenant |
| For each `operation` node: the pagination and the error conditions | The invoker operation that the node names (decisions 39, 62) |
| For the `request` nodes: the global proxy and the hosts without a proxy | The proxy settings |
| The global variables that the workflow reads, each with its revision number and its value at the turn of the run. A secret global variable also has its addresses. | The global variables of the tenant (decisions 64, 65) |
| The start data: for each name of the query and of the headers a list of texts, and the body as a text. The engine reads the body as JSON if its media type is JSON. Without a webhook and without sample data, the start data is `null`. | The call of the webhook, without the headers that hold a credential ([workflows-webhooks spec](specs/workflows-webhooks/spec.md)), or the sample data of a test run |
| The limits of the run and of its run log | The installation settings. A test run has no limit for a body in its run log ([workflows-test-run spec](specs/workflows-test-run/spec.md)). |
| The settings of the workflow, for example the time zone and the longest run time | The applied settings: the choice of the workflow, the admin limit or the default ([workflows-settings spec](specs/workflows-settings/spec.md)). Core calculates them, so the engine compares no choice with a limit. |
| The masking rules | The workflow |
| The format number, the latest start time, the key of the run and the signature of core | Core |

```json
{
  "format": 1,
  "run": "r-81f2",
  "tenant": "acme",
  "startedBy": "webhook",
  "startBefore": "2030-01-02T03:00:00Z",
  "workflow": { "nodes": {}, "order": [] },
  "connectors": {
    "6f1c2a": { "url": "https://tickets.example.com", "timeoutSeconds": 30, "secrets": { "token": "<ciphertext>" } }
  },
  "operations": { "getTickets_1": { "pagination": {}, "errorConditions": [] } },
  "globals": { "defaultTeam": "Support" },
  "startData": {
    "query": { "host": ["srv1"] },
    "headers": { "Content-Type": ["application/json"] },
    "body": "{ \"id\": 4711 }"
  },
  "settings": { "timeZone": "Europe/Berlin", "maxDurationSeconds": 86400 },
  "limits": { "max-response-size-mb": 20 },
  "maskingRules": []
}
```

The example shows the data of a job message before the encryption. The bytes start with the format number and the run ID in readable form. Then come the encrypted key of the run, the encrypted data and the signature of core.

**The 2 transports** (decision 4):

| | Monolith | With workers |
|---|---|---|
| Transport | `local`: a call in the same process | `amqp`: a message through the broker |
| The engine that takes the job message | The engine in core | The added worker that core selects. Core encrypts the key of the run for that worker only (decision 73). |
| A broker that is not reachable | Not applicable | The run waits, and the run record shows the reason. Core does not change to `local`. |
| The key that opens the key of the run | Core makes the key pair of its engine itself. | Each worker makes its own key pairs. |
| The public key of core, for the signature | The engine gets it from core in the same process. | Core sends it to the worker when an admin adds the worker ([workers spec](specs/workers/spec.md)). |

**The rules of the job message:**

- **The same bytes in the 2 shapes.** The `local` transport makes the bytes that the broker gets, and it gives these bytes to the engine. Thus a field that cannot go through the broker also fails in the monolith. Core and the engine share no object.
- **Compressed and encrypted.** Core compresses and encrypts the full job message, because the start data and the texts of a workflow are data of a customer. The secrets stay encrypted a second time, with the key of the run. The engine decrypts a secret only at the moment of a request.
- **A size limit.** An installation setting limits the size of a job message, below the largest message of the broker. Above the limit, the run record shows `failed` with a clear reason. The limit also applies in the monolith, so a workflow runs in the 2 shapes or in none.
- **A format number.** All messages between core and a worker have 1 format number. The heartbeat of a worker names it, and core selects only a worker with its own number. Without one, the run waits ([workers-runs spec](specs/workers-runs/spec.md)). An engine refuses a job message with an unknown format number, and the run record then shows `failed`. Decision 78 says when a change of the form gets a new format number.
- **A run that waits.** A run that waits for its turn has the state `waiting`. It waits in the run queue, as its run record in the database of its tenant. Core makes its job message only when a process has a free place (decision 82, [workflows-run-limits spec](specs/workflows-run-limits/spec.md)). With workers, core counts the open runs of each worker and selects the one with the most free places.
- **The latest start time.** The job message holds the latest time of its start. After that time, core shows the run as `failed`, and no engine starts it.
- **The question of a worker.** A worker asks core "can this run go on?" before it starts a run, and after each restart before it continues a run. Core answers "yes" only for an open run of this worker without a stop. Core writes its "yes" to the run record before it answers, so 2 core instances give the same answer. Without an answer, the run waits. After a "no", the engine deletes the data of the run ([workers-runs spec](specs/workers-runs/spec.md)).
- **A second delivery.** A broker can deliver a message a second time. The worker ignores a job message of a run that it has. For each other one, core answers its question with "no". Core does not send the job message of a run a second time.
- **A stop.** Core sends "stop this run". In the monolith, a stop gets to the core instance with the run through the run record in the database. That core instance gives it to its engine through the `local` transport. The engine does not start a waiting run that has a stop. With workers, core knows the worker of each run, and the stop goes to that worker through the broker. A run without a "yes" of core stops immediately, because its worker cannot start it.
- **The messages of core.** Core sends an engine 6 kinds of messages: the public key of core after the add of a worker, the job message, the answer to the question of a worker, the stop of a run, the confirmation of a message of a worker, and the heartbeat of core. With workers, core signs each of them except its public key (decision 77). The engine asks for no data. During a run, it asks nothing.

## 3. The run intake and the preparation

1 building block of the engine, the **run intake**, accepts a job message. The `local` transport calls it in the monolith. The listener of the queue calls it in a worker. After this point, the 2 shapes use the same code.

| Step | What occurs |
|---|---|
| 1 | The run intake reads the format number and the run ID at the start of the bytes. It refuses an unknown format number. |
| 2 | It examines the signature of core and decrypts the job message. Then it examines the latest start time. |
| 3 | It writes the job message to the working file and waits for the disk. The secrets stay encrypted. |
| 4 | In a worker, it confirms the message to the broker and asks core if the run can go on. It continues only after a "yes". In the monolith, the `local` transport does steps 3 and 4 together. |
| 5 | It prepares the workflow. |
| 6 | It makes the execution data, with the list of all readers and the values from the start. |
| 7 | It examines the latest start time again. After that time, it does not start the run. Before that time, it starts 1 virtual thread for the run and reports "run started". |

The run intake reports each refused job message to core, with the run ID and the reason. It also reports a run that comes after its latest start time. Core then shows the run as `failed`, and its place is free.

In a worker, a crash after step 3 leaves a saved run without an answer. After a restart, the worker asks core about each saved run. Without a "yes" until the latest start time, core shows the run as `failed`. In the monolith, a run without saved data fails at the next start of core ([workflows-run-restart spec](specs/workflows-run-restart/spec.md)).

**The preparation.** The engine reads each text of each node 1 time and divides it into its parts. Example, the node `updateTicket_1`:

| Field | Parts |
|---|---|
| `url`: `{url}/tickets/:ticketId/close` | The placeholder `url`, the text `/tickets/`, the path parameter `ticketId`, the text `/close` |
| `path.ticketId`: `{#loop_1.item.$.id}` | 1 reference: the element of the round, the path `$.id` |
| `header.Authorization`: `{token}` | The placeholder `token` |
| `body.CI`: `{#createCI_1.rs.body.$.id}` | 1 reference: the node `createCI_1`, the response body, the path `$.id` |

The condition of an IF node and each other expression become a tree (decision 68). A LOOP with 10,000 rounds uses the same parts and the same tree 10,000 times.

From all nodes together, the engine makes the **list of readers**. This list is the base of the execution data: the engine keeps only these values.

| Value | Readers |
|---|---|
| `getTickets_1`, response body, `$.result[*]` | `loop_1` |
| The element of `loop_1`, `$.state` | `if_1` |
| The element of `loop_1`, `$.id` | `createCI_1`, `updateTicket_1` |
| `createCI_1`, response body, `$.id` | `updateTicket_1`, `chat_1`, and `report_1` for all rounds |

**The mistakes that need no value of the run.** The preparation examines the full workflow before the first request. A run with such a mistake fails before a system gets data. Examples:

- a function or a form that this version of the engine does not accept
- a body format that the engine cannot send
- a secret global variable at a place that is not permitted
- a node whose connector is not in the job message

## 4. The flow

The flow walks through the order of the workflow, entry after entry (decision 72). An entry has 1 of 4 forms:

| Entry | What the flow does |
|---|---|
| A step: an `operation` node, a `request` node or a script node | It calls the action of the node and waits for its result. |
| An IF node | It calculates the condition and walks through 1 of the 2 branches. |
| A Parallel node | It starts 1 virtual thread for each branch and waits for all branches. |
| A LOOP node | It calculates the list and walks through the body 1 time for each element ([section 8](#8-the-loop-node)). |

The flow makes no graph. A save refuses a reference to a node that is not earlier in the order (decision 61). Thus each value that a node reads is there when the node starts, and no node waits for a value.

**The states of a run:**

| State | Meaning |
|---|---|
| `waiting` | The run waits for its turn, or the engine did not start it. |
| `running` | The flow walks through the order. |
| `completed` | The flow came to the end of the order. The run record also holds the errors of the nodes that continued after a failed request. |
| `failed` | The run stopped because of an error or a limit. The run record holds the reason. |
| `stopped` | An OpenCelium user stopped the run. |

**The stop procedure.** 1 procedure applies to each reason: a failed node, an internal error, a stop by an OpenCelium user, a limit of the run, and a working file that the engine cannot write.

1. No new node, no new round and no new script starts.
2. The engine sends no new request. A request that waits for a free place does not go out. The same applies to the next page of a list, to the next request of a divided list, to the next try of a failed request and to the request after an authentication step.
3. An open calculation, its wait for memory, the wait before a next try and the wait for a connector end. The wait of a next try for a free place ends too.
4. An open request can end. If the engine stops a `POST` request, nobody knows if the other system received it. An open script can end too.
5. The run gets the state `failed` or `stopped`. When the procedure prevents nothing, the run keeps the state of its usual end.

A stop of the application is not the end of a run ([section 14](#14-the-working-file-a-restart-and-a-crash)).

## 5. The action of a node

The action of a node does 8 steps. It sends nothing before all values are correct. The [spec of the request of a node](specs/workflows-request/spec.md) gives the exact rules.

Example: `updateTicket_1` in round 3. The ticket of round 3 has the `id` 4711, and `createCI_1` got `{"id": 9001}` in round 3.

```json
"updateTicket_1": {
  "type": "operation", "connector": "6f1c2a", "operation": "updateTicket", "method": "POST",
  "url": "{url}/tickets/:ticketId/close",
  "request": {
    "path":   { "ticketId": "{#loop_1.item.$.id}" },
    "header": { "Authorization": "{token}" },
    "body":   { "CI": "{#createCI_1.rs.body.$.id}" }
  }
}
```

| Step | What occurs | In the example |
|---|---|---|
| 1. Wait for a free place | First the place of the connector, then the place of the run ([section 13](#13-the-threads-the-limits-and-the-memory)) | |
| 2. Fill the values | Each reference, each expression and each script gives its value. The node reports all incorrect fields together. A header with a secret global variable gets its value, or its error, in step 5. | `ticketId` = `4711`, `CI` = `9001` |
| 3. Examine the address | The address of the filled URL must be an accepted address of the connector in the job message (decision 50, [section 2](#2-the-job-message)). For a `request` node with a secret global variable, it must be an address of that global variable (decision 64). | `tickets.example.com` is accepted. |
| 4. Send the authentication steps | Only if a kept value is missing, and 1 time for 2 nodes at the same time (decision 53) | |
| 5. Put in the secrets and send | A placeholder and a secret global variable become their value only here. | `POST https://tickets.example.com/tickets/4711/close` |
| 6. Read the response | The status code, then the error conditions of the invoker operation | `200`, and no error condition applies |
| 7. Read the other pages | Only for an operation with pagination. Steps 4 to 6 apply to each page. The result is 1 response (decisions 39, 76). | |
| 8. Give the result | The execution data keeps the values that later nodes read. The engine makes a report. | |

**The wait for a connector.** Before each request of an `operation` node, also a page and an authentication step, the engine waits for a free place and for the pace of its connector. It also waits for the end of a wait after a refusal ([spec of the limits of a connector](specs/connectors-limits/spec.md)). The first wait is step 1, so a node in its first wait holds no filled request. The node leaves the wait for a kept value before it waits for the connector, so no other node waits behind it.

**The next try.** A node with `retry` can send a failed request again after a wait ([spec of the repeat](specs/workflows-run-retry/spec.md)). The next try does steps 1 and 4 to 6 again, for 1 page only. Steps 2 and 3 occur 1 time, so each try has the same values. The engine puts the secrets in again at each try, and it keeps none of them during the wait. The kept values of the authentication steps stay, also the ones of an earlier try (decision 76).

**A divided list.** A node with `split` sends a long list in more than 1 request ([spec of the divided list](specs/workflows-run-split/spec.md)). Steps 2 and 3 occur 1 time, for the full list. With an element form, step 2 fills the form 1 time for each element of the source list. Each script of the form then runs 1 time for each element. Steps 4 to 6 occur for each request, one after the other. The node keeps its place between 2 requests, as between 2 pages, but not during a wait for its connector. Each request has its own response, and the execution data gets it before the next request goes out.

**A reference and a placeholder are different:**

- `{#...}` is a reference: a value of the run. Step 2 fills it, or step 5 in a header with a secret global variable.
- `{...}` is a placeholder: a value of the connector. Step 5 fills it.

The engine divides a field into its parts only in the preparation. A value that comes in is only data, and the engine does not read it as a field again. If a ticket has the title `{token}`, the engine sends the text `{token}` and not the value of the placeholder.

**The 5 results of a node:**

| Result | Example |
|---|---|
| Done | A response with a success status, and no error condition applies |
| Failed request | The status code `404`, a timeout, no HTTP connection, or an error condition that applies |
| Divided list | 3 requests, and request 2 failed. The result holds the numbers of the requests and the error of each failed request. |
| Incorrect node | A value is missing. The engine sends nothing and names each incorrect field. |
| Stopped | The stop procedure ended the node before its result, for example between 2 pages of a list. |

**The HTTP client.** The engine sends each request through the request client (decision 52). An HTTP client that the engine keeps for a run is an [open decision](#17-open-decisions).

## 6. The execution data

The execution data keeps the values of 1 run in memory, in a map. It keeps only the values that a later node reads, and it deletes a value when no node can read it again (decision 69). The [execution-data spec](specs/execution-data/spec.md) gives the exact rules.

**3 places hold data of a run.** Each place has its own purpose:

| Place | Purpose | Content | Until |
|---|---|---|---|
| Execution data, in memory | Later nodes read it. | Only the values that a later node reads | The last reader is done |
| Working file, on the disk | The run continues after a restart. | The same values, encrypted, and the steps | The last report of the run is confirmed |
| Run log | People read it. | The steps, with the masked requests and responses | The rules of [section 10](#10-the-reports-and-the-run-log) |

**The map.** The key of an entry is the node, the round, the part and the path. For a node that divides a list, it also holds the number of the request. Example: `createCI_1` ends in round 3 with a response of 2 MB, and later nodes read only `$.id`.

| Key of the entry | Value | Readers that are not done |
|---|---|---|
| `createCI_1`, round 3, response body, `$.id` | `9001` | `updateTicket_1`, `chat_1`, `report_1` |

The engine keeps this 1 entry and no other part of the 2 MB.

- The engine finds the value 1 time, when the node with the data ends. For a divided list, it finds the value at the end of each request. A later read is only a look into the map.
- For a reference in an element form, 1 entry holds the value of each element, or the reason of the missing value. Thus 1 ticket without a title does not move the titles of the other tickets.
- An entry does not change after its write. Thus parallel rounds and parallel branches read it safely.
- The execution data keeps a value as a small JSON text, so a number keeps each digit.
- It keeps the status code, a header and a part of the request in the same way, only for a reader.
- For a path with the number of a round, only the value at the definite part of the path before that number stays. Example: `$.items[{#loop_1.index}].id` keeps the value at `$.items`.
- A full body stays only for a reference to it, or when such a path has no definite part or reads the root in a filter.
- A path above a limit, or a path that finds nothing, does not stop the run at that moment. The entry holds that result, and it has an effect only when a node reads it.

**A node reads through its view.** The view knows the node and its current rounds. `updateTicket_1` in round 3 asks its view for `{#createCI_1.rs.body.$.id}` and gets the entry of round 3. An answer has 1 of 4 forms:

| Answer | Example | Effect |
|---|---|---|
| A value | `9001` | The node uses it. |
| `null` | `"id": null` in the body | The spec of the request of a node gives the effect for each place. |
| A missing value, with a reason | The path finds nothing, or the node did not execute | An error, if the reference has no `?` and no `orElse` |
| An error | The evaluation is above a limit | An error in each case. No operator hides it. |

A path only finds a value. It does not calculate: a function goes into an expression, for example `length({#getTickets_1.rs.body.$.result})`.

**When the engine deletes a value.** Each entry knows its readers from the start. These events end a read:

| Event | The reads that end |
|---|---|
| A node ends | The reads of this node |
| An IF node calculated its condition | The reads of the IF node, and the reads of each node in the branch that does not execute |
| A round ends | The reads of each node of the LOOP, for this round |
| A LOOP ends | The reads of the LOOP |

When the last reader of an entry is done, the execution data deletes the entry. A value from before a LOOP that a node of the LOOP reads stays until the LOOP ends. At the end of the run, the execution data deletes everything.

**The secrets.**

- A secret of a connector is not in the map. The kept part of a request holds the placeholder and not its value.
- The value of a secret global variable has the secret mark, and the execution data keeps no plaintext of it (decision 64).
- A reference to a part of a request that got a secret gives an error (decision 69).

## 7. The IF node and OCEL

OCEL makes a tree from the condition 1 time, in the preparation. The IF node calculates the tree with the values of its round. A condition can also be a script ([section 12](#12-the-scripts)). OCEL asks for a value only when it needs it, through the view of the node (decision 68).

```
{#loop_1.item.$.state} == 'open' && {#loop_1.item.$.priority} > 3

            &&
         /      \
       ==         >
      /  \       /  \
  state 'open' prio   3
```

| Ticket | Calculation | Result |
|---|---|---|
| `{"state":"open","priority":5}` | `true && true` | The branch `then` |
| `{"state":"closed"}` | `false`. OCEL does not read the right side. | The branch `else`. The missing `priority` is no error. |
| `{"state":"open"}` | `priority` is missing | An error with its position. The run stops. |

OCEL does not know HTTP, nodes or rounds. It knows 1 question: "give me the value of this reference". Thus the same OCEL code calculates the condition of an IF node, the items of a LOOP node and the value of a field.

After the condition:

1. The result must be `true` or `false`. Each other value is an error.
2. The flow walks through the branch `then` or the branch `else`.
3. The reads of the nodes of the other branch end ([section 6](#6-the-execution-data)).
4. The report shows the values that the IF node read, and the branch.

2 installation settings limit the time and the memory of 1 calculation. A calculation runs on the thread of its node ([section 13](#13-the-threads-the-limits-and-the-memory)). A secret global variable is not permitted in a condition, because the branch then shows a part of the secret.

## 8. The LOOP node

The engine calculates the list of a LOOP 1 time. Each element gets 1 round, and the key of each value holds the number of its round. A node in the LOOP reads the values of its own round. A node after the LOOP reads 1 round or all rounds.

1. The engine calculates `items`, an expression or a script, and gets a list. `null` or an empty list gives 0 rounds. A missing value is an error of the run.
2. It starts as many rounds as `concurrency` permits. Without a value, only 1 round is open.
3. In 1 round, the nodes run in their order.
4. When a round ends, the next round starts immediately. The LOOP has no fixed groups, because 1 slow round then stops a full group.
5. The entry after the LOOP starts after the last round.

```
concurrency = 3
thread 1:  round 0 ─────► round 3 ──► round 5 ...
thread 2:  round 1 ──► round 4 ─────────►
thread 3:  round 2 ───────────────► round 6 ...
```

**Example: `op_1` executes 10 times in `loop_1`.**

```
loop_1     items = {#getTickets_1.rs.body.$.result[*]}      10 tickets
  op_1     POST /ci             the response is {"id": 501} ... {"id": 510}
  op_2     POST /tickets/:id    body { "ci": "{#op_1.rs.body.$.id}" }
report_1   POST /report         body { "all":  "{#op_1[*].rs.body.$.id}",
                                       "last": "{#op_1[-1].rs.body.$.id}" }
```

| Data | Where | Until |
|---|---|---|
| The list of the 10 tickets | In memory, 1 small JSON text for each ticket | Each ticket: the end of its round |
| The `id` of `op_1` for `op_2` | The map. The key holds the round. | The end of that round |
| The `id` of `op_1` for `report_1` | 1 list with 10 places, 1 for each round | `report_1` is done |

| Reader | Reference | Result |
|---|---|---|
| `op_2` in the LOOP, round 4 | `{#op_1.rs.body.$.id}` | `505`, from its own round |
| `report_1` after the LOOP | `{#op_1[*].rs.body.$.id}` | `[501, 502, ..., 510]`, in the order of the tickets |
| `report_1` after the LOOP | `{#op_1[0].rs.body.$.id}` | `501` |
| `report_1` after the LOOP | `{#op_1[-1].rs.body.$.id}` | `510` |
| `report_1` after the LOOP | `{#op_1[12].rs.body.$.id}` | A missing value, with the reason `no-round` |
| `report_1` after the LOOP | `{#op_1.rs.body.$.id}` | A save refuses it, because the round is not clear. |

**What stays in memory depends on the reader:**

| The reader of `$.id` of `op_1` | In memory |
|---|---|
| No node | Nothing |
| Only `op_2` in the same LOOP | 1 value for each open round |
| `report_1` after the LOOP, with `[*]` | 10 values, until `report_1` is done |
| `report_1` after the LOOP, with `[-1]` | Only the value of the last round |

**More rules:**

- **The order.** With `concurrency` 3, the rounds end in another order. The list for `[*]` keeps the order of the elements.
- **A round without the node.** If an IF node skips `op_1` in round 4, `[*]` gives `null` at place 4. Thus the places of 2 lists agree.
- **A LOOP in a LOOP.** The key holds 2 numbers, for example "`op_1`, round `[3, 1]`". A reader outside the 2 LOOPs gets a list of lists.
- **The list.** The engine keeps the list as 1 small JSON text for each element. It makes the JSON value of an element only when its round starts.
- **A restart.** The working file names each node with its round. The engine does not calculate `items` again, and it skips the rounds that are done.

**An error in a round.** A LOOP has no `onError`, because each error in a round belongs to a node. The [spec of a LOOP in a run](specs/workflows-run-loop/spec.md) gives the rules.

- A failed request follows `onError` of its node ([section 9](#9-the-errors)). With `continue`, the round goes to its next entry, and the other rounds run.
- A mistake in the workflow stops the run, also when only 1 element is incorrect. An example is a missing value of 1 element.
- After the LOOP, `[*]` gives `null` for each round in which the node has no value.

## 9. The errors

There are 3 kinds of errors:

| Kind | Examples | What occurs |
|---|---|---|
| A failed request | The status code `404` or `500`, a timeout, no HTTP connection, a response that is too large, an error condition | `onError` of the node decides: `stop` or `continue`. |
| A mistake in the workflow | A missing value without `?`, a comparison of a truth value with a number, an error in a script | The run stops. |
| An internal error | A defect of the engine, or not sufficient memory | The run stops. The OpenCelium user sees an error ID, and the application log has the details. |

**The form of an error.** An OpenCelium user and a developer of the frontend must see where the error is and why. A message holds no value of the run and no secret.

```json
{
  "alias": "updateTicket_1", "round": [3],
  "path": "/draft/nodes/updateTicket_1/request/body/CI",
  "code": "missing-value", "reason": "no-place",
  "message": "The field 'CI' has no value. The response of 'createCI_1' has nothing at '$.id'."
}
```

An error of the preparation has no `round`. A failed request has the same form, with its status code and the authentication step that failed ([spec of the request of a node](specs/workflows-request/spec.md)).

**A node that continues.** With `onError: continue`, a failed request does not stop the run. A later node can read `{#getUser_1.failed}`. It is `true` or `false` after each execution of the node, also after a timeout without a response. The [spec of a run that continues](specs/workflows-run-errors/spec.md) gives the rules.

**The repeat of a request.** A repeat is a choice of the OpenCelium user on the node, and the [spec of the repeat](specs/workflows-run-retry/spec.md) gives the rules. Without this choice, the engine repeats a request only in 3 cases: 1 time after the status code `401` with a kept value, for each page (decisions 53, 76), a `GET` request after a crash, and an authentication step after a restart.

**An error in a Parallel node or in a LOOP node.** With `stop`, the other branches and the other rounds start nothing new, and the run fails. With `continue` on the node, only this node counts as failed, and its branch or its round continues.

## 10. The reports and the run log

The engine makes 1 report for each step. A report is 1 line of JSON, and the reports of a run are its run log. The engine masks each report and writes it during the run. Core stores the run log in the database of the tenant (decision 75).

**The reports:**

| Report | Content |
|---|---|
| Run started, run continued | The workflow as it was at the turn of the run, the trigger, the global variables, the number of restarts |
| Node started | The node, its round and its connector |
| Rounds of a LOOP | The number of the rounds, after the list is ready |
| Round ended | The LOOP and the round that came to the end of `body` |
| Node waits | The reason, for example a free place or a repeat |
| Request started | 1 try, 1 page or 1 request of a divided list: the request, before it goes out |
| Request ended | The duration, the response, the error |
| Node ended | Done or failed, the duration, the errors, the values that its fields read, and the reasons of the missing values. An IF node gives its branch. |
| Run stops | The reason |
| Run ended | The state, the duration, and the errors without an ended node |

```json
{"no":1,"type":"run-started","workflow":"Sync tickets","by":"schedule"}
{"no":2,"type":"node-started","node":"getTickets_1"}
{"no":3,"type":"request-started","node":"getTickets_1","rq":{"method":"GET","url":"https://tickets.example.com/tickets?state=new","header":{"Authorization":"{token}"}}}
{"no":4,"type":"request-ended","node":"getTickets_1","ms":412,"statusCode":200,"rs":{"body":{"result":[]}}}
{"no":8,"type":"node-ended","node":"if_1","round":[0],"values":{"state":"open"},"branch":"then"}
{"no":57,"type":"request-started","node":"createCI_1","round":[3],"rq":{"body":{"Title":"Ticket 4711","Email":"***"}}}
{"no":214,"type":"run-ended","state":"completed","ms":9120}
```

- Each report holds the run, a number that starts at 1 in each run, the time, the node and the round.
- A skipped node gives no report, because the IF node names its branch.
- A reader of the reports does not stop a run and does not make it slower.

**The 2 parts of a run log:**

| Part | Content | When |
|---|---|---|
| The facts | The steps, with the state, the time, the status code and the errors. Also the workflow as it was at the turn of the run | For each run |
| The data | The requests and the responses, and for each field its text, the values that it read, the reasons of its missing values and its result. Also the start data, the global variables with their revision numbers, and the name of each connector | For each run, because the cause of an incorrect value can be in each step |

**The masking.**

1. The run log shows no secret, without a rule. It shows the placeholder, for example `{token}`.
2. An OpenCelium user adds masking rules to a workflow: 1 node and a path, all nodes and a path, or a regular expression. A regular expression uses the pattern library of OCEL, so a pattern cannot hold a thread for a long time (decision 68).
3. If the engine cannot apply a masking rule, the report shows no body.
4. A value from a masked place keeps a mark. A later report shows the mask text at each place that got such a value.
5. For the result of an expression or of a script that read such a value, the report shows the mask text for the full result. The same applies to the lines and to the error text of that script.
6. A value that another system sends back has no mark. A masking rule for all nodes hides it.

**The engine writes the run log during the run.**

```
node ends ─► report ─► mask ─► working file of the engine
                                   │  1 block each second, or when the block is full
                                   ▼
                        monolith: a call          worker: events through the broker
                                   └──────────────┬──────────────┘
                                                  ▼
                                    log collector in core ─► database of the tenant
```

- After the loss of a worker, the run log holds each step until that moment.
- A long run shows its steps immediately, not at its end.
- The working file lets the run continue when the broker or core is slow, or when the database does not answer. The blocks go out later.
- The engine encrypts each report in the working file with the key of the run, because a report holds data of a customer.
- The engine forces a block to the disk before the block goes out. Thus core never has a report that the engine does not know after a power failure.
- Core takes the tenant of a block from its own data on the runs whose last block it did not confirm, not from the block. It answers a block of a run that it does not know with a stop, and it confirms the block.
- After a restart, a report can come 2 times. The log collector reads its number and ignores the second one.
- With workers, the engine encrypts each block with the key of the run, and core opens the block with its copy of that key. Thus only the worker of the run can make a correct block. The report of a refused job message has the signature of the worker (decision 87).

**The states of a run on a worker.** For the run record, a worker sends the nodes that changed, each with its complete values. Thus core needs no memory of the run ([workers-runs spec](specs/workers-runs/spec.md)).

**The storage.** Core stores a run log as a list of small compressed blocks, as tenant documents. To open 1 step, core reads only the block with that step.

- The facts and the data are 2 kinds of blocks, because they have different lives. Core deletes the blocks with the data and changes no other block.
- The facts hold the reports of each step without a value of the run. They stay readable in the database, because the run history filters them.
- Core encrypts the blocks with the data with the key of the run log, and the DEK of the tenant encrypts this key (decision 14). The run record holds the encrypted key. When the life of the data ends, 1 write removes this key, and then core deletes the blocks.
- Core keeps the draft of a run log at the turn of the run, 1 time for all runs with the same revision number. The reason: a changed workflow does not agree with its old run logs. Core adds the draft to the report of the start in a download, so the engine gets no layout.
- Each block records its compression method.
- Each block names the rounds of its reports. Thus core finds the steps of 1 round and opens only the blocks of this round.
- The content of a test run is the draft of its run log from the start. Its turn reads it there.
- A worker sends the data of a block in parts of 1 MB or less, because the broker limits the size of a message. The facts of the block go out last.
- The [workflows-run-log spec](specs/workflows-run-log/spec.md) gives the life of a run and its log, and the time that a run keeps its data.
- In the run log of a test run, a body keeps its full size. In each other run log, the engine cuts a large body and adds a note. The data of each run log have a size limit, and so do the data of all run logs of 1 workflow.
- The run log never stops a run. A report above a limit has only its facts.
- An OpenCelium user can download a run log as 1 file with 1 JSON line for each report.
- The storage is behind 1 contract in core, the API of the log collector. Thus another storage, or an external log tool, stays possible.

**The access.** View and Execute on the workflow give the facts. Edit and higher also give the data of a run log and of its steps. Only the tester has access to a test run ([workflows-test-run spec](specs/workflows-test-run/spec.md)).

## 11. The live view and the debugger

The debugger **replays** a run. It does not stop it. The run goes at its usual speed and sends real requests. The frontend shows the steps with pause, next step and next round. An open run and an ended run give the same steps.

**The browser pulls the data.** The run log is in the database during the run, a short time after the engine. Thus the live view has no path of its own for the data. A **step** is 1 execution of 1 node, with all its requests. The [workflows-test-run spec](specs/workflows-test-run/spec.md) gives the steps and their reads.

```
The state of a run, with 1 count for each node:
  {"run":"r-81f2","state":"running","nodes":{"loop_1":{"rounds":{"total":10000,"ended":4120}},"createCI_1":{"executions":{"running":1,"done":4118,"failed":2}}}}

The browser then asks for the part that it shows:
  GET /api/runs/r-81f2/steps?loop=loop_1&round=19              the steps of 1 round, without data
  GET /api/runs/r-81f2/steps/createCI_1?round=19               1 step, with the values of its fields
  GET /api/runs/r-81f2/steps/createCI_1/requests/1?round=19    1 request, with its full bodies
```

- The size of the state depends on the number of nodes, not on the number of rounds.
- The browser asks at a fixed interval. A small signal from core can replace the interval. The signal carries no data of a run.
- A LOOP with 10,000 rounds makes approximately 70,000 reports. The browser gets the counts and loads only the round that it shows. The errors of the run record name the rounds with a failed request.
- A slow browser asks less frequently. Core does nothing for it.
- A browser that comes back sends the same requests. It needs no second path for the lost reports.
- Each core instance reads the same database, so the live view needs no route to 1 core instance.

**The life of the data:**

| Place | Life |
|---|---|
| The working file of the engine | Until the transport confirms the block |
| The memory of core | Only the counts of the runs that a browser shows |
| The browser | The steps that it loaded |
| The run log in the database | The rules of [section 10](#10-the-reports-and-the-run-log), and for a test run the [workflows-test-run spec](specs/workflows-test-run/spec.md). The debugger can open it later. |

A test run goes the same path as each other run, also to a worker. Thus it tests the network and the proxy of the real run.

## 12. The scripts

A script is JavaScript text in the workflow, with a list of its inputs. The engine gives the inputs to a sandbox. The sandbox runs the code with limits and gives the result.

```json
"script_1": {
  "type": "script",
  "inputs": { "tickets": "{#getTickets_1.rs.body.$.result}" },
  "code": "const open = tickets.filter(t => t.state === 'open'); return { open: open.length, all: tickets.length };"
}
```

Another node reads the result with `{#script_1.result.$.open}`. The list of inputs is necessary, because the engine must know which values it keeps, and it cannot read JavaScript code for that.

**A script in a field** has the same form and the same sandbox:

```json
"Phone": {
  "$oc_script": {
    "inputs": { "raw": "{#loop_1.item.$.phone}" },
    "code": "return raw.replace(/[^0-9+]/g, '');"
  }
}
```

A script can also be the full `url` of a node, the `condition` of an IF node or the `items` of a LOOP node. The rules for the value stay the same: a permitted address, `true` or `false`, and a list. The engine reads no reference and replaces no placeholder in the result of a script.

| | Script node | `$oc_script` |
|---|---|---|
| The result | For many later nodes, through the execution data | Only for this 1 field, condition or list |
| It runs | 1 time, at its place in the order | When its node fills its values, or calculates the condition or the list. In an element form of a divided list, 1 time for each element |
| In the debugger | Its own step | In the step of its node: the inputs, the code and the result |
| An error | The node is incorrect. | The field, the condition or the list is incorrect. A node reports it with its other incorrect fields. |

**The rules of the sandbox:**

- A script has no files, no network, no Java classes, no secrets and no other nodes.
- Only JSON goes in and out.
- Each call has a hard time limit and a hard memory limit. A script that uses all the memory must not stop the runs of other tenants.
- Each call starts clean. No call sees data of another call, of another run or of another tenant.
- The local time zone of a date in a script is the time zone of the workflow.
- A number that is too large for JavaScript comes in as a text.
- With QuickJS, the engine prepares the code of a script 1 time for a run. It keeps the prepared scripts of a run only up to a fixed size, and it prepares each other script again before each use.
- The text that a script throws is data. Only Edit sees it, with the masking rules.
- The lines of `console.log` are data too. They go to the data of the run log, with a size limit and with the masking rules.
- The only script language is JavaScript, because each language needs its own sandbox. A script uses the strict mode of JavaScript.
- An OpenCelium user who can change a workflow can write a script in it. No setting turns the scripts off.

**The script engine** is the sandbox that runs the code. It has 2 contracts: the check of a code, and the run, which only the script runner calls. Thus it is replaceable (decision 80):

- **QuickJS**, as WebAssembly inside the process of the engine, is the default. A self-host installation has no other program for the scripts.
- **The script service** is a separate program of the cloud mode. It gets the code, the inputs, the limits and the time zone of the workflow, and no secret. Thus the code of a tenant does not run in a process with the secrets of the tenants. In the cloud mode, no process runs a script in QuickJS. Without a script service or its answer, the script gives an error.

**The protocol of the script service is gRPC:**

- 1 proto file is the contract of the 2 sides, so the script service can use a different programming language.
- The inputs and the result are JSON text in a field of the message. The type `Struct` of Protobuf is not permitted, because it changes each number to a floating-point number.
- Each call gives the time limit and the memory limit of the script and the time zone of the workflow. The call has its own time limit.
- The connection is encrypted. The script service accepts calls only from core and from the workers.

The [workflows-scripts spec](specs/workflows-scripts/spec.md) gives the form of a script and its check at a save. The [workflows-scripts-run spec](specs/workflows-scripts-run/spec.md) gives its run.

## 13. The threads, the limits and the memory

**The threads.** A run mostly waits for other systems, and a virtual thread that waits costs almost nothing.

| Work | Thread |
|---|---|
| 1 run | 1 virtual thread that walks through the order |
| Each branch of a Parallel node | 1 virtual thread |
| The rounds of a LOOP | As many virtual threads as `concurrency`. Each one takes the next round until no round remains. |
| The request of a node, an IF node, an expression | The thread of its branch or its round |
| The evaluation of a path in a large body, the masking of a large report | A small pool of platform threads |
| A script in QuickJS, and its check at a save | A small pool of platform threads for scripts only |
| The wait for the script service | The thread of the node |

- Java does not take a virtual thread away from a calculation. Thus a calculation on a virtual thread gives the processor to the next thread, approximately each millisecond. It parks its thread for 1 nanosecond, and then it yields. A yield alone is not sufficient: when all processors are busy, the other threads continue to wait. A park alone is not sufficient: when there are more long calculations than processors, a new thread does not start.
- Work that only calculates for a long time goes to the pool of platform threads.
- The engine starts the branches, waits for all of them, and gives them 1 shared stop sign. Each branch reads the sign before it starts a node. The sign also compares the longest run time of the run with the clock. The stop procedure interrupts only a calculation, the wait before a next try and the wait for a connector, not an open request ([section 4](#4-the-flow)). Nothing wakes a thread at the end of the longest run time. Thus a wait before a next try and a wait for a connector are not longer than the time that is left for the run.

**The limits.** A limit of the load is a setting or a field of the workflow. The limits of the form of a value are fixed, for example the levels of a body (decision 69).

| Limit | Set by | Effect at the limit |
|---|---|---|
| The rounds of 1 LOOP at the same time (`concurrency`) | The OpenCelium user, in the LOOP | The next round waits. |
| The open requests of 1 connector at the same time | The OpenCelium user, in the connector | The node waits. |
| The requests of 1 connector in a period (`pace`) | The OpenCelium user, in the connector | The node waits. |
| The requests of 1 run at the same time | The installation admin | The node waits. |
| The runs of 1 process at the same time | The installation admin, for core. The same setting applies to each worker. | The run has the state `waiting`. |
| The time limit of a request | The OpenCelium user, in the connector. A node can have its own time limit. | The request fails. |
| The size of a response and the number of pages | The installation admin | The request fails. |
| The time and the memory of 1 path evaluation, of 1 calculation and of 1 script | The installation admin | The node gets an error. |
| The duration of a run | The installation admin. The OpenCelium user can set a lower one in the workflow ([workflows-settings spec](specs/workflows-settings/spec.md)). | The run fails. |
| All data that 1 run keeps | The installation admin | The run fails. |

- A node first waits for the place of the connector and then for the place of the run. In the other order, the requests to 1 slow system hold the places of the run.
- A node that waits before a next try or for a connector has no open request, so it gives its places back. After the wait, it waits for a free place again.
- The time limit of a request starts when the engine sends it, not in the queue. The report shows the time in the queue.
- When an external system refuses a request because it gets too many, each request of that connector waits ([spec of the limits of a connector](specs/connectors-limits/spec.md)).
- A changed limit applies to a new run only.
- Each process counts only its own requests. With 3 workers, a connector limit of 5 permits 15 requests.

**The memory.** 1 memory budget of the process gives memory to the 4 kinds of work that use much memory: the bodies that the engine receives, the path evaluations, the calculations and the scripts in QuickJS. Work that gets no memory waits, and the wait does not count as its time. Thus the sum stays below the memory of the process. In the monolith, the budget and the pool also protect the REST API of core. The path evaluations use half of the memory of the process or less (decision 69), and the calculations use their own part (decision 71). The scripts in QuickJS use an eighth or less, and they have their own threads (decision 81). The limit of the sum is an [open decision](#17-open-decisions).

## 14. The working file, a restart and a crash

The engine keeps its open runs in 1 SQLite file, the working file, in the data directory of its process (decision 74). The [workflows-run-restart spec](specs/workflows-run-restart/spec.md) gives the exact rules. The working file is not the run log, and it holds no ended run.

| Part of the working file | Content | Encrypted |
|---|---|---|
| The run | The run ID, the tenant ID, the number of crashes and of restarts, the used run time and the job message, which has the longest downtime | The job message |
| The steps | 1 entry for each event of a node or of a round, with the kept values | The kept values |
| The open requests | The calculated values of an open node with `retry` or `split`, without a secret. For a node with `continue`, the values of its request that later nodes read | The values |
| The reports | The masked reports that core did not confirm | Each report |

- **1 write for the end of a node and its values.** Thus the disk does not hold the end of a node without its values.
- **The end of a round.** The engine deletes the values that only the nodes of this round read. The states stay until the end of the run.
- **Encrypted.** The engine encrypts with the key of the run. The other fields are readable, and they hold no body and no secret.
- **Only for the process.** 1 process opens the working file, and a second process gets an error. Only the system user of the process can read it.
- **Speed.** 1 thread writes the steps of all runs, and it joins the steps that wait into 1 write. The engine forces the data to the disk only at the 4 moments below.
- **The end.** The engine deletes and overwrites the data of a run when the run ended and the transport confirmed its last report. Core confirms a report only after the write of its state to the database. At the start, the engine also deletes the data of a run that it cannot use.

**The 4 moments that wait for the disk:**

1. After the engine saved a job message. Thus a run also continues after a power failure in its first seconds.
2. Before the report of the start of the flow goes to core. Thus the run record never shows a start that the working file does not have.
3. Before a request that is not a `GET` goes out. Thus the engine knows each request that possibly went out, also after a power failure of the host. The same write holds the report with this request.
4. Before a block of reports goes out.

A power failure can remove only the steps after the last of these 4 moments. No other system got a request from such a step, except a `GET` request or an authentication step. The end of the last request can be missing too, and the request then counts as open.

**A restart.** The engine reads the steps in their order. It puts each kept value into the map, and it removes a value when the steps show that all its readers are done. Then the flow walks through the order again and skips each node and each round that is done. The engine gives core the state of each step again, with its time. Thus the run record gets each state that it does not have. A run continues only in the process that has its working file, and only if core permits it. In the monolith, core reads the run record itself. A worker asks core ([section 2](#2-the-job-message)). In the 2 cases, the run record must show an open run without a stop. At its start, a worker also sends core the list of its saved runs. Thus core fails a run whose saved data is lost.

**The open requests of a node after a crash or a power failure:**

| Open request | What the engine does |
|---|---|
| `GET` | It sends the request again. |
| Each other method | It handles the request as a request with a timeout. Thus `retry` and `onError` of the node decide. |

Later nodes can read the request of a node that failed and continues. Thus the engine writes these values before the request goes out, because a second calculation can give other values.

The authentication steps go out again after each restart, because the working file holds no value of them. A list with pages starts again from its first page. If its method is not `GET`, a list with 1 page or more counts as an open request.

A planned stop of the application waits for the open requests for a short time. After the start, each run with usable saved data continues.

**The crash mark.** While the engine reads or executes a run, the run has a mark in the working file. The planned stop removes all marks before it waits for the open requests. At the next start, each mark that stays adds 1 crash to its run.

**A worker that does not answer.** The supervisor of each worker sends a heartbeat to core (decision 88). Core answers with its own heartbeat, after its database has the one of the worker. After a short time without a heartbeat, or without an `online` worker process, the run record shows that the worker is not reachable. After the longest downtime, core shows the run as `failed`. The worker process counts the time from the last heartbeat that named it as `online` and whose answer came to it. It ends its runs a short time before core does, and it does not continue them later ([workers-control spec](specs/workers-control/spec.md)). After a restart, a worker asks core before it continues a run.

## 15. The global variables in a run

- The job message holds the value of each global variable that the workflow reads, at the turn of the run. A later change of a global variable changes no answer of that run (decision 69).
- Core keeps each global variable. The engine has no storage for global variables, so the design is the same with 1 worker and with many workers.
- A change of a global variable by a run travels as an event, and core writes it to the database ([architecture](architecture.md), section 6.2). The form of the change is an [open decision](#17-open-decisions).

## 16. The tenants and the secrets

- The tenant ID comes only from the job message. The engine uses it for its working file, its reports and the limits of its connectors (decision 74).
- The key of the run encrypts the secrets, the kept values, the calculated values and the reports of 1 run. The engine keeps its plaintext in memory only. The job message in the working file holds it in encrypted form until the end of the run.
- Core signs each job message with the private key of its own key pair, and the engine examines the signature with the public key of core (decision 77).
- 1 building block of the engine does all cryptography with key material (decision 73). It opens a job message, decrypts a secret for a request and encrypts the values in the working file.
- Core takes the tenant of an event from its own data on the runs whose last block it did not confirm, not from the event.
- The keys of a tenant do not leave core (decision 14).
- In the cloud mode, core limits the runs of each tenant at the same time. Thus 1 tenant cannot take each free place of the workers.
- A run uses the access levels of the owner of the workflow on its connectors and on the global variables of its nodes. For a global variable in a value of a connector, the access level of the connector owner counts (decision 70). Core examines them before the run, and a run does not start for a locked owner or for a locked sender. The engine examines the place and the address of each secret before a request (decision 64). A test run uses the access levels of its tester ([workflows-test-run spec](specs/workflows-test-run/spec.md)).

## 17. Open decisions

These decisions are open on purpose. The first feature that needs one closes it.

- **The addresses that a request can reach.** In the cloud mode, a request must not reach the network of the installation. Examples are a loopback address, a private IP address and the metadata address of a cloud. The rule must apply to each request of the engine and of a connector test, not only to a raw request node. It must examine the IP address at the moment of the HTTP connection, and the proxy URL. A self-host installation sends requests to its own network on purpose.
- **A kept value of an authentication step for more than 1 run.** Some external systems limit the number of tokens.
- **The facts of a run as values,** for example its start time and the start time of the last successful run. Their reference must start with a word that no node can have as its alias.
- **The script service of the cloud mode** (decision 80): its program, for example Node.js or GraalVM, the setting with its address, and the isolation of 2 tenants in it. These points are open too: how a worker knows its script engine in the cloud mode, how core and a worker prove their identity to the script service, and the place of its program outside the 5 modules. The build rules on an HTTP client and on key material ([6.9](architecture.md#69-build-checks)) apply to its client.
- **Dates in an expression,** with the time zone of the workflow.
- **The continuation of a failed run** from its failed node, with the same workflow.
- **A workflow that moved to a new owner:** the new owner must confirm it before its first run after the move. The form of the confirmation is open.
- **The signal of the live view** with more than 1 core instance.
- **The HTTP client of a run.** The request client makes 1 HTTP client for each request (decision 52). A LOOP with 10,000 rounds then opens 10,000 HTTP connections, and so does 1 node with 10,000 pages. A candidate is 1 HTTP client for each connector of a run, with as many HTTP connections as the limits permit. It must not use an HTTP connection again after some seconds without use. It must not keep the proxy password in plaintext (decisions 13, 52).
- **A change of a global variable by a run.** A candidate is an event with an operation, for example "add 1 to `counter`", that core applies in the database in 1 step. The decision must say if a later node of the same run reads the new value, because that changes a clause of decision 69. It must also say how core applies an operation only 1 time, and how the engine protects the value in the event.
- **The memory limit of the sum.** No decision gives the limit of the sum of the bodies, the path evaluations, the calculations and the scripts in QuickJS. The reports with the full bodies of a test run are outside the memory budget.
- **The evaluation of a simple path in a large body.** The engine reads the full body into memory as a JSON value to evaluate a path. A body of 20 MB then takes up to 249 MB for a short time. A candidate for a simple path, with only names, numbers and `[*]`, reads the text 1 time and copies only the necessary values. A path with a filter or with `..` stays with the JSONPath library. The 2 ways must give the same answer for each body and each path. A load test of a run must show if the candidate is necessary.
