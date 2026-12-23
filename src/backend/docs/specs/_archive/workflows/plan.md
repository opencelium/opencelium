# Workflows: the plan

## Approach
The new core feature `core.workflow` keeps each workflow as 1 tenant document and gives the 7 endpoints of the spec. Each save has the same steps: 1 strict JSON reader, the rules of the check, and 1 conditional write. A `PATCH` first applies its operations to the stored workflow in memory, and then takes the same steps as a `PUT`. The check endpoint uses the same rules without a write. The read uses only the rules that can give a warning. No part of the feature reads an invoker (decision 62). `common` gets the workflow model, and `execution` gets the reader of a reference (decision 61). The worker gets no endpoint and no check, so the 2 deployment shapes have the same behaviour.

## Modules and packages

| Package | Content |
|---|---|
| `common.workflow` | The workflow model of decision 61. A value of a node is a plain JSON value, without a type of a JSON library. |
| `execution.reference` | The reader of a reference and of a text with references. The rule for the reader: which nodes and rounds it can read, from the order (error 3). |
| `core.workflow.shared` | The strict JSON reader and writer, the error responses and the read form. |
| `core.workflow.rules` | The rules of the errors and the warnings, with their codes (decision 1). The comparison with the stored nodes. |
| `core.workflow.store` | The document with its stored form (decision 3), its index, the make, the read, the list, the delete and the move to a new owner. |
| `core.workflow.edit` | `PUT` and `PATCH`, the order of their checks, and the JSON Patch (decision 4). |
| `core.workflow.check` | The check endpoint. |
| `core.connector.nodes` | The published operation of the connector feature (decision 62). |
| `core.share.move` | The steps of a move to a new owner, with the name `share::move` (decision 6). |

`execution.reference` is not in `common`, because it uses the path dialect of `execution.path`. The other packages are in `core`, because only core has a REST API and MongoDB. In `core.workflow`, `edit` and `check` use `store`, `store` uses `rules`, and each of them uses `shared`.

The feature declaration names `auth`, `authz`, `config`, `share::move`, `tenant`, `tenant::json`, `connector::workflows`, `user::owned-resources` and `user::username-lookup`. No feature uses `core.workflow`, so no cycle occurs (decision 36).

## Decisions

1. **The place of the check rules.** Which module holds the rules of the errors and the warnings? Options:
   - (a) `core.workflow.rules`, with the reader of a reference and its rule in `execution`.
   - (b) All rules in `execution`.

   Recommended: (a), because the codes and the messages belong to the REST API, and a worker gets only a workflow that core examined. The invoker check has the same split (decision 37).

2. **The facts of an invoker.** This is not a choice of the plan: a save reads no invoker (decision 62).

3. **The stored form of the draft.** The form of MongoDB reserves some keys, but a body can have each key. How does the document hold `nodes`, `order` and `layout`? Options:
   - (a) The form of MongoDB. A key that is empty, that is `_class`, or that starts with `$` or `%`, gets 1 more `%` at its start. A read removes it.
   - (b) The form of MongoDB with the keys as they are.
   - (c) 3 JSON texts, 1 for each part.

   Recommended: (a), because the workflow stays 1 readable document, and each key comes back. With (b), an update with the key `$set` fails in Spring Data. An object with `$ref` and `$id` comes back as a database reference. The key `_class` can make a Java object of the class that a body names. With (c), the database shows no node. The cost of (a): the limits of MongoDB apply (decision 61). The spec gives them as limits of a draft, so a write does not fail with a status code 500.

4. **The JSON Patch.** Which code applies a JSON Patch? Options:
   - (a) Own code for the 5 operations, on plain JSON values.
   - (b) The library `io.github.vishwakarma:zjsonpatch` 0.6.4: Apache License 2.0, support for Jackson 3, no published CVE.
   - (c) The library `com.github.java-json-tools:json-patch` 1.13: 2 published CVEs without a repair, and only Jackson 2.

   Recommended: (a), because the spec refuses `copy`, limits the paths, and has 2 status codes for an incorrect and a failed operation. A library needs own code for these rules.

5. **A repeated key in 1 JSON object.** A usual JSON reader keeps only the last value, so a node can disappear without a message. Options:
   - (a) The JSON reader refuses the full body with 400, at each depth and for each endpoint.
   - (b) 1 error of the check for each such alias.

   Recommended: (a), the same as for the JSON form of an invoker. Option (b) needs a second reader, and it finds such a key only in `nodes`. The same key in 2 different objects is correct.

6. **The move to a new owner.** The invoker feature and the connector feature have the same steps for the names and the tries. Which code moves the workflows? Options:
   - (a) A third copy in `core.workflow.store`.
   - (b) 1 building block in `core.share.move`. Each feature gives it the reads and the writes on its own collection.

   Recommended: (b), because a repair in 1 copy does not reach the others. Each feature still implements the contract of decision 60. 1 refactoring PR first moves the 2 present implementations.

## Interfaces and contracts

**The endpoints.** The spec gives the paths and the bodies.

| Endpoint | Permission |
|---|---|
| The make | The rule "member", which refuses a deleted sender (decisions 55, 60) |
| The list with `all=true` | The rule "tenant admin", as in the connectors-access spec |
| The check | A session JWT. An unknown workflow key in `key` gets 404. |
| Each other endpoint | A session JWT. A request for 1 workflow needs Admin on it (WFL-09). |

Each operation names the access level Admin. Thus the access levels of a workflow stay an open decision.

