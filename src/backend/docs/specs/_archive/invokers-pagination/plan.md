# Invoker pagination: the plan

## Approach
The feature extends the invoker format and its check, and it sends no page request. The format description gets the element `pagination` as an optional child of an operation in `operations`. The invoker model gets the pagination of an operation, so the JSON form shows it (IVP-01). The structure check finds an incorrect place, an unknown paging kind and a pagination without `items` (IVP-02, IVP-03.1). A new rule set of the check examines the attributes of each paging kind, the target and the paths (IVP-03 to IVP-05). The reader of a path in `execution.path` tells if a path is a definite path. A new record of section 7 gives paging its place in the engine, as the spec asks.

## Modules and packages
- `common.invoker`: the invoker model, the format description, the XSD file and the JSON schema. The engine of the connectors spec reads the same model (decision 37). Also the reader of a target: a target is not a path, so it needs no Jayway JsonPath. The engine writes the next value through the same reader.
- `execution.path`: the answer "definite path" of the reader of a path. It must read the JSONPath with Jayway JsonPath, and `common` has no Jayway JsonPath (decision 37). The engine uses the same answer when it writes the page arrays at the `items` path.
- `core.invoker`: the pagination rule set, its error codes and the change of the model builder. The JSON form writes each component of the model, so it gets the pagination without a change.
- `worker`: no change. The feature has no runtime part, so the 2 deployment shapes get the same check from core.

## Decisions

1. **The model of the pagination.** An authentication step and an operation share 1 model, and only an operation has a pagination. 2 tests of the build compare the model and the step with the JSON schema. Options:
   - (a) The operation model gets the pagination. It is always empty for an authentication step, because the structure check refuses a pagination there (IVP-02.1). The 2 tests get 1 exception: the component `pagination` of a step.
   - (b) An authentication step gets its own model without the pagination.

   Recommended: (a). Each rule set of an operation reaches the steps and the operations through 1 walk. With (b), each of these rule sets and the model builder change for 1 component. The exception names 1 component of 1 definition, so it hides no later mistake. Candidate for section 7 of the architecture document; the record of decision 5 holds the high-level part.

2. **The rules in the format description.** The description cannot give a rule that depends on the value of an attribute. Options:
   - (a) The description gives `kind` as a mandatory choice and `items` as a mandatory text. The other 6 attributes are optional texts. The rule set gives the rules of each paging kind.
   - (b) The description gives each attribute as an optional text. The rule set gives each rule.

   Recommended: (a). The description stays the 1 source of the structure (decision 37). The XSD file and the JSON schema get the fixed list of the paging kinds. A file with an unknown paging kind gets only structure errors, as the invokers-format spec says for each structure error. Candidate for section 7 of the architecture document; the record of decision 5 holds the high-level part.

3. **A function in a pagination path.** Jayway JsonPath calls a path with a function, for example `body.$.issues.length()`, a definite path. It also calls a list of names at the end of a path definite. The spec refuses the list of names. Options:
   - (a) A definite path has no function.
   - (b) A definite path can have a function.

   Recommended: (a). The engine writes the array elements of all pages at the `items` path, and the result of a function has no place. 1 rule for the 4 paths is easier to learn. Thus the reader of a path gives its own answer. The spec gets 1 sentence for this rule. Candidate for section 7 of the architecture document; the record of decision 5 holds the high-level part.

4. **The parent fields of a `field` target.** A field name can hold the character `.`, and an indexed field of an array has no name. Options:
   - (a) The reader of a target cuts the target at each `.`. Each part names a field with a name, from the body down. A field with `.` in its name, or a field below an indexed field or `items`, cannot be a target.
   - (b) The check tries each cut of the target, so a name with `.` can be a target.

   Recommended: (a). With (b), the target `a.b` can name 2 fields, and the engine must select 1 of them. A request field with `.` in its name is rare, and the error `unknown-target` shows it. The spec gets 1 sentence for this rule. Candidate for section 7 of the architecture document; the record of decision 5 holds the high-level part.

5. **The section 7 record for paging in the engine.** The spec asks for a new decision. 1 operation gives 1 response from more than 1 request. Options:
   - (a) This feature adds the record.
   - (b) The connectors spec adds the record, when the engine sends the page requests.

   Recommended: (a). The check accepts files whose meaning depends on the record, for example the definite `items` path. Candidate for section 7 of the architecture document; the architect agent drafts the record. The record holds the high-level part of decisions 1 to 4, and these rules:
   - Paging is a part of the execution of 1 operation in `execution`. The engine sends the page requests in sequence and gives 1 response.
   - The 2 deployment shapes get paging from the same engine (architecture decision 3). A checkpoint holds the 1 response and no page.
   - Each path of a pagination is a definite path. A next URL has the scheme, the host and the port of the first request.
   - The path `header.$.link.NAME` gives the URL of 1 link in each path of an invoker. This rule is a second exception to the version rule of decision 37.
   - A new open decision: the limit of paging, the number of pages and the size of the result.

