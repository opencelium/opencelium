# Workflows: the request of a node

## User story
As an OpenCelium user, I want each node of my workflow to send the correct request and to read its full response, so that my systems get the correct data.

## Context
A value of another system can break a request, or send a credential to an incorrect address. Sections 3.3, 6.1, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply, and 3, 5, 9, 13 and 17 of the [engine document](../../execution-engine-arch.md).

## Scope
The engine executes 1 `operation` or `request` node. It has 1 of 4 results:

- **Done**: the response.
- **Incorrect node**: 1 or more errors. The engine sends no request.
- **Failed request**: 1 reason, and the full response if it came. An authentication step gives no response. The workflows-run-errors spec gives 1 more exception, for a proxy.
- **Divided list**: the numbers of the requests of a node with `split`, and the error of each failed request (workflows-run-split spec).

A node with `retry` can repeat a failed request before it gets this result (workflows-run-retry spec). A node with `split` sends a list in more than 1 request, and each request has its own response (workflows-run-split spec).

**The preparation.** Before the first request of the run, the engine examines each field without a reference or expression. Its error has no `round`. `secret-place` always comes from the preparation.

**The values.** The engine fills `url`, `contentType` and each value in `request` (assumption):

| Field | Value | The request gets |
|---|---|---|
| A body value that is only 1 reference or 1 expression | Each value | The value with its JSON type |
| A text with other characters, for example `Ticket {#loop_1.item.$.id?}` | `null` | An empty text |
| A text with other characters | Each other value | Its text, as the function `text` gives it |
| A full query value or header | `null` | No such parameter or header |
| A full query value | A list | 1 parameter for each element, but none for `null` (assumption) |
| A full `url`, `contentType`, path parameter, query value or header | A text, a number, `true` or `false` | Its `text` form |

Each other case is an error.

At the `list` of a node with `split`, an array with 1 entry is an element form. The engine fills it for each element of the source list, by these rules (workflows-run-split spec).

- With `?`, a missing value gives `null`. Without `?`, it is an error, and a `null` of the reference is an error outside a full body value.
- The engine encodes a path parameter as 1 part of the path. An empty text, `.` and `..` are errors there.
- In `url`, the engine encodes only the characters that a URL does not permit, and a `#` in the value of a placeholder or of a reference (assumption). Without this rule, the value `7#a` cuts off the rest of the URL. A username or a password in it is an error (assumption), because a URL is no safe place for a credential.
- A header value with a control character or one outside ISO-8859-1 is an error (assumption).
- A number has no exponent in its `text` form: `1e3` gives `1000`. More than 1,000 digits are an error (assumption). In a text with other characters, the code is `above-limit`, as in a calculation.
- The parameters, the headers and a form body give 10,485,760 characters or less together (assumption). In a run, the limit of a request of a connector has the same number. The encoded path and query of `url` have this limit alone (assumption). The field that goes above a limit is incorrect, and the engine examines no field after it. Thus a small node cannot fill the memory with a value that it repeats.
- The engine reads no reference and replaces no placeholder in a value of the run or of an item.
- A backslash before a placeholder of an existing item gives the text of the placeholder: `\{token}` gives `{token}` (assumption). In `url`, a `:name` in this text is a path parameter, and `\:` gives the character `:`. In the other fields than `url`, each other backslash stays. The filled request for the later nodes has the text without the backslash, and a placeholder stays its text there (assumption). It has no start value of the invoker (assumption).

**The format of the body.** The workflows spec gives the format and the header `Content-Type`, here from the filled values.

| Format | Body |
|---|---|
| JSON | The JSON value |
| Form | An object. Each field follows the rules of a query value. |
| Text | A text, a number, `true` or `false` |

Each other format is an error. The body uses UTF-8 (assumption).

**The address.** The engine examines the address of the filled URL (connectors-test spec) before it sends a request or gets a secret.

