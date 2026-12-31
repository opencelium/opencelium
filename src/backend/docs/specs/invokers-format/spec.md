# Invoker format

## User story
As an OpenCelium user who writes invoker files, I want 1 strict invoker format and a check of a file, so that I find each error before an upload.

## Context
Sections 3.2, 3.3, 3.4, 6.1 and 6.4 of the architecture document apply.

## Scope
The invoker format has 1 model in 2 forms with the same names:

- The **XML form** is for the invoker files.
- The **JSON form** is for the REST API.

The XML form has no namespace. Child elements can be in any order. The repository holds the XSD file and the JSON schema. The JSON form follows these rules:

1. An attribute becomes a field, and a list element becomes an array, with the same name. An attribute of a list element goes to the parent object.
2. A child element that repeats without a list element becomes an array with the plural name, for example `fields`.
3. An element with only text becomes a string. In the other elements, it becomes the field `value`. Another child element becomes an object with the same name.
4. A value gets the JSON type of its type. A number keeps its exact value.
5. The element `body` becomes the field `schema`. The field `body` holds a sample body from the fields and their defaults. Each `items` gives 1 element.
6. In the `body` field of an XML body, `@name` is an attribute, `#text` is the text of an element and `@xmlns:prefix` is a namespace.

```xml
<invoker formatVersion="1">
  <name>Example Desk</name>
  <config>
    <item name="url" access="public" required="true">https://desk.example.com</item>
    <item name="apiKey" access="protected" required="true"/>
  </config>
  <operations test="getTicket">
    <operation id="getTicket" name="Get a ticket">
      <request method="GET" url="{url}/tickets/:ticketId">
        <params>
          <param name="ticketId" in="path" type="integer" format="int64">1</param>
        </params>
        <headers>
          <header name="X-Api-Key">{apiKey}</header>
        </headers>
      </request>
      <responses>
        <response status="200">
          <body contentType="application/json">
            <field name="id" type="integer" format="int64"/>
            <field name="labels" type="array"><items type="string"/></field>
          </body>
          <errorIf path="body.$.error" exists="true"/>
          <errorIf contains="Invalid session"/>
        </response>
      </responses>
    </operation>
    <operation id="createTicket" name="Create a ticket">
      <request method="POST" url="{url}/tickets">
        <body contentType="application/json">
          <field name="subject" type="string" required="true"/>
          <field name="priority" type="integer">3</field>
        </body>
      </request>
      <responses>
        <response status="201"/>
      </responses>
    </operation>
  </operations>
</invoker>
```

```json
{
  "formatVersion": 1,
  "name": "Example Desk",
  "config": [
    { "name": "url", "access": "public", "required": true, "value": "https://desk.example.com" },
    { "name": "apiKey", "access": "protected", "required": true }
  ],
  "test": "getTicket",
  "operations": [
    { "id": "getTicket", "name": "Get a ticket", "request": { ... },
      "responses": [ { "status": "200", "schema": { ... }, "body": { "id": null, "labels": [ null ] }, ... } ] },
    {
      "id": "createTicket",
      "name": "Create a ticket",
      "request": {
        "method": "POST",
        "url": "{url}/tickets",
        "schema": {
          "contentType": "application/json",
          "fields": [
            { "name": "subject", "type": "string", "required": true },
            { "name": "priority", "type": "integer", "value": 3 }
          ]
        },
        "body": { "subject": null, "priority": 3 }
      },
      "responses": [ { "status": "201" } ]
    }
  ]
}
```

The **check endpoint** `POST /api/invokers/check` takes 1 XML file and reads no tenant document. Its response is the **check result**.

- An **invoker** has the root element `invoker` with the attribute `formatVersion` (only `1`). Its child elements are a name, `config`, `operations` and an optional description, hint, license text and list of tags. The name has 1 to 100 characters and no control character. Without `formatVersion`, the file is an old invoker file (invokers-legacy-format spec).
- An **ID** has 1 to 100 characters. It starts with an ASCII letter and has only ASCII letters, digits, `_` and `-` (assumption).
- An **item** of `config` is a text value of a connector. It has a name, an **access** and, if it is not private, a **required flag**. The REST API gives only the value of a public item:
  1. `public`: the connector form shows the value. Only it has a default value, the element text.
  2. `protected`: the connector form shows an empty field.
  3. `private`: the connector form does not show the item.
