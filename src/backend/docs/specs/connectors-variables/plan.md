# Connectors variables: the plan

## Approach
The connector document keeps a reference as text, and 1 building block of the connector feature puts the value into it. It also examines the rules of the reference and the protection rules, at a make, at a change and at each use. It gives a filled connector, so the Request Builder, the job message and the engine know only values. The connector feature uses the variables feature, and the variables feature declares 2 contracts for the opposite direction (decisions 36, 65). A new value writes no connector document. The connector compares the IDs of the values that its test result and its connector session used. Only `acceptAddresses` writes into connectors, and only into those of the sender.

## Modules and packages
The fill is in `core`, because only `core` has a database and the secret storage. The reader of the reference is in `execution` (decision 5 of this plan). Core fills the values at the turn of the run, so the engine gets the same job message in the 2 deployment shapes.

| Part | Responsibility | Uses |
|---|---|---|
| `core.connector.variables` (new) | Fills the values, and examines the rules of a reference and the protection rules | `connector.values`, `variables::connectors` |
| `core.connector.store` | The names and the value IDs in the connector document, and the 2 contracts of the variables feature | `connector.variables` |
| `core.connector.test`, `core.connector.runs` | Ask for the filled connector of a test and of a run | `connector.variables` |
| `core.variables.connectors` (new) | The published operations for the connector feature | `variables.store` |
| `core.variables.use` | The 2 contracts for the connector feature | No part |
| `core.invoker.items` | 1 more operation of `invoker::connectors` | No part |

The published operations use a service of `variables.store` that asks no contract. Without this rule, the beans of the 2 features make a cycle.

## Decisions

1. **The name of the types for the connector feature.** The build gives each published name to 1 feature. Options: (a) a new name, `variables::connectors`, for the published operations and the 2 contracts. (b) the build also opens `variables::workflows` and `variables::in-use` to the connector feature. Recommended: (a). The operations give values and secret references without the access level of the sender. The workflow feature must not get them.
   Held by: build: the feature boundaries, with `variables::connectors` for `core.connector` only.
2. **The addresses of a secret at a request.** The engine examines the address of each request (CGV-06), and it has only the job message. Options: (a) a connector test and a run get only the accepted addresses that each secret global variable of the connector also has. (b) the job message gets the addresses of each secret, and the engine and the connector test compare 2 lists. Recommended: (a). The comparison of decision 50 is then sufficient, and the job message gets no new field and no new format number (decision 78). The price: `new-address` does not name the cause, so its description names both.
   Held by: test CGV-06, for a connector test and for a run.
3. **The mark of a new value (CGV-08).** Options: (a) a value ID, a random ID in the global variable. Each write of a `value` gives a new one. The test result and the connector session keep the value IDs that they used, and each read compares them. (b) the revision number of the global variable, with the same comparison. (c) a write into each connector that uses the global variable. Recommended: (a). It is the pattern of the revision number of an invoker (decisions 49, 54). It also applies to a new value during a connector test. Option (b) needs no new field, but a new description then also resets each connector. With (c), a crash between 2 writes leaves an incorrect result.
   Held by: test CGV-08, and the test "A new value during a connector test".
4. **The order of the writes of `acceptAddresses`.** Core uses no transaction (decision 65), so a failure can come between 2 connectors. Options: (a) the global variable first, and then 1 conditional update for each connector. (b) the connectors first, and then the global variable. Recommended: (a). After a failure, the connectors without an update wait. With (b), a connector accepts an address that no value gives. The conditional update has 4 conditions: the connector key, the sender as the owner, the revision number of the examination, and no move mark. Without a match, core examines the connector 1 more time, and then the connector waits. Before each update, core asks for the stored sender again (decision 67).
   Held by: test CGV-07, and the test "A failure between 2 connectors".
5. **The place of the reader of a reference in a value.** Options: (a) a second operation of the reader in `execution.reference`. (b) a reader of its own in `core.connector`. Recommended: (a). 1 building block then knows the form `{#global.<name>}`, for a node and for a connector. The reader for a node refuses each other text with `{#`, but a value of a connector can have such a text.
   Held by: review: a second reader is cheap to remove. CGV-02 tests the form.

## Interfaces and contracts

**The endpoints.** No new endpoint. The closed specs give each permission:

| Method and path | What it gets |
|---|---|
| `POST /api/connectors`, `PATCH /api/connectors/{key}/values` | References in `values`. `errors` has the form of the value rules. |
| `POST /api/connectors/{key}/test` | 409 with `global-variable-not-usable` |
| `PATCH /api/global-variables/{key}` | The body field `acceptAddresses`, the response field `waiting`, and `connectors` in the 409 response |
| `DELETE /api/global-variables/{key}` | `connectors` in the 409 response |

The OpenAPI text of `acceptAddresses` says that it accepts less than the same field of a connector.

**The published types, by responsibility:**

