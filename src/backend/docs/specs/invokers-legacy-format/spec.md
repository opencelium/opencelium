# Invoker legacy format

## User story
As an OpenCelium user with invoker files of OpenCelium 5, I want core to convert them at the upload, so that I can use my invokers without manual changes.

## Context
OpenCelium 5 keeps its invoker files in another format. Architecture sections 3.4 and 6.1 apply.

## Scope
An **old invoker file** has the root element `invoker` without the attribute `formatVersion`. The **converter** makes an invoker of `formatVersion` 1 from it, in memory:

1. The check examines the **converted invoker**.
2. Core keeps no old XML text.
3. Another file has no field `converted`.
4. The security rules of IVF-09 also apply to an old invoker file.

**Errors.** The check gives the errors of a file that is not XML or has another root element. Core does not keep a converted invoker with these errors:

1. The converted invoker breaks a rule of the check. The error has the line number of the old part and the element path of the converted invoker.
2. Its XML form is larger than the limit `invokers.max-size-mb`: no line number, no element path.

**Conversion warnings.** The converter gives a **conversion warning** only where a rule below names a warning. Core keeps the invoker. A warning has the line number and the element path of the old part, a code and a fixed message. The conversion warnings and `name-in-use` are in 1 list. A result has the first 100 conversion warnings or less. A result without a warning has no field `warnings`.

A part that no rule below names keeps its name and its value.

**The invoker.**

| Old part | Converted part |
|---|---|
| `name`, `description`, `hint` | The same element. At the upload, the name-in-use rule of the invokers spec applies. |
| `category_tags/item` | A tag |
| `requiredData/item` | An item of `config`. `visibility` becomes `access`, with the same value. |
| `icon` | Removed, with a warning |
| `authType`, the attribute `type` of `invoker` and of an item | Removed |

**The items.**

- `{a:b}` in the text of a private item: the converter adds the computed item `<name>Basic` with `encode="base64"` and the text `{a}:{b}`. In the old item, `{a:b}` becomes `{<name>Basic}`.
- `%{op.body.x}` becomes the step reference `{#id.body.$.x}`, with the ID of the operation `op`. `%{op.body}` becomes `{#id.body.$}`. The same applies to `header`. The operation `op` becomes an authentication step.
- An item with more text than 1 step reference: the converter adds 1 step item `<name>Step` for each step reference. The old item becomes a computed item with `{<name>Step}`.
- A new item name in use gets `_` and the lowest available number, for example `tokenBasic_2`.
- When the test operation becomes an authentication step, the first operation that a connector test can execute becomes the test operation. Without such an operation, the invoker has no test operation. The 2 cases give a warning.

```xml
<!-- old -->
<item name="token" type="string" visibility="private">Basic {username:password}</item>
<item name="session" type="string" visibility="private">%{login.body.access_token}</item>
<!-- converted -->
<item name="tokenBasic" access="private" encode="base64">{username}:{password}</item>
<item name="token" access="private">Basic {tokenBasic}</item>
<item name="session" access="private">{#login.body.$.access_token}</item>
```

**The operations.**

- The old name gives the ID of an operation. Each character that an ID does not permit becomes `_`. An ID without a letter at the start gets `op_` before it. The name stays.
- An ID in use in `operations` or in `authentication` gets `_2`, then `_3`. The converter cuts a long ID to 100 characters with the number.
- The first operation with `type="test"` becomes the test operation. Each other operation with `type="test"` gives a warning.
- `type="page"` gives pagination when an old `pagination` element applies. The converter removes the other values of `type`, and the attributes `method` and `protocol` of `operation`.
- `success` and `fail` each give 1 response with the status of the old element.

**The URL.** The old URL is the element `endpoint`.

- In the path part, a `{x}` that names no item becomes `:x` and the path parameter `x`. Each character that a path parameter name does not permit becomes `_`, with a warning.
- Each pair of the query string becomes a query parameter. The decoded old name is its name, and the decoded old value is its default value. A pair without `=` gives no default value.
- A name or a value stays encoded when it has 1 of these parts:
  1. An incorrect `%` sequence.
  2. Bytes that are not UTF-8.
  3. The character U+FFFD.
  4. A character that XML 1.0 cannot hold.
- A `+` stays. A `{` in a name stays, because a name has no placeholder.
- A `:` in the path part becomes `\:`.
- Each other `{` that does not start the placeholder of an item becomes `\{`, also in a header value and a default value. The query text of a GraphQL body keeps its `{`.

```text
old:       {url}/tagging/tag/id:{REPLACE-WITH-TAG-URN}?api-version=2022-08-01
converted: {url}/tagging/tag/id\::REPLACE_WITH_TAG_URN
           <param name="REPLACE_WITH_TAG_URN" in="path"/>
           <param name="api-version" in="query">2022-08-01</param>
```

**The headers and the bodies.**

- A `Content-Type` header item of a request or a response gives the `contentType` of the body and leaves the headers. Without it or its text, `format` gives it:
  1. `json`: `application/json`. `xml`: `application/xml`. `text`: `text/plain`.
  2. `x-www-form-urlencoded`: `application/x-www-form-urlencoded`.
  3. No `format`: `application/json`.
