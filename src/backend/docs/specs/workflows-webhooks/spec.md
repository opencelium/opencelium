# Workflows: the webhooks

## User story
As an OpenCelium user, I want another system to start my workflow and send data to it, so that a change there has an immediate effect.

## Context
A schedule finds a new ticket only at its next time, but a ticket system can report it immediately. A webhook is a trigger, and its runs use the run queue. Sections 3.4, 6.1, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply, and sections 1, 2 and 17 of the [engine document](../../execution-engine-arch.md).

## Scope
A **webhook** belongs to 1 workflow and starts its runs. A workflow can have many webhooks. A **call** is a request of another system to a webhook. The **access key** is the secret that a caller sends to 1 webhook, and the browser shows it as "Key".

```http
POST   /api/webhooks                     the make
GET    /api/webhooks                     the list
GET    /api/webhooks/{key}               the read
PATCH  /api/webhooks/{key}               the change
DELETE /api/webhooks/{key}               the delete
POST   /api/webhooks/{key}/access-key    a new access key

POST   /api/webhooks/{key}/call                 the call with link and key
POST   /api/webhooks/{key}/call/{accessKey}     the call with the link only
GET    /api/webhooks/{key}/call/{accessKey}     the same, without a body
```

The names are assumptions (assumption). The body of a make:

```json
{
  "workflow": "4d1e90",
  "name": "Ticket system",
  "enabled": true,
  "callForm": "link-and-key",
  "parameters": [
    { "in": "body", "path": "$.ticket.id", "type": "number", "required": true }
  ]
}
```

- `workflow` is the workflow key. `PATCH` does not accept it (assumption).
- `name` has the rules of a schedule name (workflows-schedules spec).
- `enabled`, `callForm` and `parameters` are optional. The defaults are `true`, `link-and-key` and an empty list.

`PATCH` changes only the fields in its body, and the last change applies. A JSON `null` is the same as a missing field (assumption). An incorrect or unknown field gets 400, and `errors` names it. A body larger than 64 KB gets 413 (assumption).

**The call form.** The browser asks how the other system can call OpenCelium:

| `callForm` | The browser shows | The access key | Methods |
|---|---|---|---|
| `link-and-key` | Link and key (recommended) | In the header `X-Webhook-Access-Key` | `POST` |
| `link-only` | Link only | The last part of the link, or the same header with `POST` | `POST`, `GET` |

For `link-only`, the browser gives the warning "Everyone who has the link can start this workflow". The [workflows-webhooks-signed spec](../workflows-webhooks-signed/spec.md) gives a third call form, `signed`, whose make gives no access key.

**The access key.** Core makes it from 32 random bytes and keeps only a hash of it, because core only compares it (decisions 21, 34).

- Each response that gives a new access key shows it 1 time, with the path of the call. No other response shows it.
- Only a request for a new access key replaces the old one, immediately.
- A change of `callForm` keeps the access key, so an accidental change needs 1 change back. After `link-only` ends, the browser recommends a new one.
- No application log line, run record or error message of OpenCelium holds an access key.

**The read form** has the fields of the make, and `key`, `callPath` without the access key, `access`, `lastRun` and `refused`. `workflow`, `access`, `lastRun` and the list are as for a schedule. `refused` has `count`, `lastAt` and `code`, and counts the calls with a correct access key that started no run. For a 404, `code` is `webhook-off` or `wrong-call-form`, and `webhook-off` if both apply. `refused` does not count a call that ends in 405, 415 or 500 (assumption). If the write of the count fails, the response to the caller stays the same (assumption). For `lastRun`, core examines only the newest 10 runs (assumption). A change of the webhook keeps `refused`.

**The call.** It needs no session JWT. Core finds the tenant of a call from its webhook key (decision 84). Core examines these points in this sequence:

| Point | Response, if not |
|---|---|
| The webhook exists and is on, and its call form and its access key are correct. | 404, the same for each cause |
| The body is not larger than its limit. | 413 with `body-too-large` |
| The expected parameters are correct. | 400 with `parameters-incorrect` |
| With the choice `skip`, no run of the workflow waits or is open. | 409 with `run-skipped` |
| The run queue has space. | 429 with `too-many-waiting` |

- Each other call gets 200 with `{"run": "r-81f2"}`, before the run gets its turn. The caller gets no result of the run. The status code is not 202, because some systems, for example Jira, count only 200 as successful.
- Core examines the access key before it reads the body. Thus an unknown caller cannot fill the memory, except through a signed call (workflows-webhooks-signed spec).
- Without a look at the webhook, a method that the endpoint list does not have for a call path gets 405, also `HEAD` (assumption).
- The setting `secondStart` of the workflow applies.
- The start has no sender, so only the lock of the owner stops the run. The run uses the last saved version of the workflow and the access levels of its owner.
- In the run record, `startedBy` is `{"kind": "webhook", "webhook": "7c20e1", "name": "Ticket system"}`.

**The start data.** The start data of the run is the query, the headers and the body of the call.

| Reference | Value |
|---|---|
| `{#webhook.query.$.host}` | A text. A name that occurs 2 times gives a list of texts (assumption). |
| `{#webhook.header.$.X-Event}` | A text. The name is not case-sensitive. |
| `{#webhook.body.$.ticket.id}` | A value of a JSON body, with its JSON type |
| `{#webhook.body}` | The full body. Without a JSON media type and correct JSON, it is a text. |