## Interfaces and contracts
**The invoker format, `formatVersion` 1.** A new optional element keeps the version (decision 37).
- The `operation` in `operations` gets the optional child element `pagination`, 0 or 1 time. The own description of an authentication step has no `pagination` (decision 1).
- The element `pagination` has no text and no child element. It has the attributes of decision 2: `kind`, `items`, `param`, `header`, `field`, `next`, `total` and `more`.
- The XSD file and the JSON schema change with the description. The build compares them with it.

**The invoker model.** An operation gets the pagination, with 1 component for each attribute. The pagination is empty when the file has none.

**The reader of a path.** A parsed path tells if it is a definite path. A definite path has no `*`, no `..`, no filter and no slice. It also has no list of names or indexes and no function (decision 3). A quoted name, for example `body.$['@odata.nextLink']`, and a negative index are definite. The path `header.$.link.NAME` is a path of the dialect, so the check needs no change for it. Its meaning is the exception to the version rule in the record of decision 5.

**The target.** A `param` target names a parameter of the request with the same name. A `header` target names a header of the request, and the case of the name is not important, as for the names of 2 headers. The reader of a target in `common.invoker` cuts a `field` target into the names of its fields (decision 4). The check and the engine use it.

**The error codes of the check.** The structure check gives these codes:

| Code | Criterion |
|---|---|
| `unknown-element` | IVP-02.1 |
| `repeated-element` | IVP-02.2 |
| `invalid-value` | IVP-03.1 |
| `missing-attribute` | IVP-03.3, for `kind` and `items` |

The new codes of the rule set:

| Code | Criterion |
|---|---|
| `pagination-attribute-not-allowed` | IVP-03.2 |
| `missing-target`, `missing-next` | IVP-03.3 |
| `extra-target` | IVP-03.4, 1 error at each target after the first |
| `unknown-target` | IVP-04.1 |
| `target-not-query` | IVP-04.2 |
| `invalid-start-value` | IVP-04.3 |
| `indefinite-path` | IVP-05.2 |
| `items-not-body-path` | IVP-05.3 |

The rule set also uses the code `invalid-path` for IVP-05.1. A path with the error `invalid-path` gets no other path error.

**Not changed.** The endpoint `POST /api/invokers/check`, its permission, its error form, the setting `invokers.max-size-mb`, the dependencies and the feature declaration of `core.invoker`. No new setting, secret or bootstrap property.

## Test strategy
- IVP-01: unit tests in `common` compare the XSD file and the JSON schema with the description. The comparison of the model with the JSON schema gets the exception of decision 1. Unit tests through the check-run helper of `core.invoker` give the JSON form of each example of the spec. Each example goes into an operation that has its target. The `@WebMvcTest` slice test of the check endpoint gets 1 file with a pagination.
- IVP-02: unit tests through the check-run helper: a pagination in an authentication step, in a request and in `operations`, and 2 paginations in 1 operation.
- IVP-03: unit tests for each paging kind with each attribute that it does not permit, and without each necessary attribute. A pagination with 2 targets and with 3 targets.
- IVP-04: unit tests for these cases:
  - an unknown parameter, header and field, and a request without a body
  - a path parameter as a `param` target
  - the types `string` and `number`, and the default values `-1`, `1.5`, `{start}` and none
  - a header target in a different case, and the target `variables.after` of a GraphQL body
  - a field with `.` in its name, and a field below `items` (decision 4)
- The reader of a target gets the cases of decision 4 in unit tests in `common`.
- IVP-05: unit tests in `execution` for the answer "definite path", for each form that the spec refuses and for a function. Unit tests in `core` for each sub-item, and an `items` path that starts with `header.$`.
- No new full-application test: the check keeps no data. The integration test of the check endpoint stays green.
- The fixture: the example invoker file of the check tests, with a `pagination` element. The feature uses no fake of `testsupport`.

## Risks
| Risk | How the plan handles it |
|---|---|
| Jayway JsonPath calls a function and a list of names definite, so a path that names more than 1 place passes the check. | Decision 3. The reader of a path gives its own answer, with a test for each refused form. |
| The examples of the spec show only the element `pagination`. An example without its operation does not pass the check. | The tests put each example into an operation that has its target. The GraphQL example gets a body with the fields `variables` and `after`. |
| The path `header.$.link` of an error condition reads the text of the `Link` header, and `header.$.link.next` reads a URL. The engine must give the 2 forms. | The connectors spec decides the form of the headers for the engine. The check examines only the dialect of a path. |
| A file of 10 MB has many operations with deep fields, and a search through the full field tree of each operation is slow. | The check follows only the names of the target, from the body down. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 of the architecture document has the record of decision 5, and the open list has the limit of paging. Section 3.3 says that the reader of a path tells if a path is a definite path.
- The spec has the sentences of decisions 3 and 4.
- The check of each example of the spec, in an operation with its target, gives a valid result with its JSON form.
