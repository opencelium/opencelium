# Connectors variables

## User story
As an OpenCelium user, I want to use global variables in the values of my connectors, so that I change an address or an API key in 1 place.

## Context
A team often has many connectors with the same address or the same API key. Each connector holds its own copy, so a new API key is a change of each connector. Sections 3.4, 6.3, 6.4, 6.5 and 6.7 of the architecture document apply, and sections 2 and 15 of the [engine document](../../execution-engine-arch.md).

## Scope
A value of a connector can hold the reference `{#global.<name>}`. The make and the change of the values accept it (connectors spec, connectors-edit spec):

```json
{ "values": { "url": "{#global.deskUrl}/api", "apiKey": "{#global.deskApiKey}" } }
```

**The rules of a reference.**

| Item of the invoker | Permitted value |
|---|---|
| `public` | A text with references to global variables that are not secret |
| `protected` | 1 reference to a secret global variable, without other text. The reason: each OpenCelium user with `view` can read a global variable that is not secret. |

1. The name is case-sensitive. A reference has no path: `{#global.desk.$.url}` is not permitted.
2. The value of the global variable is a text with 1 character or more, a number with 1,000 digits or less, `true` or `false`. Core puts its text into the value of the connector. In that text, core replaces no reference and no placeholder.
3. A global variable with a workflow limit is not permitted, because each workflow can use the connector.
4. The sender has `execute` on each global variable of the connector after the request. Without this rule, an OpenCelium user with `edit` can send a private value to a different host.
5. A reference in a default value of the invoker is not permitted until the sender gives the item in `values`. The error is `unconfirmed-reference`, with or without `execute`. The reason: an editor of a shared invoker chooses its default values and its hosts. That editor must not use the access of the sender.
6. A connector has 100 references or less.

A broken rule gets the status code 400, and `errors` names the item. An unknown global variable and a global variable without `execute` give the same error, and core gives no other error for that reference. A text with `{#global.` that is not a correct reference is also an error.

A reference is not a secret, so a read shows it as it is, also in a `protected` item. There it is a kept credential. Thus another OpenCelium user gives it again at a change of the values (connectors-edit spec).

**The protection of the secret.** An OpenCelium user with `execute` on a secret global variable cannot read its value. But that user can make a connector with a proxy that reads each request. Thus these rules apply to a connector with a secret global variable, and a broken rule gets 400:

1. `tlsCertificateCheck` is `true`.
2. With an own proxy (proxy spec), each accepted address has the scheme `https`.
3. Each accepted address of the connector is an address of each of its secret global variables. This also applies to the address of an authentication step.

**The use.** Core examines the rules of a reference and the protection rules again at each connector test and at the turn of each run. For this, the access level of the connector owner on the global variable counts, with the rule for the stored role `ADMIN` (workflows-run-start spec). The sender and the owner of the workflow need no access level on it, the same as for a credential of the connector.

| Case | Connector test | Run |
|---|---|---|
| A rule of a reference, or protection rule 1 or 2, is broken | 409 with `global-variable-not-usable`, after `no-test-operation` and before `values-missing` | The run fails before its first request, with the same code at the node. The node does not also get `values-missing` (assumption). |
| The address of a request is not an accepted address, or not an address of each secret global variable | 409 with `new-address` | The node gets the error `new-address` |

The message of `global-variable-not-usable` names the item and the global variable, and it is the same for each cause. For an incorrect reference, it names only the item, because no correct name exists (assumption). A connector that the owner of the workflow cannot use gives only `connector-not-usable` (workflows-run-start spec). Core reads the values at the turn, so a later change has no effect on an open run (workflows-run-start spec).

After a new value of a global variable, each connector that uses it shows `not-tested`. Core then uses no kept value of its connector session. Each change with the field `value` gives a new value, also when it equals the stored value.

**A new address.** A new value can change the address of a request, for example a new `deskUrl`. The connector owner controls the credentials, so only that owner can accept the new address:

1. The change of a global variable that is not secret can have `"acceptAddresses": true` with a `value`. Without `value`, or for a secret global variable, it gets 400.
2. Core then examines each connector of the sender that uses the global variable. Core accepts the new address of a request when all these conditions are true:
   - Its old address is an accepted address.
   - The request still has the URL and the fixed text in the host that the connector accepted. The make and an acceptance in the connector accept them for each request with an address. An acceptance by a user who is not the owner does this only with each kept credential.
   - The fixed text in the host and the port is the same with the old and the new value. The value is there the same number of times. For example, the URL `https://{#global.desk}.other.example` has the old value `desk.example.com/`. The new value `desk2.example.com` gives the host `desk2.example.com.other.example`.
   - The host and the port number have no text of another global variable.

   Core removes the old address when no other request gives it. Core accepts no other address.
3. A connector with a new address **waits** in these cases:
   - It has another owner. This applies also to a change by the tenant admin.
   - The change has no `acceptAddresses`.
   - A condition of rule 2 is not true. Thus a connector with 2 global variables in 1 host always waits (assumption). A connector also waits after a change of the host in its values without `acceptAddresses`, until its owner accepts 1 time (assumption).
   - Its new address breaks a protection rule.
   - Its owner must give a kept credential again (users-delete spec).
   - Its owner cannot use a global variable of the connector. It then waits also without a new address (assumption).