- `variables::connectors`:
  - The read for the sender of a make or a change (CGV-02). For each name, it gives 1 of 3 answers: not usable, a text, or a secret reference with its addresses. The first answer has no reason. A usable answer has its value ID.
  - The read for the connector owner at a use, with the same answers (CGV-05). It uses the stored roles of that owner, as the check of a run does.
  - The value IDs of names, without an access level. Only the read and the list of the connectors use it, and no response shows a value ID.
  - The contract for "in use": the connectors with a name that the sender can read, and the number of the others.
  - The contract for a new value: it gets the old text, the new text and `acceptAddresses`. It accepts the addresses, and it gives the connectors that wait.
- `invoker::connectors`: the items and the request URLs of an invoker without an access level, for the second contract. No response shows a request URL.
- `connector::runs`: 1 more result, `global-variable-not-usable` with the item and the name.

**The fill.**

- 1 query gets all global variables of a connector, or of all connectors of a run. The address check and the request use this 1 copy.
- A reference comes only from the connector document, never from the secret storage. Core reads no reference and no placeholder in a filled value.
- A number, `true` and `false` get the text that a reference in a text of a node gives.
- For a secret global variable, the item gets its secret reference.
- The global variables and the filled values count in the limit of the data of a run (workflows-run-start spec).

**The collections.**

- `connectors` gets the field `globalVariables` with the names, and an index on the tenant and this field. Each write of the values also writes this field, as in decision 65. The stored test result and the stored connector session get the value IDs.
- `global_variables` gets the field `valueId`. A document without this field gives an empty value ID, so no conversion is necessary.

**The accepted addresses.** The update of `acceptAddresses` writes the accepted addresses and adds 1 to the revision number (decision 40). It leaves the test result and the connector session, because their value IDs are old.

**The settings and the bootstrap properties.** None. The limit of 100 references is a fixed value of the code (decision 13). No new dependency.

## Test strategy

| Criteria | Kind of test |
|---|---|
| CGV-01, CGV-03 | Unit tests for the reader and the fill. Full application for a connector test and a run |
| CGV-02, CGV-04 | Unit tests with a table of the broken rules. 1 full-application test for each endpoint |
| CGV-05 | Full application, with the connector owner, a tester, and another owner of the global variable |
| CGV-06, CGV-07 | Full application, with connectors of 2 owners and a changed invoker |
| CGV-08 | Full application, with recorded job messages, so that a run stays open |
| CGV-09 | Full application, with connectors and workflows of 2 owners |

More tests:

- **A new value during a connector test:** the external system holds its response until the change is complete. The next test uses no kept value.
- **A failure between 2 connectors:** the database refuses the second update. The second connector waits, and its next test sends no request.
- **A change between the examination and the update:** a new revision number, a new owner, a move mark, a lock of the sender.
- **A value that looks like a reference:** a value with `{#global.other}` or `{url}` goes out as it is. The same applies to a secret of the connector.
- **The invoker changes the access of an item:** a secret global variable in an item that is `public` gives 409. No address, response or job message shows the secret.
- **The secret in no text:** no log line at TRACE, response or run record has the secret, also after a failed test.
- **The stored role `ADMIN`:** its owner uses each global variable. After the role ends, the test gets 409.

The tests use the fakes of `testsupport` and the test proxy of `execution`.

## Risks

| Risk | How the plan handles it |
|---|---|
| A save of a connector comes at the same time as a delete of its global variable. | The design accepts it, as decision 65 does. The next use gets `global-variable-not-usable`. |
| 2 global variables of 1 address change at the same time. | The old address of the later examination is not an accepted address, so the connector waits. |
| A crash or an error stops the change after the write of the global variable. | Each connector without its update waits. A second change with the same value accepts nothing, so the owner accepts the address in the connector. |
| A new secret replaces the old one between the check and the request of a connector test. | The test ends with an error, and the next test uses the new secret. A run gets `data-not-readable`. |
| A node and a connector of 1 run read the same global variable at different moments of the turn. | The design accepts this, because the 2 reads are in the same turn. |
| 100 references to 1 large value make a large request. | The size limits of a connector test and of a run count the filled values. |
| A change of a global variable examines many connectors of the tenant. | Core reads 1 connector at a time and holds only its result. |
| `waiting` shows a connector that the sender cannot read. | The contract asks the access control, and it only counts such a connector (CGV-07, CGV-09). |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Architecture section 3.4: the rows of the connector storage, the global variables and the invoker storage have the new operations, contracts and fields. Section 3.3: the reader of a reference has its second operation.
- Decisions 44, 49, 50, 54, 64 and 65 agree with this plan.
- These sentences of the closed specs agree with spec.md:

| Spec | Sentences |
|---|---|
| connectors | The content of the document, value rules 2 and 5, read rule 3, CON-02.1, CON-07.1 |
| connectors-edit | Value rule 4, the kept credential, COE-08.1 |
| connectors-access | The credentials, COA-03.1 |
| connectors-test | The 409 codes, the accepted addresses, the reset, a change during a test |
| connectors-authentication | Rule 5 of the connector session |
| global-variables | The use, the change, "in use" with its response, "Out of scope" |
| workflows-run-start | The row and the message of `global-variable-not-usable`, the risk of a run record |
| workflows-run | "Out of scope" |
