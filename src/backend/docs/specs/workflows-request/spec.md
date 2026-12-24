# Workflows: the request of a node

## User story
As an OpenCelium user, I want each node of my workflow to send the correct request and to read its full response, so that my systems get the correct data.

## Context
A node sends values of other systems. Such a value can break a request, or send a credential to an incorrect address. Sections 3.3, 6.1, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
The engine executes 1 `operation` or `request` node with the values of a run. The node has 1 of 3 results:

- **Done**: the response.
- **Incorrect node**: 1 or more errors. The engine sends no request.
- **Failed request**: 1 reason, and the response if there is one. An authentication step gives no response.

**The values.** The engine fills `url`, `contentType` and each value in `request` (assumption):

| Field | Value | The request gets |
|---|---|---|
| A body value that is only 1 reference or 1 expression | Each value | The value with its JSON type |
| A text with other characters, for example `Ticket {#loop_1.item.$.id?}` | `null` | An empty text |
| A text with other characters | Each other value | Its text, as the function `text` gives it |
| A full query value or header | `null` | No such parameter or header |
| A full query value | A list | 1 parameter for each element |
| A full `url`, `contentType`, path parameter, query value or header | A text, a number, `true` or `false` | Its text, as the function `text` gives it |

Each other case is an error.

- A reference with `?` gives `null` for a missing value. Without `?`, a missing value is an error, and a `null` of the reference is an error outside a full body value.
- The engine encodes a path parameter as 1 part of the path. An empty text, `.` and `..` are errors there.
- In `url`, the engine encodes only the characters that a URL does not permit.
- A header value with a control character is an error.
- A value of the run is only data. The engine reads no reference and replaces no placeholder in it.

**The format of the body.** The workflows spec gives the format and the header `Content-Type`.

| Format | Body |
|---|---|
| JSON | The JSON value |
| Form | An object. Each field follows the rules of a query value. |
| Text | A text, a number, `true` or `false` |

Each other format is an error, for example XML. The body uses UTF-8 (assumption).

**The address.** The engine examines the address of the filled URL (connectors-test spec) before it sends a request or gets a secret.

- An `operation` node sends only to an accepted address of its connector.
- A `request` node with a secret global variable sends only to an address of that global variable.
- A value with the secret mark is permitted only in a header of a `request` node.

**The request.**

| Rule | `operation` node, from its connector | `request` node |
|---|---|---|
| Time limit of each request | `timeoutSeconds` | 30 seconds (assumption) |
| TLS certificate check | `tlsCertificateCheck` | Always (assumption) |
| Proxy | The effective proxy (proxy spec) | The global proxy, but not for a host of `no-proxy-hosts` |
| Authentication steps | The connectors-authentication spec | None |
| Paging and error conditions | Of the invoker operation that `operation` names, if it exists | None |

- The engine replaces a placeholder directly before the request. An item without a value gives an empty text.
- The engine keeps the value of a step item with a `lifetime` only for the run (assumption). For 2 nodes at the same time, it sends the authentication step 1 time.
- The engine follows no redirect.
- The setting `runs.max-response-size-mb` (execution-data spec) limits the response body, for all pages together. A larger body gives `too-large`.

**The paging.** The invokers-pagination spec gives the paging kinds, the last page and the 1 response. The node gives the start value, or else the invoker (assumption). The installation setting `runs.max-pages` limits the pages of 1 node: `10000` by default, 1 to 100000 (assumption). A change applies to a new run.

**The errors.** The engine gives all errors of an incorrect node together, 1 for each field:

```json
{ "alias": "updateTicket_1", "round": [37], "path": "/draft/nodes/updateTicket_1/request/body/CI",
  "code": "missing-value", "reason": "no-place", "message": "..." }
```

| Code | Case |
|---|---|
| `missing-value` | A missing value, with the `reason` of the execution-data spec |
| `wrong-type`, `incorrect-value` | The field does not accept the type or the value. |
| `unknown-format` | The engine cannot write this format. |
| `no-address`, `new-address` | The URL has no address, or the address is not permitted. |
| `secret-place` | A value with the secret mark is in another place. |