**The order of the checks of a change.** The access comes first, then `If-Match` and the media type, as for an invoker. Then core examines the size, the JSON form, the patch and the rules. The write examines the revision number again, and the name.

**The media type.** `PATCH` accepts only `application/json-patch+json`, because `application/json` is a merge at the connectors.

**The error responses.** The code of each endpoint names its error codes (decision 43). 3 of them have more fields (decision 23):
- `invalid-workflow` (400): `errors` and `warnings`.
- `invalid-patch` (400) and `patch-failed` (409): `operation`, the index of the patch operation, from 0.

**The codes of the check.** A code does not change. Each code has 1 fixed message without a value of a node.

| Spec | Codes |
|---|---|
| Error 1 | `unknown-field`, `missing-field`, `wrong-type`, `outside-limits`, `control-character`, `invalid-value`, `invalid-alias`, `unknown-marker` |
| Error 2 | `node-not-in-order`, `alias-repeated`, `alias-unknown`, `order-too-deep`, and the codes of error 1 for a list of an entry |
| Error 3 | `invalid-reference`, `reference-unknown-node`, `reference-not-before`, `reference-outside-loop`, `round-selector-count` |
| Error 4 | `url-parameter-mismatch`, `query-name-reference`, `query-name-repeated` |
| Errors 5 to 7 | `clear-text-credential`, `content-type-header`, `connector-not-usable` |
| Warning 1 | The code of error 7 |
| Warning 2 | `block-empty` |

**The published operation.** `connector::workflows` takes the sender and a list of connector keys. It gives the keys of the connectors with `execute`, with 1 query.

**The document.** The collection `workflows` has the owner, the ACL entries, the name and the revision number in the form of the connector document. A unique index on the tenant, the owner and the name in lower case keeps the name rule.

**The settings.** The feature has no runtime setting and no bootstrap property. The size limit is a fixed value of the code, as for the connectors (decision 13). For a `PATCH`, it applies to the body and to the JSON text of the result. Core also measures the stored form before the write, and a form too large for MongoDB gets the same error.

## Test strategy
The model, `execution.reference`, the rules and the JSON Patch get unit tests without Spring. Each test with MongoDB is a full-application test (section 6.8). The fixtures are `MongoIntegrationTest`, `UserFixture`, `UserRequests`, `SessionJwtFixture`, `InvokerRequests`, `InvokerFiles` and `ConnectorRequests`, and new ones for workflows.

| Criterion | Test |
|---|---|
| WFL-01, WFL-08, WFL-09 | Full application: each endpoint for the owner, another OpenCelium user, the tenant admin and a deleted sender. The move with a name in use. |
| WFL-02 | Unit: 2 errors of different rules, 101 errors, and 101 warnings. Full application: the save and the check endpoint give the same errors. |
| WFL-03 | Unit: each warning, and the stored form of each reserved key. Full application: a node with an unknown operation and other fields than its invoker. A read gives the keys `a.b`, `$set`, `$ref` with `$id`, `_class` with the name of a real class, `%` and the empty key again, and the number `1.50`. |
| WFL-04, WFL-05 | Unit: each code of errors 1 to 6, the limits of a draft, and each row of the reference table. Full application: a draft at each limit. |
| WFL-06 | Unit: a placeholder and a clear-text credential in each header of error 5. Full application: `view`, `execute` and no access on the connector, without access to the invoker. |
| WFL-07 | Unit: the examples of RFC 6902 for the 5 operations, and a patch with 1,001 operations. Full application: 2 changes at the same time, and the order of the status codes. |
| Decision 5 | Full application: a repeated key in `nodes`, in a body and in a patch. |
| Decision 6 | The present tests of the 2 features pass without a change. |

## Risks

| Risk | How the plan handles it |
|---|---|
| 1 incorrect node hides the errors of the other nodes. | The JSON reader gives the readable nodes to the rules, and a rule skips only the part that it cannot read. |
| A patch makes more levels than a draft can have. | The rules examine the levels of the result before each other rule, without recursion. |
| `1` and `1.0` are 1 number with 2 texts. | The operation `test` and the comparison of a node compare numbers by value. |
| A long path overflows the stack of the path reader. | `execution.path` examines the length first. An index in a bracket becomes a number before that. |
| A number has few digits but an exponent that MongoDB does not accept. | The rules convert each number as the write does. A refused number gets `outside-limits`. |
| 5 MB of JSON has 33 MB in the form of MongoDB, for example a long list of small numbers. | Core measures the stored form before the write and gives 413. |
| The next feature reads the placeholders in another way. | The rules use the reader of a placeholder of `common.invoker` and the reader of a URL of `execution.request`, the same as the Request Builder. |
| The text of an exception puts a value of a node into a log line. | The log line of an unexpected error has only the class of the exception. No type of the feature shows a value in its text form. |
| The reader of a path needs much time for each filter condition and each wrong form, so a workflow of 5 MB can use a processor for 10 seconds. | The limit of filter conditions of the spec. The rules also stop in a text at the first wrong form, and in the draft when the response has no space for an error. The error of the limit is `outside-limits`. Accepted: 5 MB of paths with functions in functions use a processor for approximately 1 second. |
| 5 MB of JSON uses many times its size in memory. | Accepted: the invoker check has the same cost with a larger limit. Core does not limit the checks at the same time. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them. Section 3.3 names the reader of a reference. Section 3.4 names the workflow feature, the published operation and the steps of the move.
- A build rule limits `connector::workflows` to the workflow feature.
