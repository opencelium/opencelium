# Workflows: the signed calls of a webhook

## User story
As an OpenCelium user, I want a webhook to accept only calls that the other system signed, so that nobody can send false data to my workflow.

## Context
GitHub, Jira, Shopify and Zammad sign the body of each call with a key. A webhook with the call form `link-only` accepts these calls, but it does not examine the signature. Thus each person who has the link can send false data. Sections 3.4, 6.4 and 6.5 of the architecture document apply.

## Scope
A **signed call** has a **signature** in a header: the HMAC-SHA256 of its body. The **signature key** is the secret for this calculation. The other system and the webhook have the same signature key, and no call contains it. `signed` is the third call form of a webhook. The rules of the [workflows-webhooks spec](../workflows-webhooks/spec.md) apply, with the additions of this spec.

```http
POST /api/webhooks/{key}/call             the signed call
POST /api/webhooks/{key}/signature-key    a new signature key
```

The names are assumptions (assumption). A make of a webhook with signed calls has these fields more:

```json
{
  "callForm": "signed",
  "signature": { "header": "X-Hub-Signature-256", "prefix": "sha256=", "encoding": "hex" },
  "signatureKey": "a-long-random-text"
}
```

**The signature.** `signature` tells how the other system sends the signature:

- `header` is the name of the header. It follows the rules for a header name of the invokers-format spec. `X-Webhook-Access-Key` is not permitted, because core reads its value as an access key.
- `prefix` is the text before the signature. It is optional and has 50 characters or less. It has no half of a surrogate pair.
- `encoding` is `hex` or `base64`. The letters of `hex` can be upper case or lower case.

A webhook with `signed` must have `signature`. With another call form, it can have `signature`. A signature then starts no run, but core removes the header of `signature` from the start data. Without this rule, a run of a `link-only` webhook can show a signature that is correct again after a change to `signed`.

**The browser** shows a third answer, "Signed call", and a list of systems. The selection fills the 3 fields:

| System | `header` | `prefix` | `encoding` |
|---|---|---|---|
| GitHub, Zammad | `X-Hub-Signature-256` | `sha256=` | `hex` |
| Jira | `X-Hub-Signature` | `sha256=` | `hex` |
| Shopify | `X-Shopify-Hmac-Sha256` | None | `base64` |
| Other | The user fills the 3 fields. | | |

Core has only the 3 fields and knows no system. Thus a system with the same type of signature needs no change of core.

**The signature key.**

- `signatureKey` is optional in a make and in a request for a new signature key, because some systems make the key themselves. It has 16 to 256 characters, no control character and no half of a surrogate pair. A person with 1 signed call can try each short key.
- Without `signatureKey`, core makes one from 32 random bytes. The response shows it 1 time.
- A make gives a webhook only the key of its call form, and it accepts `signatureKey` only with `signed`.
- No other response shows a signature key, also not one from the user. No application log line, run record or error message holds it.
- A signature key is a secret of the tenant and not key material (decisions 20, 33). Core must calculate with it, so a hash is not sufficient (decision 34).
- Only a request for a new signature key replaces the old one, immediately. `PATCH` does not accept `signatureKey`.
- This request is permitted with each call form. Thus an OpenCelium user can give core the signature key of the other system before the change to `signed`. Then no signed call gets 404 after that change.
- The delete of a webhook deletes its signature key.

**A change of the call form.** It keeps the access key, the signature key and `signature`. Thus an accidental change needs 1 change back. If the webhook does not have the key of the new call form, core makes one, and the response shows it 1 time. A change to `signed` of a webhook without `signature` gets 400, and core makes no key.

**The check of a call.** For a call without an access key, these points replace the first 2 points of a call:

| Point | Response, if not |
|---|---|
| The webhook exists and has `signature` and a signature key. The header has the prefix and a signature in the correct encoding. | 404, the same for each cause |
| The body is not larger than its limit. | 413 with `body-too-large` |
| The signature agrees with the body and the signature key. | 404, the same as above |
| The webhook is on, and its call form is `signed`. | 404, the same as above, and `refused` counts the call |