4. A connector that waits sends no request to the new address. Its owner accepts it in the connector (connectors-test spec).
5. A new value that gives no address changes no accepted address, and the connector does not wait for it (assumption).

The response to a change with a new `value` also has the field `waiting`. It names each connector that waits and that the sender can read, and counts the others:

```json
{ "waiting": { "connectors": [ { "key": "6f1c2a", "name": "Desk" } ], "hidden": 1 } }
```

**A global variable in use.** A connector uses a global variable when 1 of its values has a reference to it. The rules of the global-variables spec for a global variable in use then apply. Each new workflow limit also gets 409. A change that repeats the stored workflow limit gives no new limit, so core accepts it. The response also has the list `connectors`, with `key` and `name` of each connector that the sender can read. `hidden` counts the other workflows and the other connectors.

**Accepted risks.**

- With `view` on a connector, an OpenCelium user sees the names of its global variables, and a value in an accepted address. With `execute`, a node can read the value of each `public` item. This applies also without an access level on the global variable.
- An OpenCelium user with `edit` on a global variable can change another part of a request, for example its path. The connector then sends its credentials there, but only to an accepted address. A change of an invoker has the same risk (connectors-test spec).
- With `edit` on an invoker and on a global variable, an OpenCelium user can move a part of the host into the URL (assumption). An example is `https://{host}ample.com` with the value `desk.ex`. When the connector accepts this URL, its owner sees only the address `desk.example.com`. The new value `desk2.example.com` then gives the host `desk2.example.comample.com`, which another person can have. With `edit` on a connector in place of the invoker, the same is possible while the connector has no credential. Its owner then sees the text `ample.com` in the values.
- An invoker or a node can put a secret into a URL or a body, and the external system can log it. The rules of the connectors apply here, not the rule for a header of a `request` node.
- If the external system repeats the secret in a response, an OpenCelium user with `execute` can read it (decisions 62, 64).
- The global proxy can read a secret that goes to an address with `http` (decision 52).

## Acceptance criteria

### The reference

- **CGV-01** Given a connector with a reference, when a connector test runs, then the request must hold the value.
  1. The text around the reference stays.
  2. The read shows the reference and not the value.
  3. A run sends the same value.
- **CGV-02** Given a broken rule of a reference, when a make has it, then the status code must be 400.
  1. `errors` names the item, and core keeps nothing.
  2. An unknown global variable and one without `execute` give the same error.
  3. This also applies to a change.
  4. A default value with a reference is also a broken rule.

### The secret

- **CGV-03** Given a secret global variable in a `protected` item, when a test runs, then the request must hold the secret.
  1. No response, run record or application log line holds the secret.
  2. A new secret applies to the next test of each connector.
- **CGV-04** Given a secret global variable, when its connector turns off the TLS certificate check, then core must refuse it.
  1. The status code is 400.
  2. An own proxy with an `http` address also gives 400.
  3. An accepted address that the secret does not have also gives 400.

### The access

- **CGV-05** Given `execute` on only the connector, when an OpenCelium user tests it, then the status code must be 200.
  1. When the connector owner loses `execute` on the global variable, the test gets 409.
  2. A run then fails before its first request.

### A new value

- **CGV-06** Given a global variable with a new host, when a connector test runs, then core must send no request.
  1. The error code is `new-address`. A node of a run gets the same error.
  2. After its owner accepts the address, the test sends the request.
- **CGV-07** Given 2 connectors of the sender, when a change has `acceptAddresses`, then the 2 connectors must accept the new address.
  1. A connector of another owner waits.
  2. `waiting` names or counts each connector that waits.
  3. A host that the invoker or another global variable changed is not accepted.
- **CGV-08** Given a new value, when an OpenCelium user reads the connector, then its test result must be `not-tested`.
  1. The next run has the new value.
  2. An open run keeps the old value.

### A global variable in use

- **CGV-09** Given a global variable in a connector, when its owner deletes it, then the status code must be 409.
  1. A change of `name`, a change of `secret` and a new workflow limit also get 409.
  2. The response names or counts each connector.

## Out of scope
- A change of a global variable by a run, and a value that more than 1 run shares.
- A reference with a path, and a reference in an invoker, in a proxy field or in another field of a connector.
- A reference to a node or to the start data in a value of a connector.
- A message to the owner of a connector that waits.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 13, 23, 33, 36, 38, 40, 41, 44, 45, 46, 48, 49 and 50. Decisions 52, 53, 54, 60, 62, 63, 64, 65, 67, 68, 69, 70, 73 and 76.

## Open questions
- Must the access of a locked connector owner count at a use? A run can use the connector of a locked owner (connectors-access spec). In a run and in a connector test, the access of that owner counts (assumption).
- Must the new owner confirm the references after the delete of the connector owner (users-delete spec)? The access of the new owner counts immediately (assumption). Thus a reference that the deleted owner lost can work again.
