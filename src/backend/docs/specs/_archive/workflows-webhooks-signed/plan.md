# Workflows: the signed calls of a webhook: the plan

## Approach
A webhook gets a third call form. Its document holds the 3 fields of the signature and the secret ID of its signature key. A call without an access key uses the same endpoint as a call with the access key in the header. Core finds the webhook, reads the bytes of the body, and gives them with the signature to a building block of `core.secrets`. This building block reads the signature key, calculates the HMAC, and answers only yes or no. After a correct signature, the call continues as each other call: expected parameters, second start, run queue (workflows-webhooks plan). The make, the change, the new signature key and the delete follow the order of the secret writes of a connector (decisions 45, 46).

## Modules and packages
All parts are in `core`, because only `core` has a REST API, a database and the secrets of a tenant. `execution` and `common` get no new type. In the 2 deployment shapes, core gets each call, and the engine sees no difference between the call forms.

| Package | New responsibility |
|---|---|
| `core.trigger.webhook` | The form of the signature, the signature key of a webhook, its endpoint, and the check of a signed call |
| `core.trigger.call` | The selection between an access key and a signature, the bytes of the body, and the header that the start data leaves out |
| `core.secrets.signature` | The comparison of a signature with a body and a stored signature key |

The check of a signed call is in `trigger.webhook`, as the check of the access key is. Thus the secret reference does not leave this part. The part uses the secret provider SPI of `common`, as the connectors do.

## Decisions

1. **The entrance to the calculation.** Only `core.secrets` calculates with a secret (decisions 21, 34). Which features can ask for the comparison of a signature? Options: (a) a group of types of its own, `secrets::call-signature`, which only `core.trigger` can name. (b) a type in the package `core.secrets`, as for TOTP. Recommended: (a), because the start data and the job message already have such a group (decision 36). With (b), the triggers also get the TOTP operations, and each feature with `secrets` in its declaration can compare signatures.
   Held by: build: rule 2, and the feature boundaries, with the new group in the list of the groups for 1 feature.
2. **The secret words of the build rule.** Build rule 3 finds a plaintext secret in a stored type by its name. It does not know the name `signatureKey` or `accessKey`. Options: (a) add the words `signaturekey` and `accesskey` to the list of decision 25. (b) leave the list, and examine only the stored webhook in a test. Recommended: (a), because the rule also applies to each later stored type. Its price is 1 line in the rule and 1 corrected sentence in decision 25.
   Held by: build: rule 3, with the 2 words.

## Interfaces and contracts

**The endpoints.** They are in the group "Webhooks" of the OpenAPI document:

| Method and path | Purpose | Permission |
|---|---|---|
| `POST /api/webhooks/{key}/signature-key` | A new signature key | `edit` on the workflow |
| `POST /api/webhooks/{key}/call` | A call, also a signed one | Open: the access key or the signature |

- The body of the first endpoint is optional. It has at most the field `signatureKey`.
- The make and `PATCH` accept `signature`, and only the make accepts `signatureKey` (WWS-01, WWS-02). The read form and the list show `signature`.
- A response with a key that core made has the header `Cache-Control: no-store`, as for an access key.
- In the OpenAPI document, the header `X-Webhook-Access-Key` of a call is optional. The description of the call names the signed call.

**The published types, by responsibility:**

- `secrets::call-signature`: compares a given HMAC-SHA256 with the bytes of a body and the secret of a secret reference. The caller gives the bytes of the signature, after it decodes `hex` or `base64`. The comparison needs the same time for each incorrect signature. The secret is in memory only during the calculation, and then its bytes are zeroed.
- No SPI changes. The feature declaration of `trigger` gets `secrets::call-signature`.

**The signature key.** Each one is 1 secret of the tenant. The webhook document holds its secret ID, and no field for its text. The key of the HMAC is the UTF-8 form of the text, because the other systems also use the text that a person types. A signature key that core makes is the Base64 text of its random bytes for a URL, as the access key is. A value that holds a signature key shows no content in `toString()`. This applies also to the value that holds the full body of a request, which the schedules and the webhooks share.

**The stored webhook.** The `webhooks` collection gets 2 optional fields: the 3 fields of the signature, and the secret ID. A webhook of the call form `signed` can have no hash of an access key. Each access key is then incorrect. A stored webhook without the new fields stays correct, so no migration is necessary. No new collection and no new index.

**The order of the writes.**