- An optional **type** is `string`, `integer`, `number`, `boolean`, `object` or `array`. `nullable="true"` permits null. A number has 1000 characters or less.
- The attribute `format` makes a type more exact, and `binary` marks a file of a multipart body. In a body, only a field of a multipart body has the format `binary`. Its values come from OpenAPI 3.0 and JSON Schema 2020-12, for the same types, without `password`.
- An **operation** has an ID, a name, an optional description, a request and the responses. The optional attribute `test` of `operations` gives the **test operation**. A connector test executes it without input, so each of its required parameters, headers and fields has a default value. A required `object` or `array` field gets its value from its child fields and its `items`.
- A **request** has an HTTP method, a URL without a query string, parameters, headers and an optional body. The methods are `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `HEAD` and `OPTIONS`.
- A **parameter** has a name, a place (`path` or `query`), a type, a `format`, a required flag and an optional default value. A path parameter is always required. It occurs as `:name` in the path of the URL, and each `:name` names a path parameter. Its name is an ID without `-`. An `array` parameter has `items`. Only it has `style` and `explode` of OpenAPI 3.0: `matrix`, `label` or `simple` in the path, `form`, `spaceDelimited` or `pipeDelimited` in the query.
- A **header** has a name that is not case-sensitive and an optional value. Without a value, the workflow gives it, and `required="true"` makes this necessary. A request has no header `Content-Type`. The name of a request header has only ASCII letters, digits and the characters ``!#$%&'*+-.^_`|~``. The text of its value around the placeholders has only characters of ISO-8859-1, and no control character other than the tab. Thus it has no line break.
- A **placeholder** `{name}` names an item of `config`. An item name has no `{`, `}` or space and does not start with `#`. `\{` and `\:` give the characters `{` and `:`. Placeholders can occur in the URL, a header value and the default value of a parameter or a field. An `integer`, `number` or `boolean` default value can be 1 placeholder (a JSON string).
- A **body** has a media type (`contentType`) with a type and a subtype, without a wildcard and without a control character other than the tab. The media type of a request has only characters of ISO-8859-1. The media type sets the header `Content-Type` and the kind:
  1. JSON: `application/json` and each `+json` type. XML: `application/xml`, `text/xml` and each `+xml` type.
  2. Form: `application/x-www-form-urlencoded`. Multipart: `multipart/form-data`.
  3. Text or binary: each other media type. These bodies have no type, no fields and no items. The rules of the fields do not apply to them, or to a body with an incorrect media type.
  4. The other kinds have fields, with the type `object` (the default) or `array` with `items`. An XML body has 1 top-level field, the root element. The root element is not an attribute, not `#text` and not an array.
  5. A **GraphQL body** is a JSON body with `graphql="true"`. Only a JSON body has the attribute `graphql`, also with the value `false`. The top-level field `query` holds the query text, without placeholders. It has the type `string` or no type.
- A **field** has a name, a type, a `format`, required and nullable flags and an optional default value. The fields help the workflow editor. Core compares no real data with them, and a workflow can use other data. Only an `object` or an `array` field has child fields, and only an `array` field has `items`. An `array` field always has `items`, the shape of each element, and **indexed fields**:
  1. An indexed field has an **index** in place of a name. The indexes start at 0 and have no gap and no repeat. Then `items` is the shape of the elements after them.
  2. Only an array has indexed fields, and an array has no other fields.
  3. In an XML body, each field has a name, also an indexed field. 2 indexed fields of 1 array can have the same name. Only an XML body has attributes and namespaces with a prefix.
  4. In an XML body, a name is an XML name with an optional prefix, `@` and such a name, or `#text`. An attribute and `#text` have the type `string`, `integer`, `number` or `boolean`. In the other bodies, these names are usual names.
- A **response** has a status, headers and a body. A status is an HTTP status code from 100 to 599, a range from `1XX` to `5XX` or `default`. The most exact status applies. A status in `2XX` is a **success status**. Other statuses are errors and need no response.
- Only a response for a success status or `default` has **error conditions** (`errorIf`). An error condition marks the response as an error. It has `exists` or `equals` with a path, or `contains`. `contains` examines the text at the path, or of the full body without a path.
- A **path** is `body.$` or `header.$` and a JSONPath of the Jayway dialect after the `$`:
  1. `body.$` is the response body. `header.$` is the response headers, with names that are not case-sensitive.
  2. `header.$.cookies` gives the name=value pairs of all `Set-Cookie` headers, with `; ` between them. `header.$.cookies.NAME` gives 1 cookie.
  3. A path has 500 characters or less.
  4. A path has no text `=~`, also in a quoted value, and no white space at the end.

## Acceptance criteria

### The check

- **IVF-01** Given a valid invoker file, when core examines it, then the check result must show that the file is valid.
  1. It holds the JSON form.
  2. Core keeps nothing and sends no API request.
  3. No application log line holds its content.
- **IVF-02** Given an invoker file with errors, when core examines it, then the check result must list each error.
  1. The status code is 200.
  2. Each error has its line number, element path, error code and fixed message.
  3. 100 errors or less.
  4. A syntax error gives 1 error.

### The rules of the invoker format

An incorrect part breaks a rule of its term. A file with IVF-03 errors gets no other errors.

- **IVF-03** Given an incorrect file structure, when core examines it, then the check result must name each error.
  1. An unknown or repeated part.
  2. No mandatory element or attribute.
  3. A value outside its type, fixed list or `int32`/`int64` range.
  4. Equal names, IDs or statuses on 1 level. The indexed fields of 1 array can have equal names, and 2 refusal rules can have equal statuses.
- **IVF-04** Given an incorrect ID, item, placeholder or URL, when core examines it, then the check result must name each error.
- **IVF-10** Given an incorrect parameter or header, when core examines the file, then the check result must name each error.
- **IVF-06** Given an incorrect body or field, when core examines the file, then the check result must name each error.
- **IVF-07** Given an incorrect response, error condition or path, when core examines it, then the check result must name each error.
- **IVF-08** Given an incorrect test operation, when core examines the file, then the check result must name the error.

### The security of the check

- **IVF-09** Given a file with a document type definition, when core examines it, then the check result must name the error.
  1. Core reads no external entity or resource.
  2. A file larger than the limit `invokers.max-size-mb` gets the status code 413.
  3. XML deeper than 64 levels is an error.

## Out of scope
- The upload, storage and download of an invoker, and its invoker key.
- The owner, ACL and icon of an invoker, and the Service Portal invokers.
- The elements `authentication` and `pagination`, and the values of private items.
- The element `tooManyRequests` with its refusal rules (connectors-limits spec). Its element `response` is not a response of this spec.
- The connector test and the execution of an operation.

## Decisions that apply
Decisions 6, 13, 18, 19, 22 and 37.

## Open questions
1. Which RBAC role does the check endpoint need? None, a session JWT is sufficient (assumption).
