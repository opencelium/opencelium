# Invoker format: the plan

## Approach
1 description of the invoker format gives each element, attribute, type and fixed list. An XML parser in core reads the file in 1 pass. It refuses a document type definition, counts the depth and keeps the line number and the element path of each part. It makes the invoker model, and the description gives the rules of IVF-03. Then 1 rule set for each term (IVF-04 to IVF-08, IVF-10) examines the model. A rule reports an error against a part of the model, and the parser gives the position of that part. The check result holds the JSON form of a valid file, or 100 errors or less with fixed messages. The path dialect is in `execution`, so the check and the engine read a path in the same way.

## Modules and packages

- `common.invoker`: the invoker model, the description of the format, the XSD file and the JSON schema. Also the value types of a placeholder text and of a typed value. The engine executes the model later, so it is a descriptor of section 3.2. The description and the 2 files are the contract of the format, so they go to the lower module.
- `execution.path`, a new block of section 3.3: the path dialect. It parses a path `body.$` or `header.$` with Jayway JsonPath and refuses each feature outside the dialect.
  - Not in `common`: Jayway JsonPath brings json-smart.
  - Not in `core`: a worker has no `core` (decision 3).
- `core.invoker`, a new feature package: the endpoint, the XML parser, the rule sets, the error codes, the JSON form and the setting. The sample body is a part of the JSON form. Only the workflow editor reads it, and the engine sends no sample body. The feature declaration names `config` and `settings` (decision 36).
- The check reads no tenant document and dispatches nothing, so the 2 deployment shapes behave the same.

The task cut has 3 seams:
1. The endpoint with the XML parser and the parser security.
2. The description with the model and the JSON form.
3. The rule set of each term.

## Decisions

1. **The body of the JSON form.** What do `schema` and `body` hold? Options: (a) `schema` and a sample `body` in each request and response; (b) a response keeps `body` for its description. Recommended: (a). The workflow editor then clicks a path in the sample of each body, and 1 type describes each body. The XML form keeps the element `body`. Rule 5 of the spec gives this.
2. **The JSONPath dialect.** The engine later evaluates the paths of uploaded files on shared workers. The filter `=~` runs a regular expression of the file without a time limit, and 1 pattern such as `(a+)+$` holds a CPU. Options: (a) no filter `=~` in `formatVersion` 1, (b) the full Jayway dialect. Recommended: (a). A later version can add a feature without a broken file, but a removed feature breaks files. The path rule of the spec gives this.
3. **The version rule of the format.** No decision says which change needs a new `formatVersion`, but 2 specs add elements to version 1. Options: (a) close it in record 37, (b) an open-list entry of section 7. Recommended: (a), with this rule:
   - A new optional element or attribute keeps the version.
   - A change that refuses a valid file, or that changes its meaning, gets a new version.
   - Core converts a file of an earlier version at the check and at the upload.
   - The invokers-authentication spec and the invokers-pagination spec complete version 1. The rule applies to each change after them.

   The cost: an earlier core refuses a later optional element as an unknown element.
4. **The form of the request.** Options: (a) the body of the request is the file; (b) a multipart request, the same as the upload. Recommended: (a). The bootstrap properties `spring.servlet.multipart.*` limit a multipart request, and an operator can move them. Their default of 1 MB refuses a valid file. A body that the feature reads has only the limit of IVF-09, as in the settings API. The cost: the frontend sends the check and the upload in 2 forms.
5. **The examination of the structure.** Options: (a) the XSD validator of the JDK; (b) the description of the format, equal to the XSD file. Recommended: (b).
   - The messages of the XSD validator hold values of the file and have no stable code.
   - XSD 1.0 cannot give child elements in any order with a count, so the code must find these errors again.
   - With (b), 1 source gives the structure and the 2 files. The XSD file is less strict than the check.
6. **The error codes of the check result.** Decision 19 puts the codes of an error response into the plan. The check result is not an error response, and the frontend reads its codes for the life of the format. Options: (a) the plan, (b) the spec, (c) 1 list in `core.invoker`. Recommended: (c), with 1 fixed message for each code. A test stops the build when a code goes away.

## Interfaces and contracts

- **The invoker model:** 1 record for each term of the spec, with the names of the JSON form. A typed number keeps its exact value as a decimal type. The model holds no line number and no sample body. It holds a path as text, because `common` cannot use `execution.path`. No name of the format has a secret word of decision 25.
- **The description of the format:** the attributes of each element with their types, and its child elements with their counts.
- **The path dialect:** a value type of 1 path. Its constructor refuses a path outside the dialect. `execution` gets `com.jayway.jsonpath:json-path` without a version: the BOM of Spring Boot pins 2.10.0 and json-smart 2.6.0, both Apache 2.0. Version 2.9.0 repaired CVE-2023-51074, a stack overflow at the parse of a path. The task that adds the dependency examines the known vulnerabilities again.
- **The check:** 1 service gives the check result of the bytes of 1 file. It has no repository and no client, so it keeps nothing and sends no request. The XML form gives the line number and the element path of an error. The JSON form of the invokers-edit spec gives the JSONPath.
- **The endpoint:** `POST /api/invokers/check` with the file as the body, media type `application/xml` or `text/xml`. A session JWT is sufficient, as open question 1 of the spec assumes (decision 18).
- **The check result,** status code 200:

```json
{ "valid": true, "invoker": { "formatVersion": 1, "name": "Example Desk", "config": [], "operations": [] } }
{ "valid": false, "errors": [ { "line": 12, "path": "/invoker/operations/operation[2]/@id", "code": "...", "message": "..." } ] }
```

- **The element path** has the XPath form, as in the example of the invokers spec. A position from 1 marks an element of a list, and `@name` marks an attribute. A syntax error has the path of the last element that the parser opened.
- **A file without `formatVersion`** gets 1 error of a missing mandatory attribute at `/invoker/@formatVersion`, and the check stops. The invokers-legacy-format feature replaces this result with the conversion.
- **The error responses** have the problem-details form with the field `code` (decision 19):

| Status code | Error code | Cause |
|---|---|---|
| 413 | `invoker-too-large` | The body is larger than `invokers.max-size-mb`. |
| 415 | `unsupported-media-type` | The media type is not `application/xml` or `text/xml`. |
| 500 | `check-failed` | An unexpected error of the check. No value of the file goes into the response or a log line. |

- **The 413** comes from the header `Content-Length` before the read, or from the read without a length. 1 MB is 1,048,576 bytes, as in the icons spec.
- **The setting** `invokers.max-size-mb`: the invokers-edit spec gives its key, default, rule and owner (decision 20). It is not necessary before the database and gives no access, so it is a runtime setting (decision 13). The check is its first reader, so `core.invoker` declares it (decision 24) and reads it at each check. No bootstrap property.
- **The JSON schema** marks each field `body` as read-only.
- **The record:** decisions 1, 2, 3 and 6 are candidates for section 7. So are the rule of the fields, the contracts of `common.invoker`, the path dialect and the setting. The architect agent drafts them as 1 record, number 37. The last task adds the record, the format rows of sections 3.2, 3.3 and 3.4, and an open-list entry for the placeholder and OCEL.

## Test strategy

Each rule and each kind of the sample body has a unit test. `common` and `execution` have only unit tests.

| Criterion | Tests |
|---|---|
| IVF-01 | Unit: the example of the spec and 1 file with each construct give `valid` and the JSON form of an expected file. Slice: 200 and the form. Full application: a marker value in each part of a file goes into no log line, and no collection is new. |
| IVF-02 | Unit: a syntax error gives 1 error with its line number, and 150 errors give 100. Slice: 200 with errors. |
| IVF-03, IVF-04, IVF-10, IVF-06, IVF-07, IVF-08 | Unit: 1 file for each error code, with its line number and element path. For each criterion, 1 file with 2 errors gives the 2 errors. The test of an unknown element uses no `authentication` and no `pagination`. |
| IVF-09 | Unit: a document type definition with an internal entity, an external entity to a marker file, and an external DTD at a local port that gets no connection. Depth 64 is valid, and depth 65 is an error. Slice: 413 with and without `Content-Length`, 415 and 500. Full application: 413 after a change of the limit through the settings API. |

- **The path dialect:** unit tests of the refused features, and of 10,000 nested brackets that give an error and no stack overflow.
- **The 2 files:** a unit test derives them from the description and compares them with the files in the repository. It also compares each record with its element.
- **The fixture:** `core.testsupport.fixture` gets the invoker files, from the example of the spec.

## Risks

| Risk | How the plan handles it |
|---|---|
| A message of the XML parser or of Jayway JsonPath holds a value of the file, and it goes into the check result or a log line. | The parser and the rule sets take only the line number from such an exception. The handler of `check-failed` logs only the class of the exception. The marker test examines each log line. |
| A file with a document type definition reads a file of the host or opens a connection. | The parser turns off the DTD support and the external entities, and it stops at the DTD event. On JDK 25 the parser reports this event and fetches no external DTD. |
| A large or deep file fills the memory or the stack of core. | The limit applies before the parse, and the parser stops at depth 65. A check holds up to approximately 16 times the file size. Core has no limit of parallel checks, so in the cloud mode 1 tenant can fill the memory of core (accepted risk). |
| A path parse overflows the stack or holds the CPU. | Version 2.10.0 has the repair of CVE-2023-51074, and a test proves it. Decision 2 removes the regular expression. |
| A credential in a header value, a field default or a public item passes the check. | A rule cannot find a secret in free text without wrong results. Only a protected item keeps a credential out of the file (accepted risk). |
| A number above 2^53 loses its exact value in the JavaScript of the frontend. | The frontend must parse the numbers of the JSON form without loss. |
| The placeholder and OCEL have no decided relation (section 3.3). | The placeholder reader knows only `{name}` and the 2 escapes. `{#name}` is an incorrect item name until the invokers-authentication spec permits it. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 has record 37, and the XSD file and the JSON schema are equal to the description of the format.