- The signature applies to the bytes of the body as the other system sent them. A call without a body has the signature of 0 bytes.
- `refused` counts a call with a correct signature by the same rules as a call with a correct access key. Thus it does not count a 413 of a signed call, because core does not know its sender.
- Core removes the header with the signature from the start data. A person who reads a body and its signature can send the call again.

**Accepted risks.**

- The signature protects only the body. A query value and a header can be false.
- The signature has no time. Thus a person who has 1 full signed call can send it again.
- Core reads the body of a signed call before it knows the sender, also for a webhook that is off or has another call form. Thus an unknown caller who knows the link can use some memory of core.
- An OpenCelium user who loses `edit` or gets a lock still knows the signature key, until a new one replaces it.
- If the change to `signed` comes before the request with a typed signature key, the calls between them get 404.
- An unknown caller who knows the link can measure the time of a 404, and learn that the webhook has `signature`.
- An incorrect signature key shows only in the other system, as the status code 404. Without this rule, unknown callers can fill `refused`.
- After a new signature key, each call gets 404 until the other system uses it. Shopify can use the old key for 1 hour more.
- Another system can stop or delete its webhook after some refused calls. For Shopify, 8 are sufficient. Thus `skip`, a full run queue and a webhook that is off can have this effect.
- GitHub sends a test call immediately after a person adds the link there, and this call starts a run. An IF node can compare the header `X-GitHub-Event` with `ping`.

## Acceptance criteria

### The webhook

- **WWS-01** Given `edit`, when an OpenCelium user makes a `signed` webhook, then the response must show its signature key.
  1. The status code is 201.
  2. No read shows the signature key.
  3. With `signatureKey` in the body, no response shows it.
- **WWS-02** Given a `signed` webhook without `signature`, when an OpenCelium user makes it, then the status code must be 400.
  1. `errors` names `signature`.
  2. A signature key with 15 characters gets 400, and also `X-Webhook-Access-Key` as `header`.
  3. A change to `signed` of a webhook without `signature` gets 400.
- **WWS-03** Given a new signature key, when a call uses the old one, then the status code must be 404.
  1. A call with the signature of the new one gets 200.
  2. A signature key from before the change to `signed` gives 200 after that change.
- **WWS-04** Given a `signed` webhook, when `callForm` changes to `link-only` and back, then its signed calls must start runs.
  1. The signature key is the same.
  2. The change to `link-only` shows an access key 1 time.
  3. During `link-only`, a signed call gets 404, and `refused` shows `wrong-call-form`.

### The call

- **WWS-05** Given a `signed` webhook, when a system sends a call with a correct signature, then a run must start.
  1. The status code is 200, and `run` names the run.
  2. A `hex` signature with a prefix and a `base64` signature without a prefix give this result.
- **WWS-06** Given a signature, when a call has another body, then the status code must be 404.
  1. No run starts, and `refused` does not count the call.
  2. A call without the header gives the same response.
  3. With only a correct access key, `refused` shows `wrong-call-form`.
- **WWS-07** Given a signed call, when a node reads the header with the signature, then the value must be missing.
  1. The node can read each other header, for example `X-GitHub-Event`.
  2. With `link-only` and `signature`, the value is also missing.

## Out of scope
- A signature with a time or a message ID, for example of Stripe or of GitLab. For GitLab, `link-and-key` is possible, because a webhook of GitLab can send custom headers.
- HMAC-SHA1, and a signature of the query or of the headers.
- 2 correct signature keys at the same time.
- The migration. OpenCelium 5 has no signed calls.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 13, 14, 15, 16, 18, 19, 20, 21, 24, 25, 33, 34, 40, 41, 43, 56, 57, 60, 69, 82 and 84.

The feature closes no open decision.

## Open questions
None.
