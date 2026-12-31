# Connectors authentication

## User story
As an OpenCelium user, I want core to get the tokens of my connector through the authentication steps of its invoker, so that my connector can call an external system that gives tokens.

## Context
The invokers-authentication spec describes the authentication steps of an invoker, but core runs none there. An OpenCelium user must also see which authentication step fails and how to repair it. Sections 3.3, 3.4, 6.4, 6.5 and 6.7 of the architecture document apply.

## Scope
Each rule of this feature applies to each request that core sends for a connector. In this feature, the connector test (connectors-test spec) is the only request.

**The values of the private items.**

1. Core makes the value of a computed item before each request. A placeholder of an item without a value gives an empty text. `encode` applies last.
2. A step item gets the value that the path of its step reference finds in the response of its authentication step. A number, `true` and `false` give their JSON text.
3. The values of the step items of 1 test, also the kept values, have 1,048,576 characters or less together (assumption). Above this limit, the authentication step fails with `no-value`. If the kept values alone are above this limit, core does not use them.

**The authentication steps.**

1. Core sends only the authentication steps whose step items the request uses, also through a computed item. The step references give the order (invokers-authentication spec).
2. An authentication step follows each rule of the test request (connectors-test spec) and uses the effective proxy (proxy spec). Thus `timeoutSeconds` limits each request.
3. Before the first request, core examines the address of each request that the test can send. When 1 address is not an accepted address, core sends no request (connectors-test spec). A `protected` value or a step value can change the address of a later request. Core then does not send that request, and the test gives `no-address`.

**The connector session.** The connector session holds the kept values of 1 connector:

1. Core keeps the value of a step item with `lifetime` in the secret storage of the tenant (decision 33). The lifetime starts at the full response of the authentication step.
2. Core keeps no value of a computed item or of a step item without `lifetime`.
3. A request uses a kept value and sends no authentication step for it. Each OpenCelium user with `execute` uses the same connector session.
4. When 2 requests of 1 connector need the same kept value at the same time, 1 core instance sends its authentication step 1 time. The second request waits for a maximum of `timeoutSeconds`. Then it sends the authentication step itself. 2 core instances can each send it.
5. A kept value ends at the end of its lifetime. Core removes the connector session after each change that resets the test result (connectors-test spec), and at the delete of the connector. After a new value of a global variable that the connector uses, no request uses a kept value of the old connector session. When core keeps no result of a test, core also keeps no value of that test. Core also keeps no value of a test with the reason `incorrect-value`. After a test with the reason `incorrect-value`, core also removes the connector session that the test used.
6. A connector session is not a change of the connector, so it keeps the revision number. A kept value is not a kept credential (connectors-edit spec).
7. The read also gives the field `session`. Its `status` is `active` or `none`. Its `expiresAt` is the first end of a lifetime in ISO 8601 and UTC, or `null`.

**The status code 401.** A request that uses a kept value can get the status code 401. Then core removes the connector session, sends the authentication steps again and repeats the request 1 time. This applies to the test request and to each authentication step, 1 time for each test.

**The test result.** The result of the connectors-test spec has 2 more fields:

| Field | Value |
|---|---|
| `step` | The step ID of the authentication step that failed, or `null` |
| `message` | The fixed message of the reason, or `null` |

The response to a test also has the list `steps`, with 1 entry for each request in its order:

| Field | Value |
|---|---|
| `kind` | `step` for an authentication step, `test` for the test request |
| `id` | The step ID, or the ID of the test operation |
| `name` | The name, or `null` |
| `outcome` | `ok`, `kept` for a kept value without a request, or `failed` |
| `statusCode` | The status code, or `null` |
| `durationMs` | The time until the full response in milliseconds, or `null` |
| `reason` and `message` | The reason and its message of `failed`, or `null` |

The list also has a request that core does not send because of `incorrect-value`. Its `outcome` is `failed`.

**A failed authentication step.** The reasons of the connectors-test spec apply, with 1 more reason. `no-value` occurs when the path of a step reference finds no text, number, `true` or `false`, or when the values are above the limit. In an authentication step, these reasons give the status `auth-failed`:

- `status-code` with the status code 401 or 403.
- `error-condition`.
- `no-value`.

Each other reason gives `down`. The test then sends no other request.

**The messages.** Each reason has 1 fixed message in English. The message tells the OpenCelium user what to examine. It can name only these parts:

- The name of the request, or its step ID.
- The status code and `timeoutSeconds`. In a run, a node can have its own `timeoutSeconds` (workflows-run-retry spec).
- The number of tries, only in a run (workflows-run-retry spec).
- The cause of a refusal, only in a run: the external system gets too many requests (connectors-limits spec).
- The host of the request.
- The path of a step reference or of an error condition.
- The names of the items that the request uses.

A message names a maximum of 5 items and 5 paths. Then it gives the number of the other items or paths, for example "and 2 more". A message has a maximum of 2000 characters. Core cuts a longer message at the end and adds "...".

2 examples:

| Reason | Message |
|---|---|
| `status-code` | The request "Get token" got the status code 401. Examine the values of client_id and client_secret. |
| `incorrect-value` | The request "Get the status" was not sent, because a value has a character that a header cannot have, or is above a limit. Examine the values of url, and the values that the authentication steps give at body.$.access_token. |

An OpenCelium user without an access level on the invoker also gets these parts and the ID of the test operation. No message, no test response and no application log line holds a value of a `protected` or `private` item, a header or a body.

## Acceptance criteria

### The values

- **CAU-01** Given a computed item with `encode`, when a connector test runs, then the test request must hold the Base64 value.
  1. An item without a value gives an empty text.
  2. No response or application log line holds the value.
- **CAU-02** Given a step item, when a connector test runs, then core must send its authentication step before the test request.
  1. Core sends no authentication step that the test request does not need.
  2. The step references give the order.
  3. An authentication step without an accepted address gives 409.

### The connector session

- **CAU-03** Given a kept value, when a connector test runs, then core must send no authentication step for it.
  1. Its entry in `steps` shows `kept`.
  2. The read shows `session` as `active` with `expiresAt`.
  3. Another OpenCelium user with `execute` also uses it.
  4. Without `lifetime`, core keeps no value.
- **CAU-04** Given a kept value, when the values of the connector change, then the read must show the `session` status `none`.
  1. Each other change that resets the test result also counts.
  2. A delete removes the connector session from the secret storage.
- **CAU-05** Given 2 parallel connector tests, when they need 1 kept value, then core must send its authentication step 1 time.
- **CAU-06** Given a kept value, when the test request gets the status code 401, then core must repeat it 1 time.
  1. Core sends the authentication steps again before the repeat.
  2. A second 401 gives `auth-failed`.
  3. The status code 403 gives no repeat.

### The errors

- **CAU-07** Given an authentication step with the status code 401, when a connector test runs, then the result must be `auth-failed`.
  1. `step` gives the step ID.
  2. `error-condition` and `no-value` also give `auth-failed`.
  3. A connection error, `incorrect-value` and another status code give `down`.
- **CAU-08** Given a failed request, when a connector test ends, then `message` must give the fixed message of its reason.
  1. The message names the request and its items.
  2. No message, response or application log line holds a value, a header or a body.
- **CAU-09** Given a connector test with authentication steps, when the test ends, then `steps` must list each request in its order.
  1. A repeat after 401 adds its requests to the list.
  2. The read shows `step`, `reason` and `message`, but not `steps`.

## Out of scope
- The connector session in the execution of a workflow, and the way a worker gets or renews it (workflow specs).
- A message to the frontend during a test, for example through the WebSocket gateway.
- A repeat after an error other than the status code 401. In a run, a node with `retry` has this repeat (workflows-run-retry spec).
- A renewal of a kept value before the end of its lifetime.
- An end of a connector session by an OpenCelium user.
- An OAuth2 refresh token that changes at each refresh (invokers-authentication spec, open question 1).
- The screens of the frontend.

## Decisions that apply
Decisions 3, 7, 9, 13, 14, 15, 16, 19, 20, 22, 23, 24, 25, 30, 33, 36, 37, 38, 39, 40, 41 and 43.

The feature closes the open decision on the place of the value of a step item, for a request of core. A new decision is necessary for the connector session. The architect agent drafts it. The way a worker gets a kept value stays open. It also depends on 2 open decisions: the encryption of a connection that carries a secret, and the addresses of a request of a connector.

## Open questions
1. What must core do with a `lifetime` reference that gives no whole number from 1 to 2147483647? Assumption until the answer comes: core uses the value for this request and does not keep it (assumption).
2. Must a change of the global proxy end the connector session of each connector with `inherit`? Assumption until the answer comes: no, the same as for the test result (proxy spec, open question 1) (assumption).