- An old body without a field and without text gives no body. A request without a body loses its `Content-Type` header item, with a warning.
- The converter removes the attribute `type` of a header item, and `format` and `data` of a body. In a request, `data="graphql"` becomes `graphql="true"`, and its field `query` loses a type other than `string`.
- A body with a text or binary `contentType` loses its fields, with a warning.
- A field keeps its name, type, `required`, `nullable` and default value. A field with child fields has the type `object`. The converter removes an unknown type, with a warning.
- The converter removes each field before the last one with the same name in 1 parent, with a warning.
- It removes a child element of a field that is not a field, with a warning.
- The child fields of an `array` field or body become its `items`. The text of an `array` field gives 1 indexed field of the type `string` for each part between commas, with its spaces. An empty text gives no indexed field.
- In an XML body, `__oc__attributes` gives the attributes of its parent element, `__oc__value` gives its text and an `xmlns:` attribute gives a namespace.

**The responses.**

- When `fail` has the status of `success`, the response keeps the headers and the body of `success`. It gets 1 error condition `exists="true"` for each field that only the `fail` body has. The child fields of such a field give no error condition. The search does not go into an array.
- Without such a field, or with a status outside `2XX`, the converter gives a warning.

```xml
<!-- old: success 200 with the fields id, jsonrpc, result; fail 200 with id, jsonrpc, error -->
<response status="200">
  <body contentType="application/json"> ... </body>
  <errorIf path="body.$.error" exists="true"/>
</response>
```

**The pagination.** Only an operation with `type="page"` gets a `pagination`: its own old `pagination`, else that of `invoker`. The converter removes the `pagination` of another operation, with a warning.

| Old part | Converted part |
|---|---|
| The element `offset`, `page`, `cursor` or `link` | The paging kind |
| The place of its `@{kind}`: the query string, a header or the body | The target `param`, `header` or `field` |
| The text of that element | The start value. An empty `offset` or `page` gives 0. |
| `ref` of `result`, `size` and `has_more` | `items`, `total` and `more` |
| `ref` of `cursor` or `link` | `next` |
| `response.body.$.x` and `response.header.$.X` in a `ref` | `body.$.x` and `header.$.X` |
| Each other `@{x}` | A parameter, header or field at the same place, with the text of `x` as its default value. An empty `limit` gives 0. |
| Each other element without its `@{x}` | Removed, with a warning |
| The attribute `action` | Removed |

```xml
<!-- old -->
<endpoint>{url}/items?offset=@{offset}&amp;limit=@{limit}</endpoint>
<pagination>
  <offset/>
  <limit>5</limit>
  <size ref="response.body.$.total"/>
  <result ref="response.body.$.items"/>
</pagination>
<!-- converted -->
<request method="GET" url="{url}/items">
  <params>
    <param name="offset" in="query">0</param>
    <param name="limit" in="query">5</param>
  </params>
</request>
<pagination kind="offset" param="offset" items="body.$.items" total="body.$.total"/>
```

**The sample files.** The 14 old invoker files of the folder `runtime/invoker` of OpenCelium 5 are the sample files. The repository holds each sample file and its **expected file**, the XML form of its converted invoker.

## Acceptance criteria

### The conversion

- **ILF-01** Given an old invoker file, when an OpenCelium user uploads it, then core must keep the converted invoker.
  1. The upload result item has `"converted": true` and the conversion warnings.
  2. The download gives the XML form of the converted invoker.
  3. No application log line holds the content.
- **ILF-02** Given an old invoker file, when the check endpoint examines it, then the check result must hold the converted invoker.
  1. It has `"converted": true` and the conversion warnings.
  2. Core keeps nothing.
  3. No application log line holds the content.
- **ILF-03** Given an old invoker file that core cannot convert, when core reads it, then the result must list each error.
  1. Core does not keep that invoker.
  2. No application log line holds the content.
- **ILF-04** Given an old part with a warning rule, when core converts the file, then the result must have that warning.

### The rules of the converter

- **ILF-05** Given an old invoker file, when core converts it, then the invoker parts and the items must follow their rules.
- **ILF-06** Given an old operation, when core converts the file, then its ID, test operation and URL must follow their rules.
- **ILF-07** Given an old operation, when core converts it, then its headers, bodies and responses must follow their rules.
- **ILF-08** Given an old pagination, when core converts the file, then the operation must follow the pagination rules.
  1. The converter removes a pagination that breaks a rule of the pagination spec, with a warning.

### The sample files

- **ILF-09** Given each sample file, when core converts it, then the result must have no error.
  1. The converted invoker has equal content with its expected file.

## Out of scope
- The conversion of a workflow of OpenCelium 5, for example the keys `__oc__attributes` and `__oc__value` and the references `%{}` and `@{}`.
- The migration tool. It uses this converter, and it gives each converted invoker its owner.
- The invokers that OpenCelium supplies, for example from the Service Portal.

## Decisions that apply
Decisions 6, 13 and 19 of the architecture document.

## Open questions
None.
