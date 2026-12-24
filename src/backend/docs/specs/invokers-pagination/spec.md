# Invoker pagination

## User story
As an OpenCelium user who writes invoker files, I want to describe in the file how an external API gives a long list in pages, so that 1 workflow node can get more than 1 page of the list.

## Context
Many external APIs give a long list in pages, and each page has its own request. The value for the next request comes from the response of a page. Sections 3.2, 3.3, 3.4 and 6.1 of the architecture document apply.

## Scope
The feature adds the `pagination` element to the invoker format. The check endpoint of the invoker-format spec examines it. Core sends no page request in this feature.

- **Paging** gets a list from an external API in parts. Each request of the operation gets 1 **page** of the list. The response of a page gives the value for the next request.
- The `pagination` element is a child element of an operation in `operations`, in `formatVersion` 1. An operation has 0 or 1 `pagination` element. An authentication step has none, because its response is not a list.
- The attribute `kind` gives the **paging kind**: `offset`, `page`, `cursor` or `link`. The name is not `type`, because `type` gives a data type.
- A **target** is the place of the next value in the request. It is 1 of 3 attributes:
  1. `param`: the name of a query parameter of the operation.
  2. `header`: the name of a header of the operation.
  3. `field`: the name of a field of the request body. The names of its parent fields come before it, with `.` between them, for example `variables.after`.
- A target is never a path, because `body.$` always reads a response.
- The `.` characters cut a `field` target into parts, and each part names a field with a name. Thus these fields cannot be a target:
  1. A field with `.` in its name.
  2. An indexed field, and a field below an indexed field.
  3. A field below `items`.
- A `param` target has the same case as the name of its parameter. A `header` target can have a different case, because the case of a header name is not important.
- The **start value** is the default value of the target. An `offset` or `page` target has the type `integer` or no type, and a whole number of 0 or more as its default value.
- A `cursor` target can have no default value. Then the first request has no value in the target.
- The other attributes are paths in the response of a page. They follow the path form of the invoker-format spec. The paging kind gives the necessary attributes:

| Attribute | The value | `offset` | `page` | `cursor` | `link` |
|---|---|---|---|---|---|
| Target | The place of the next value | Necessary | Necessary | Necessary | Not permitted |
| `items` | The page array | Necessary | Necessary | Necessary | Necessary |
| `next` | The next cursor or the next URL | Not permitted | Not permitted | Necessary | Necessary |
| `total` | The number of array elements of the full list | Optional | Optional | Optional | Optional |
| `more` | `false` for the last page | Optional | Optional | Optional | Optional |

- An attribute that the paging kind does not permit has only 1 error. The check does not examine it as a target or as a path.
- Each path of `pagination` is a **definite path**: it names 1 place. Thus it has no `*`, no `..`, no filter, no slice and no list of names or indexes. It also has no function, for example `length()`, because the result of a function is not a place in the response.
- The **page array** is the value at `items`. An `items` path is a `body.$` path, and it reads an XML body in its JSON form, with `@name` and `#text`.
- No value and null give an empty page array. A value that is not an array is a page array with 1 array element, for example an XML list of 1 element.
- `total` gives a whole number, and `more` gives `true` or `false`. A text gives the same value, because a header value is always text, for example `"120"` or `"false"`.
- The path `header.$.link.NAME` gives the URL of the link with the relation type `NAME` in the `Link` headers (RFC 8288). Each path of an invoker can have this form.
- The **page size** is a parameter of the operation, and the workflow can change its value. `pagination` has no page size.
- The **next value** goes into the target of the next request. The paging kind gives it:
  1. `offset`: the offset of the page, increased by the number of array elements in its page array.
  2. `page`: the page number, increased by 1.
  3. `cursor`: the value at `next`.
  4. `link`: the URL at `next`. It replaces the URL and the query string of the request, so the next request has no query parameter of the operation.