- An `operation` node sends only to an accepted address of its connector. Each authentication step that the node needs follows the same rule. Its error has the field `connector` (assumption).
- A `request` node with a secret global variable sends only to an address of that global variable.
- A value with the secret mark is permitted only in a header of a `request` node, also in a text or from an expression.
- After an authentication step, an address that is not permitted gives a failed request (assumption).

**The request.**

| Rule | `operation` node, from its connector | `request` node |
|---|---|---|
| Time limit of each request, if the node has no `timeoutSeconds` (workflows-run-retry spec) | `timeoutSeconds` | 30 seconds |
| Limits of the requests | `limits` (connectors-limits spec) | None |
| TLS certificate check | `tlsCertificateCheck` | Always |
| Proxy | The effective proxy (proxy spec) | The global proxy, but not for a host of `no-proxy-hosts` |
| Authentication steps | The connectors-authentication spec | None |
| Paging and error conditions | Of the invoker operation that `operation` names, if it exists. A node with `split` has no paging (`split-with-paging`, workflows-run-split spec). | None |

- The engine replaces a placeholder, and fills a header with a secret, directly before the request. The errors of such a field come then. An authentication step that the engine cannot make is an error of the field `connector`: `incorrect-value`, or `no-address` when a value moves its address. After the first request, an error gives a failed request, and only the first error counts (assumption). An item without a value gives an empty text.
- The engine keeps the value of a step item with a `lifetime` only for the run. 2 nodes at the same time send the authentication step 1 time. All kept values of 1 connector in a run have 10,485,760 characters or less together (assumption). The engine uses a value above this limit, but it does not keep it.
- A request can wait for its connector after its authentication steps. The connectors-limits spec gives the values that it then uses.
- The engine follows no redirect.
- The methods `CONNECT` and `TRACE` are errors (assumption). `CONNECT` opens a tunnel, and an answer to `TRACE` can repeat the credentials of the proxy.
- A header that the HTTP client writes itself, for example `Host`, has no effect. A secret global variable there gives no error, also in an `operation` node, because the engine does not get its value (assumption).
- The setting `runs.max-response-size-mb` (execution-data spec) limits the response body, for all pages together. For a node with `split`, it limits each response. A larger body gives `too-large`, but `status-code` comes first, as in a connector test: it tells more about the cause. An authentication step has the limit 10 MB (assumption).

**The paging.** The invokers-pagination spec gives the paging kinds, the last page and the 1 response. An empty body gives the last page. The node gives the start value, or else the invoker (assumption). The installation setting `runs.max-pages` limits the pages of 1 node: `10000` by default, 1 to 100000.

- The start value of `offset` and `page` is a whole number of 0 or more, with 15 digits or less (assumption). A text of 1 to 15 digits is permitted too. `null` is no start value.
- Each other start value is an error of its field, also when it comes from the invoker (assumption).
- Each request has the value of the target with digits only: `1.0` gives `1`, and `"007"` gives `"7"`. The value has the JSON type of the start value (assumption).
- The engine adds the body and each parent field of the target that the node does not have, or that is `null` (assumption). Another value there that is not an object gives `wrong-type` at that place.
- A target in the query of `url` gives `incorrect-value` for `url` (assumption). The external system can read that value for each page, and the list then repeats its elements.
- A cursor goes into its target as a full value of that place. A JSON body keeps its JSON type. A cursor that the target does not accept gives a failed request (assumption).
- Without a start value, the first request of `cursor` stays as the node gives it (assumption).
- A next URL gets the encoding of `url`, and the engine removes its fragment. A next URL without an address, with a username or a password, or that is not a text gives `next-address` (assumption).
- The JSON text of a cursor, and the encoded path and query of a next URL, have 65,536 characters or less (assumption). A larger value gives a failed request with `incorrect-value`. Without this limit, small responses can fill the memory or cause very large requests.
- The engine reads the `Link` headers as RFC 8288 tells. An incorrect part of them is no link, and a link with the parameter `anchor` has no effect, because it belongs to another resource (assumption).
- The start value of `cursor` and the URL of the first request count as next values for `repeated-page` (assumption). Paging compares the next URLs after it resolves them.
- A `total` that is not a whole number of 0 or more has no effect (assumption). A text gives a number only when it has digits and no other character. Some external systems give `-1` for an unknown number, and the list must not lose its elements.
- As an exception to the invokers-pagination spec, the 1 response has the header `Content-Type` of the first page (assumption). Its body comes from that page, and the last page can have no body and no such header.
- A list without an array element gives the body of its page without a change (assumption).
- A page that fails gives its own response. `too-many-pages` gives the response of the last page that the engine read (assumption).