An error of the execution data or of an expression keeps its fields.

**The reasons of a failed request.** A failed request has the same form, with `path` for the node, `statusCode` and `step`. Its code is a reason of the connectors-authentication spec, or 1 of these:

| Code | Case |
|---|---|
| `too-many-pages` | The list has more pages than the limit. |
| `repeated-page` | A next value occurs 2 times. |
| `next-address` | The next URL has another address than the first request. |
| `above-limit` | The evaluation of the response for this node, not for a later node, goes above a limit of the execution-data spec. |

The message tells the cause and the repair. No message and no application log line holds a value of the run, a credential, a header or a body.

## Acceptance criteria

### The values

- **WRQ-01** Given a node with references, when it executes, then the external system must get their values.
  1. A body value with only 1 reference keeps its JSON type.
  2. A list in a text becomes its JSON text.
  3. A query value `null` is not in the request.
- **WRQ-02** Given a node with 2 incorrect fields, when it executes, then the result must name the 2 fields.
  1. The external system gets no request.
  2. An empty path parameter is an incorrect field.
- **WRQ-03** Given a response with the text `{token}`, when a later node sends it, then the text must stay the same.
  1. A placeholder `{token}` of the node gives the value of its item.
- **WRQ-04** Given a form as the format, when the node executes, then the external system must get a form body.
  1. JSON and text give their body.
  2. The request has the media type that counts.
  3. XML gives `unknown-format`, and no request.

### The request

- **WRQ-05** Given a URL value with a new address, when an `operation` node executes, then the engine must send no request.
  1. A `request` node with a secret global variable follows the same rule.
  2. An address of that global variable gets the secret.
- **WRQ-06** Given a connector with authentication steps, when its node executes, then the engine must send them before the request.
  1. A second node of the run uses the kept value.
  2. The status code 401 for a kept value gives 1 repeat.
- **WRQ-07** Given a global proxy, when a `request` node executes, then the request must go through that proxy.
  1. A host of `no-proxy-hosts` gets the request directly.
  2. A TLS certificate that the trust store refuses gives `tls`.

### The response

- **WRQ-08** Given an operation with paging, when its node executes, then the response must hold the elements of all pages.
  1. More pages than the limit give `too-many-pages`.
  2. A next URL with another address gives `next-address`, and no request.
- **WRQ-09** Given the status code 404, when a node executes, then the result must be a failed request with `status-code`.
  1. The result holds the response.
  2. An error condition with the status code 200 gives `error-condition`.
  3. No message or application log line holds a value.

## Out of scope
- The effect of a result on the run, and the fields `onError`, `retry` and `timeoutSeconds` of a node.
- The limits for requests at the same time, of a run and of a connector.
- The calculation of an expression (workflows-expressions-calculation spec), and scripts.
- XML, multipart and binary bodies, and a warning for them at a save.
- The check of the access levels and of the workflow limit before a run.
- The run log, a credential that a response shows, and the transport of a secret to a worker.
- A limit for the addresses of a request, for example a private IP address in the cloud mode.
- An endpoint that executes 1 node.

## Decisions that apply
Decisions 3, 7, 9, 11, 13, 20, 24, 37, 38, 39, 48, 49, 50, 52, 53, 54, 61, 62, 64, 68 and 69.

The feature closes "The limit of paging", and a part of these open decisions:

- "Credential safety of the raw request node": the check of the place and of the address at a run, and the proxy.
- "The size limit of a response body at an execution": the failed request.
- "The place of the value of a step item": the kept value in a run.

A new decision is necessary for the request of a node. It also adds the error conditions of the invoker operation to the data of a run (decision 62). The architect agent drafts it.

## Open questions
1. Must a kept value stay for more than 1 run? Some external systems limit the tokens. Assumption until the answer comes: no, until the engine has files for its data (assumption).
