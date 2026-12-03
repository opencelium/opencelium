# Invoker format

## User story
As an OpenCelium user who writes invoker files, I want 1 strict invoker format and a check of a file, so that I find each error before an upload.

## Context
An invoker describes an external API: the data that a connector must have, the authentication methods and the operations. The invoker files of OpenCelium 5 have different placeholder forms, credentials in hand-written headers and no strict types. This feature gives 1 strict format for the upload, the connectors and the workflows. Sections 3.2, 6.1 and 6.4 of the architecture document apply.

## Scope
The feature defines the invoker format and the check endpoint. The format has 1 model in 2 forms with the same names:

- The **XML form** is for the files that an OpenCelium user uploads and downloads.
- The **JSON form** is for the REST API and the frontend.

An attribute or a child element becomes a JSON field with the same name. A list element becomes a JSON array. A value gets the JSON type of its type. The child elements of an XML element can be in any order. The XML form has no namespace, because `formatVersion` gives the version. The XSD file and the JSON schema of the format are in the repository. An example of the 2 forms:

```xml
<invoker formatVersion="1">
  <name>example</name>
  <requiredData>
    <item name="url" type="string" secret="false"/>
  </requiredData>
  <authentication>...</authentication>
  <operations>...</operations>
</invoker>
```

```json
{
  "formatVersion": 1,
  "name": "example",
  "requiredData": [
    { "name": "url", "type": "string", "secret": false }
  ],
  "authentication": [ ... ],
  "operations": [ ... ]
}
```

The **check endpoint** `POST /api/invokers/check` takes 1 XML file. The **check result** is its response. Each OpenCelium user with a session JWT can use it. The check reads and writes no tenant document.

The terms of this specification:

- An **invoker** has these parts:
  1. The root element `invoker` with the attribute `formatVersion`. The only version is `1`.
  2. A name of 1 to 100 characters without a control character, an optional description and an optional license text.
  3. The **required data**: the items that a connector gives, for example a URL.
  4. 1 or more authentication methods.
  5. 1 or more operations.
- An **item** has a name, a type, a **secret flag** and an optional default value. A **secret item** is an item with the secret flag.
- An **authentication method** tells the engine how to add the credentials to a request. It has a name, a title, a kind and its own items. The first method is the default. The kinds:
  1. `none`: no credentials.
  2. `basic`: an API username and an API password in the header `Authorization`.
  3. `bearer`: a token in the header `Authorization`.
  4. `apiKey`: an API key in a named header or query parameter.
  5. `oauth2ClientCredentials`: the client-credentials flow of OAuth2. It has a token URL, a client ID, a client secret, optional scopes and optional token parameters. The client secret goes in the header `Authorization` or in the form body.
  6. `login`: a request to the external API that returns a token. It names the place of the token: a response field, a response header or the full body. It gives the lifetime as a response field or in seconds, and the header for the token.
- A **credential** is a value of an authentication method that gives access: an API password, a token, an API key or a client secret.
- An **operation** has a name, an optional description, a request and a response. A connector test executes the **test operation** without input from a workflow.
- A **request** has an HTTP method (`GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `HEAD` or `OPTIONS`), a URL and an optional body. It also has these lists:
  1. The **path parameters**, each with a name and a type.
  2. The **query parameters**, each with a name, a type, a required flag and an optional default value.
  3. The headers, each with a name and a value. A header name is not case-sensitive.
- A **placeholder** has the form `{name}`. The name starts with a letter and has only letters, digits and `_`.
  1. A placeholder can occur in a URL, a query value, a header value, a field default and an authentication method.
  2. In an operation, it names an item of the required data or a path parameter.
  3. In an authentication method, it names an item of the required data or of that method.
- A **body** has 1 kind: `json`, `xml`, `text`, `form`, `multipart`, `binary` or `graphql`. The kind sets the header `Content-Type`. A body can give a more exact media type, for example `application/merge-patch+json`.
  1. A `json`, `xml`, `form` or `multipart` body has a list of fields. A field has a name, a type, optional child fields and an optional default value.
  2. An `xml` field is an element, an attribute or the text of its parent element. It can have a namespace.
  3. A `graphql` body has the query text and its variables as fields.
  4. A `text` or `binary` body has no fields.
- A **type** is `string`, `integer`, `number`, `boolean`, `object`, `array` or `binary`. Only `object` and `array` have child fields. A `binary` field is a file in a `multipart` body. An item and a parameter have no `object`, `array` or `binary` type.
- A **response** has 1 or more **success statuses**, the failure rules, the headers and the body. A status is an HTTP status code from 100 to 599.
- A **failure rule** has a status and an optional **body condition**: a response field that exists or that has a given value. A response is a success when its status is a success status and no failure rule agrees.

## Acceptance criteria

### The check

- **IVF-01** Given a valid invoker file, when core examines it, then the check result must show that the file is valid.
  1. It holds the JSON form.
  2. Core keeps nothing and sends no API request.
  3. For each file, no application log line holds its content.
- **IVF-02** Given an invoker file with errors, when core examines it, then the check result must list each error.
  1. The status code is 200.
  2. Each error has its line number, path, error code and fixed message.
  3. 100 errors or less.
  4. An XML syntax error gives 1 error.

### The rules of the format

- **IVF-03** Given an incorrect file structure, when core examines it, then the check result must name each error.
  1. An unknown version, type, element or attribute.
  2. No mandatory element or attribute.
  3. A value of another type.
  4. The same name 2 times on 1 level.
- **IVF-04** Given an operation with incorrect placeholders, when core examines the file, then the check result must name the error.
  1. Each placeholder names exactly 1 item or path parameter.
  2. The URL holds each path parameter as a placeholder.
  3. The URL has no query string.
- **IVF-05** Given an incorrect authentication method, when core examines it, then the check result must name the error.
  1. Each credential is a placeholder of a secret item.
  2. Secret items have no default.
  3. No method item has a required-data name.
  4. An operation sets no header of a method.
- **IVF-06** Given an incorrect body, when core examines the file, then the check result must name the error.
  1. Only a body kind with fields has fields.
  2. Only an `xml` body has attributes, text fields and namespaces.
  3. A request has no header `Content-Type`.
- **IVF-07** Given an operation with an incorrect response, when core examines it, then the check result must name the error.
  1. Each operation has 1 or more success statuses.
  2. A failure rule for a success status has a body condition.
- **IVF-08** Given an invoker without exactly 1 test operation, when core examines it, then the check result must name the error.
  1. The test operation has no path parameter.
  2. Each required query parameter of the test operation has a default.

### The security of the check

- **IVF-09** Given a file with a document type definition, when core examines it, then the check result must name the error.
  1. Core reads no external entity or resource.
  2. A file larger than 2 MB gets the status code 413.
  3. XML deeper than 64 levels is an error.

## Out of scope
- The upload, the storage and the download of an invoker, and its unique name in a tenant.
- The check of the JSON form, and a change through the REST API.
- The conversion of an old invoker file.
- The owner, the ACL and the icon of an invoker, and the invokers of the Service Portal.
- The selection of an authentication method in a connector, and the connector test.
- The execution of an operation: the credentials, the token refresh and the failure rules at runtime.
- The other flows of OAuth2. The authorization-code flow must have a step in the browser and a refresh token for each connector.

## Decisions that apply
Decisions 6, 13, 18, 19 and 22 of the architecture document.

A new decision is necessary for the invoker format. The architect agent drafts it.

## Open questions
1. Which RBAC role must an OpenCelium user have to use the check endpoint? Assumption until the answer comes: each OpenCelium user with a session JWT (assumption).