- A make writes the tenant of the webhook key, then the secret, and then the webhook. If the sender lost the access before the last write, core deletes the secret.
- A new signature key writes the secret, then the webhook, and then core deletes the replaced secret. A webhook has no revision number (decision 40). Thus the write gives back the secret ID that it replaced, and core deletes only that secret. Of 2 requests at the same time, the last write applies, and no secret without a webhook stays.
- When a write keeps nothing, core deletes the new secret of that request (decision 46). This occurs when the webhook is gone, or when the sender lost the access.
- When a change of the call form makes a key, 1 conditional update writes the call form and the key. It applies only while the webhook has no such key. Thus of 2 changes at the same time, only 1 gives a key, and each key in a response is correct. The other change deletes its new secret.
- A delete removes the webhook, then its secret, and then the record of its tenant. The delete of a workflow and a call without a workflow use the same operation.

**The call.**

- A call with the header `X-Webhook-Access-Key`, also an empty one, is a call with an access key. Each other `POST` without an access key in the link is a signed call.
- Core reads the webhook before the body and again after it, as for an access key. The second read decides. Thus a new signature key or a switch applies to a call that holds back its body.
- The calculation uses the bytes before core changes them into a text.
- The header with the signature must occur 1 time. If not, the response is that of a missing signature.
- Core removes the header of `signature` from the start data for each call form (WWS-07).
- The name of the header follows the rule that the invokers use, from `execution.request`.

**The settings and the bootstrap properties.** None. The limit of the body is `webhooks.max-body-size-mb`. No new dependency: the JDK has HMAC-SHA256.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WWS-01, WWS-02 | Full application. Unit tests with a table of headers, prefixes, encodings and lengths. The table has `x-webhook-access-key` in lower case |
| WWS-03, WWS-04 | Full application with a real web server |
| WWS-05, WWS-06 | Full application with a real web server. Unit tests with the published example of GitHub and with calculated `base64` values. WWS-05 also in the cloud mode, with 2 tenants |
| WWS-07 | Full application, from the call to the request of a node |

More tests:

- **The signature key in no text:** a make, a change, a new signature key, a call, and no database, with the loggers at TRACE. No log line, run record, error or later response has the signature key. The stored webhook has only the secret ID.
- **The bytes of the body:** 0 bytes, a text that is not UTF-8, a charset in `Content-Type`, and a form. Also the limit, and 1 byte above it.
- **The access key of a signed webhook:** a webhook without a hash of an access key gets a call with an access key. The response is 404, and not that of a failed start.
- **The incorrect signatures:** no prefix, another prefix, an incorrect length, an incorrect character, the header 2 times, and upper case letters. Each refused call has the same response as an unknown webhook.
- **The secrets:** the secret storage has no secret of a deleted webhook, of a replaced signature key, or of a refused make. The same applies to a refused new signature key.
- **At the same time:** 2 changes to `signed`, 2 new signature keys, and a new signature key during a call. After each case, the webhook has 1 secret.
- **The other headers:** each header without a credential is in the start data of a signed call.

The tests extend the webhook calls of `testsupport` with a signed call. They calculate the signature with the JDK and not with the code of core.

## Risks

| Risk | How the plan handles it |
|---|---|
| Unknown callers who know the link send many large bodies. | The spec accepts this. Core reads no body when the webhook has no signature, or when the header has an incorrect form. The body limit applies. |
| The start data reader removes each header whose value contains the access key. An empty access key is in each value, so a signed call loses all headers. | The reader applies this rule only to a call with an access key. WWS-07 and the test "The other headers" examine it. |
| A new signature key deletes the old secret while a call reads it. | Core reads the webhook again, 1 time. Then the new signature key applies. |
| A crash between 2 writes leaves a secret without a webhook. | No document names it, and no API reads it. Decision 45 accepts this risk. |
| The delete of a secret is not successful. | The request stays successful, and core writes a warning without the secret ID (decision 46). |
| An error of the secret storage looks like an incorrect signature. | Only a signature that is not correct gets 404. An error of the database or of the decryption gets the response of a failed start, and a log line. |
| The body of a request with `signatureKey` gets into a log line or an error. | The value of the body shows no content. The test "The signature key in no text" examines it. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- Architecture section 3.4 names the signed calls in the row of the webhooks, with each response that shows a key. It has a row for `core.secrets.signature`.
- Architecture section 6.5 names the signature key as a secret of the tenant.
- Architecture section 6.9: rule 2 names the signature of a call, and the feature boundaries name `secrets::call-signature`. CONTRIBUTING section 8 names it too.
- Decision 25 names the 2 new secret words. Decision 34 names the calculation of the signature of a call, and decision 21 points to it.