**The errors.** The engine gives all other errors of an incorrect node together, 1 for each field, 100 or less (assumption):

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

An error of 1 element of an element form also has `element` (workflows-run-split spec). An error of the execution data or of an expression keeps its fields. The `path` of an error in an expression ends with `/$oc_expr`, as at a save, because `position` counts in that text (assumption). A list of parameters is 1 field, so only its first incorrect element gives an error. An expression there has its index in the `path`. The names in a form body that is only 1 reference or 1 expression are values of the run, so an error there has the `path` of the body (assumption).

**The reasons of a failed request.** A failed request has the same form, with `path` for the node, `statusCode` and `step`. For a node with `split`, it also has `request`, and `element` if 1 element is the cause (workflows-run-split spec). Its code is a reason of the connectors-authentication spec, a code above, or 1 of these:

| Code | Case |
|---|---|
| `request-lost` | The process of the engine ended during the request, and the external system possibly did the work (workflows-run-restart spec). |
| `too-many-pages` | The list has more pages than the limit. |
| `repeated-page` | A next value occurs 2 times. |
| `next-address` | The next URL has another address than the first request. |
| `above-limit` | The read of the response for this node goes above a limit of the execution-data spec. |
| `element-too-large` | 1 element of a divided list goes above `maxBytes` (workflows-run-split spec). |

The message tells the cause and the repair. For a refusal, it tells that the external system gets too many requests (connectors-limits spec). No message or application log line holds a value of the run, a credential, a header or a body.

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
  3. XML gives `unknown-format` before the first request of the run.

### The request

- **WRQ-05** Given a URL value with a new address, when an `operation` node executes, then the engine must send no request.
  1. A `request` node with a secret global variable follows the same rule.
  2. An address of that global variable gets the secret, also from `concat('Bearer ', {#global.token})`.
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
- The effect of a failed request on the run, `onError` and `{#x.failed}` (workflows-run-errors spec).
- `{#x.error.code}`, and the repeat of a failed request (workflows-run-retry spec).
- The preparation of the full workflow, and the list of readers.
- The wait for a free place, the wait for a connector (connectors-limits spec), the stop between pages, and progress reports.
- The calculation of an expression (workflows-expressions-calculation spec), and scripts.
- XML, multipart and binary bodies.
- The job message and the checks before it, the run log, and a credential in a response.
- A kept value for more than 1 run, and the addresses that a request can reach (engine document, section 17).

## Decisions that apply
Decisions 3, 9, 13, 20, 24, 37, 38, 39, 48, 49, 50, 52, 53, 61, 62, 64, 68, 69, 71, 72 and 73.

Decision 76 closes "The limit of paging", and a part of these open decisions:

- "Credential safety of the raw request node": the 2 checks at a run, the proxy and the limits.
- "The size limit of a response body at an execution": the failed request.

## Open questions
1. What does a page with an XML or text body give? Until the answer comes: a failed request with `unknown-format` (assumption).
2. Must a save refuse a username or a password in `url` also with a reference or a placeholder? Until the answer comes: a save accepts it, and the engine gives `incorrect-value` (assumption).