- An API can give a page array that is smaller than the page size. Thus the page size is not a part of the next value.
- Paging resolves a relative URL at `next` against the URL of the request.
- Paging stops after the **last page**. A page is the last page when 1 of these conditions is true:
  1. The page array is empty.
  2. `more` gives `false`.
  3. For `offset`, the next value is equal to `total` or more. For the other paging kinds, the array elements of all pages are equal to `total` or more.
  4. For `cursor` and `link`, `next` gives no value, null or an empty text.
- A page array that is smaller than the page size does not stop paging, because an API can make the page size smaller.

An operation with paging. The root element, `config` and `responses` are not shown:

```xml
<operation id="searchIssues" name="Search issues">
  <request method="GET" url="{url}/rest/api/3/search">
    <params>
      <param name="startAt" in="query" type="integer">0</param>
      <param name="maxResults" in="query" type="integer">50</param>
    </params>
  </request>
  <pagination kind="offset" param="startAt" items="body.$.issues" total="body.$.total"/>
</operation>
```

More examples of the 4 paging kinds:

```xml
<pagination kind="page" param="page" items="body.$"/>
<pagination kind="cursor" param="cursor" next="body.$.response_metadata.next_cursor" items="body.$.members"/>
<pagination kind="cursor" header="x-ms-continuation" next="header.$.x-ms-continuation" items="body.$.Documents"/>
<pagination kind="cursor" field="variables.after" next="body.$.data.viewer.repositories.pageInfo.endCursor"
            more="body.$.data.viewer.repositories.pageInfo.hasNextPage" items="body.$.data.viewer.repositories.nodes"/>
<pagination kind="link" next="body.$['@odata.nextLink']" items="body.$.value"/>
<pagination kind="link" next="header.$.link.next" items="body.$"/>
```

In the JSON form, `pagination` is an object of the operation, with the names of the attributes:

```json
{
  "id": "searchIssues",
  "name": "Search issues",
  "request": { ... },
  "pagination": { "kind": "offset", "param": "startAt", "items": "body.$.issues", "total": "body.$.total" }
}
```

## Acceptance criteria

### The check

- **IVP-01** Given a valid `pagination` element, when core examines the file, then the check result must show the file as valid.
  1. The JSON form holds the `pagination` object of each operation.

### The rules of the pagination

An incorrect part breaks a rule of its term.

- **IVP-02** Given an incorrect place of `pagination`, when core examines the file, then the check result must name each error.
  1. A `pagination` element outside an operation of `operations`, for example in an authentication step.
  2. More than 1 `pagination` element in 1 operation.
- **IVP-03** Given an incorrect paging kind or attribute, when core examines the file, then the check result must name each error.
  1. An unknown paging kind.
  2. An attribute that the paging kind does not permit.
  3. No necessary attribute of the paging kind.
  4. More than 1 target.
- **IVP-04** Given an incorrect target, when core examines the file, then the check result must name each error.
  1. A target that the request does not have.
  2. A `param` target that is not a query parameter.
  3. An incorrect type or default value of an `offset` or `page` target.
- **IVP-05** Given an incorrect path in `pagination`, when core examines the file, then the check result must name each error.
  1. A path with an incorrect form or JSONPath.
  2. A path that is not a definite path.
  3. An `items` path that is not a `body.$` path.

## Out of scope
- The execution of paging, in the connectors spec and in the execution of a workflow. These rules apply:
  1. A next URL has the scheme, the host and the port of the first request. If not, paging stops with an error, because the request carries credentials. The rule applies to a relative URL after paging resolves it.
  2. A next value that paging already used stops paging with an error. Thus a cursor or a link cannot make paging repeat the same pages.
  3. A page with an error status or an error condition stops paging. The operation gives that error and no page array.
  4. The result is 1 response: the body of the first page, with the array elements of all pages at the `items` path. It has the status and the headers of the last page.
  5. When the test operation has `pagination`, the connector test sends only the first request. Its response decides the result of the connector test.
- The number of pages that a workflow node gets. The workflows-request spec decides it.
- A size limit for the result of paging.
- A header value that the engine calculates for each request, for example the current time.
- The conversion of an old invoker file.

## Decisions that apply
Decisions 3, 6, 8, 13, 19 and 39 of the architecture document.

## Open questions
None.