- In the query, `+` is a space. A name or a value with an incorrect percent-encoding, or that is not UTF-8, stays as it is (assumption).
- The charset of the body comes from `Content-Type`. Without a known charset, it is UTF-8 (assumption).
- A call without a body is correct. A node that reads a missing value gets the usual error (execution-data spec), also in a run that no webhook started.
- Core removes the headers `X-Webhook-Access-Key`, `Authorization` and `Proxy-Authorization`, because they hold credentials. It also removes a header whose value holds the access key of the call, for example from a proxy (assumption). A node can read the header `Cookie`.
- The start data can hold personal data, so it waits encrypted in the database of the tenant. Core deletes it at the turn of the run, or when the run ends without a turn. If core cannot read it at the turn, the run fails with `data-not-readable`.
- The installation setting `webhooks.max-body-size-mb` limits the body of a call. The default is `1`, and 1 to 10 is permitted.

**The expected parameters.** `parameters` lists the values that a call must have.

- `in` is `body` or `query`. `path` is a definite path, and for `query` it has 1 name, for example `$.count`. `type` is `text`, `number`, `boolean`, `object` or `array`. `required` has the default `false`.
- A query value is a text, so only the first 3 types are permitted for `query`. `5` agrees with `number`, and `true` agrees with `boolean`. The text must have the JSON form, so an empty text agrees with neither. The name of an expected parameter that occurs 2 times is incorrect.
- A required parameter must have a value that is not `null`. Without `required`, a missing value and `null` are correct.
- A value that is not in the list is correct. Thus a new field in the other system stops no call.
- The check changes no value. `{#webhook.query.$.count}` still gives the text `"5"`.
- The response 400 names each incorrect parameter in `errors`, for example `body.$.ticket.id`, but it holds no value.
- A webhook has 100 parameters or less. The limits of a body of the execution-data spec apply to the check, and a body above them gets 400 with `body` in `errors`. Without an expected parameter for `body`, the check does not read the body.

**The access.** A webhook has the access of its workflow, with the rules and the application log line of the workflows-schedules spec. `view` permits the read and the list, and `edit` permits each other request except a call.

**The workflow of a webhook.** The delete of a workflow deletes its webhooks. The move to a new owner (decision 60) first switches its webhooks off, with the reason and the application log line of the workflows-schedules spec.

**Accepted risks.**

- The same call 2 times starts 2 runs. `wait` puts them in sequence, and `skip` refuses the second one only until the first run ends.
- A `link-only` access key can be in the logs of other systems, in a browser history or in a message. A link preview then starts a run.
- After a change of `callForm`, an access key from old logs still operates.
- A browser that opens a link also sends its cookies for that host, for example of a login proxy, and a node can read them.
- An OpenCelium user who loses `edit` or gets a lock still knows the access key, until a new one replaces it.
- A caller can send a value that a node uses as the host of its URL. Thus the caller can select an address that OpenCelium calls.
- No limit exists for the number of calls in a period. 1 caller can fill the run queue of the tenant.
- 1,000 waiting runs with large bodies use much space in the database.
- After a move, a run that already waits starts for the new owner.
- A webhook that the deleted OpenCelium user makes or switches on directly before its delete can stay on for the new owner.
- A connection without TLS shows the access key to the network.

## Acceptance criteria

### The webhook

- **WWH-01** Given `edit` on a workflow, when an OpenCelium user makes a webhook, then the response must show its access key.
  1. The status code is 201.
  2. No read shows the access key.
  3. With only `view`, a make gets 403.
- **WWH-02** Given a webhook, when it gets a new access key, then a call with the old one must get 404.
  1. A call with the new access key gets 200.
  2. A change of `callForm` keeps the access key.
- **WWH-03** Given a webhook that is on, when its workflow gets a new owner, then a call must get 404.
  1. After an OpenCelium user with `edit` switches it on, a call gets 200.
  2. After the delete of the workflow, a read gets 404.

### The call

- **WWH-04** Given `link-and-key`, when a system sends `POST` with the access key in the header, then a run must start.
  1. The status code is 200, and `run` names the run.
  2. `startedBy` names the webhook.
  3. The access key in the link gets 404, and `refused` counts the call.
- **WWH-05** Given `link-only`, when a system opens the link with `GET`, then a run must start.
  1. `POST` gives the same result, also with the access key in the header.
  2. `HEAD` starts no run.
  3. In the cloud mode, the run belongs to the tenant of the webhook.
- **WWH-06** Given an incorrect access key, when a system calls the webhook, then the status code must be 404.
  1. `refused` does not count the call.
  2. An unknown webhook and a webhook that is off give the same response.
- **WWH-07** Given `skip` and an open run, when a system calls the webhook, then the status code must be 409.
  1. Core keeps no run record, and `refused` counts the call.
  2. A full run queue gives 429.
  3. A body above the limit gives 413.

### The data

- **WWH-08** Given a call with a query, header and body, when a node reads them, then it must get their values.
  1. A restart of core during the wait gives the same values.
  2. `{#webhook.header.$.Authorization}` gives a missing value.
  3. After the turn, core keeps no copy of the start data.
- **WWH-09** Given a required parameter, when a call does not have it, then the status code must be 400.
  1. `errors` names the parameter, and no run starts.
  2. A value with an incorrect type gives the same result.
  3. A value that is not in the list is correct.

## Out of scope
- The signed calls (workflows-webhooks-signed spec).
- Multipart, binary and compressed bodies.
- A test call, and start data from a person.
- The migration. A webhook of OpenCelium 5 gets `link-only`, and its old link continues to operate.
- The list and the history of the runs, and a message after a failed run.
- The confirmation of a moved workflow.
- The screens of the frontend.

## Decisions that apply
- Decisions 7, 11, 13, 14, 15, 16, 18, 19, 20, 21, 22, 23, 24, 33, 34 and 37.
- Decisions 40, 41, 43, 55, 56, 57, 60, 69, 70, 73, 75, 76, 78, 82, 83 and 84.

The feature closes the open decision "The start of a run by a webhook" of the engine document.

## Open questions
None.
