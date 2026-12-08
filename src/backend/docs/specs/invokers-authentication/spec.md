# Invoker authentication

## User story
As an OpenCelium user who writes invoker files, I want to describe in the file how an external API gives its tokens, so that each connector of the invoker can get them without workflow nodes.

## Context
Many external APIs give a token or a session ID only in the response to a first request. The other requests of a connector must send these values. Sections 3.2, 3.4, 6.4 and 6.5 of the architecture document apply.

## Scope
The feature adds the `authentication` element and the text of a private item to the invoker format. The check endpoint of the invoker-format spec examines them. Core runs no authentication step in this feature.

- The `authentication` element is a child element of `invoker` in `formatVersion` 1. It holds 1 or more authentication steps and no other element.
- An **authentication step** is an operation in `authentication`. It follows each rule of an operation of the invoker-format spec, but its name is optional. Its ID is not the ID of an operation in `operations`.
- No workflow gives input to an authentication step. Thus each required parameter, header and field of an authentication step has a default value.
- The values go through `config` only. Each operation and each authentication step can use each item through a placeholder `{name}`. An item has 1 of 3 kinds:
  1. An **asked item** is public or protected. The connector form asks for its value. Its default value has no placeholder and no step reference.
  2. A **computed item** is private. Its value is its text, with the value of each item that a placeholder names. The text can also have no placeholder.
  3. A **step item** is private. Its text is 1 step reference and no other character. Its value comes from the response of that authentication step.
- `encode="base64"` changes the value of a computed item to the Base64 form (RFC 4648, section 4) of its UTF-8 bytes. Only a computed item has `encode`.
- `lifetime` gives the number of seconds that the value of a step item stays valid. It is a whole number from 1 to 2147483647 without a 0 at the start, or a step reference to the same authentication step. Only a step item has `lifetime`.
- A private item always has text. This text is not a default value: it gives the rule for the value. The check result and the REST API give this text, but never the value.
- A **step reference** `{#stepId.path}` names an authentication step and a path in its response, for example `{#login.body.$.access_token}` or `{#login.header.$.cookies}`. The path follows the rules of the invoker-format spec. A step reference ends at the brace that closes its opening brace. A brace in a quoted text of the path does not count. A step reference occurs only in the text of a step item and in `lifetime`.
- In the text of an item, `\{` gives the character `{`, and `\:` gives the character `:`.
- An authentication step runs when an operation uses one of its step items. Thus the references give the order of the authentication steps. In the example, `method-B` uses `sessionID`, a step item of `method-A`, so `method-A` runs first.
- A **reference cycle** is a chain of placeholders and step references from an item back to the same item. For example, the authentication step `login` uses the item `token`, and `token` is a step item of `login`.
- When the text of a step item is not 1 correct step reference, the check cannot find the authentication step of the item. Then the check result names no error of IVA-05.1, and the item is not a part of a reference cycle. The error of the text tells the user to repair the text first.
- A text with an incorrect placeholder gives no reference. A text of a request with a step reference also gives no reference. Thus a reference cycle through such a text shows after the repair of the text.
- With authentication steps, an invoker can use the OAuth2 client-credentials flow, the password grant and an OAuth2 refresh token. For an OAuth2 refresh token, 1 authentication step gets the refresh token, and 1 gets the access token with it.

A computed item for basic authentication:

```xml
<item name="basicAuth" access="private" encode="base64">{username}:{password}</item>
<!-- in an operation -->
<header name="Authorization">Basic {basicAuth}</header>
```

An example with 2 authentication steps. The root element and the name are not shown:

```xml
<config>
  <item name="url" access="public" required="true"/>
  <item name="username" access="protected" required="true"/>
  <item name="password" access="protected" required="true"/>
  <item name="sessionID" access="private">{#method-A.body.$.sessionID}</item>
  <item name="group" access="private">{#method-A.body.$.admin}</item>
  <item name="token" access="private" lifetime="3600">{#method-B.header.$.Authorization}</item>
</config>
<authentication>
  <operation id="method-A">
    <request method="POST" url="{url}/oauth2/token">
      <body contentType="application/x-www-form-urlencoded">
        <field name="username">{username}</field>
        <field name="password">{password}</field>
      </body>
    </request>
    <responses><response status="200"/></responses>
  </operation>
  <operation id="method-B">
    <request method="POST" url="{url}/oauth2/token">
      <headers><header name="sessionID">{sessionID}</header></headers>
      <body contentType="application/json"><field name="grant_type">{group}</field></body>
    </request>
    <responses><response status="200"><errorIf path="body.$.error" exists="true"/></response></responses>
  </operation>
</authentication>
<operations test="getUsers">
  <operation id="getUsers" name="Get users">
    <request method="GET" url="{url}/users">
      <headers><header name="Authorization">{token}</header></headers>
    </request>
    <responses><response status="200"/></responses>
  </operation>
</operations>
```

In the JSON form, `authentication` is an array of operations. A `lifetime` in seconds is a number, and a step reference is a string:

```json
{
  "config": [
    { "name": "sessionID", "access": "private", "value": "{#method-A.body.$.sessionID}" },
    { "name": "token", "access": "private", "lifetime": 3600, "value": "{#method-B.header.$.Authorization}" }
  ],
  "authentication": [
    { "id": "method-A", "request": { "method": "POST", "url": "{url}/oauth2/token", ... } },
    { "id": "method-B", "request": { ... }, "responses": [ ... ] }
  ]
}
```

## Acceptance criteria

### The check

- **IVA-01** Given a valid `authentication` element, when core examines the file, then the check result must show the file as valid.
  1. The JSON form holds each authentication step and the text of each private item.
  2. No authentication step runs.

### The rules of the authentication

An incorrect part breaks a rule of its term.

- **IVA-02** Given an incorrect item, when core examines the file, then the check result must name each error.
  1. A private item without text.
  2. A placeholder or a step reference in an item that is not private.
  3. `encode` outside a computed item.
  4. An incorrect `lifetime`.
- **IVA-03** Given an incorrect step reference, when core examines the file, then the check result must name each error.
  1. A step reference outside a step item or a `lifetime`.
  2. A step ID that names no authentication step.
  3. A step item with more text than its step reference.
- **IVA-04** Given a reference cycle, when core examines the file, then the check result must name each item of the cycle.
- **IVA-05** Given an incorrect authentication step, when core examines the file, then the check result must name each error.
  1. No step item names the authentication step.
  2. A required parameter, header or field without a default value.
  3. A step ID that is also an operation ID.

## Out of scope
- The execution of the authentication steps and the storage of the values of the private items. The connector test runs the authentication steps for the first time, in the connectors spec.
- These rules for the connectors spec and the execution of a workflow:
  1. A protected or private value never goes to the frontend or into a log.
  2. When a lifetime ends, its authentication step runs again.
  3. On the status code 401, the authentication steps behind the private items of the request run again. Then the request repeats 1 time.
  4. An error of an authentication step gives its ID and the status code, never the body.
- The OAuth2 authorization-code flow, because it must have a browser redirect and a callback endpoint.
- Digest authentication, NTLM, request signing and client certificates.
- An OAuth2 refresh token that changes at each refresh (open question 1).
- The element `pagination`.

## Decisions that apply
Decisions 6, 13, 19, 37 and 38 of the architecture document.

## Open questions
1. Must the invoker format accept an OAuth2 refresh token that changes at each refresh (rotation)? The authentication step that refreshes the token then uses its own result, and that is a reference cycle. Assumption until the answer comes: no (assumption).
