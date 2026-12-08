# Invoker authentication: the plan

## Approach
The feature extends the invoker format and its check, and it runs nothing. The format description gets the element `authentication`, and the item gets the attributes `encode` and `lifetime`. The invoker model gets the list of the authentication steps, with the same model as an operation. Thus the JSON form shows the steps and the text of each private item (IVA-01). Each rule set of an operation also examines each authentication step. A step-reference reader in `execution.path` reads the text `{#stepId.path}` and its path. New rule sets of the check examine the item kinds, the step references, the reference cycles and the authentication steps (IVA-02 to IVA-05).

## Modules and packages
- `common.invoker`: the invoker model, the format description, the XSD file, the JSON schema and the placeholder reader. The engine of the connectors spec reads the same model (decision 37).
- `execution.path`: the step-reference reader, next to the reader of a path. It must know the quotes of the path dialect (decision 2), and `common` has no Jayway JsonPath. The check and the engine use it, as the check uses the reader of a path for an error condition.
- `core.invoker`: the rule sets of IVA-02 to IVA-05, the new error codes and the change of the operation rule sets. The structure check and the element paths find a description by its parent element (decision 1). The rule for the required parameters, headers and fields of the test operation serves the authentication steps too (IVA-05).
- `worker`: no change. The feature has no runtime part, so the 2 deployment shapes get the same check from core.

## Decisions

1. **The name of an authentication step in the format description.** The description knows an element by its name alone. Only the name of a step is optional. Options:
   - (a) The description knows an element by its parent element and its name. The `operation` in `authentication` gets its own description, and the XSD file and the JSON schema get 2 operation types.
   - (b) The description has 1 `operation` with an optional name. A rule set reports an operation of `operations` without a name with the code `missing-attribute`, at the same element path.

   Recommended: (a). The description stays the 1 source of the structure (decision 37). A missing name stays a structure error, so a file with a structure error gets no other errors, as the invokers-format spec says. The pagination spec adds a second difference: a step has no `pagination`. With (b), each difference moves from the description into a rule set. The cost: the description, the 2 file generators, the structure check and the element paths change.

2. **The end of a step reference.** A JSONPath can hold a brace in a quoted name or in a filter, for example `body.$['a}b']`. Options:
   - (a) The step reference is the full text: it starts with `{#` and ends at the last character.
   - (b) The step reference ends at the brace that closes its opening brace. The reader counts the braces outside a quoted text of the path.

   Recommended: (b). With (a), the text `{#a.body.$.x}{#b.body.$.y}` gets the error of an incorrect path, and not the error of IVA-03.3. With (b), each error of IVA-03 is exact. The rule of (b) is a rule of the format, so the spec gets 1 sentence for it. The reader must know the quotes of the path dialect, so it is in `execution.path` (decision 37).

3. **The place of the reference graph.** The check finds the reference cycles in a graph of the items and the authentication steps. Options:
   - (a) `core.invoker`, as a rule set of the check.
   - (b) `execution`, so that the engine of the connectors spec gets the order of the steps from it.

   Recommended: (a). The check finds each cycle of the full file. The engine must find the steps of 1 request and their order at runtime, and that is a different question. The 2 questions share only the 2 readers, in `common.invoker` and `execution.path`. A shared graph with 1 user is an abstraction without a reason.

4. **The step reference and the open decision on OCEL.** An open decision is about the relation of the placeholder of an invoker and OCEL. Until its answer, it permits only the form `{name}`. Options:
   - (a) The open decision stays open. A new record of section 7 adds the step reference as a second form until that decision.
   - (b) The new record closes the open decision. A placeholder and a step reference are not OCEL. The engine replaces them before the Request Builder.

   Recommended: (a). OCEL belongs to the workflows spec, and this feature runs nothing, so it has no facts for the answer. Candidate for section 7 of the architecture document; the architect agent drafts the record. The record also holds 2 rules that the spec asks for:
   - The values of the private items go through `config` only.
   - The step references give the order of the authentication steps.

   The record also says that the text of an item is not a secret. Thus an invoker file is not a place for a credential (decision 13). A worker has no state (decision 9). Thus a new open decision asks which building block keeps the value of a step item for its `lifetime`.

5. **The version of the format after the new item rules.** 2 rules refuse files that the check accepts at this time:
   - a private item without a text (IVA-02.1)
   - a placeholder in the default value of an asked item (IVA-02.2)

   Decision 37 gives a new version to such a change. Options:
   - (a) `formatVersion` 2, with a conversion of version 1.
   - (b) The rules are part of version 1, as 1 exception to the version rule of decision 37.
   - (c) A spec change: the 2 rules go away.

   Recommended: (b). A conversion cannot give a text to a private item. The escapes `\{` and `\:` also apply in the text of an item, so an author can write a literal brace. The spec gets 1 sentence for this third effect. Core keeps no invoker at this time, because the upload is a later feature, so no kept file breaks. Candidate for section 7 of the architecture document; the record of decision 4 holds the exception.

## Interfaces and contracts
**The invoker format, `formatVersion` 1.** A new optional element keeps the version (decision 37). The new item rules keep it too (decision 5).
- The element `invoker` gets the optional child element `authentication`, with 1 or more `operation` elements.
- The description knows an element by its parent element and its name. The `operation` in `authentication` has an optional `name` (decision 1).
- The element `item` gets the attribute `encode`, with the fixed list `base64`, and the attribute `lifetime`.
- `lifetime` holds a whole number or a text. The description gets 1 attribute kind for this value. The XSD file gives it as a text, and the JSON schema gives it as an integer or a string.
- The XSD file and the JSON schema change with the description. The build compares them with it.

**The invoker model.** The invoker gets the list `authentication` of operations. The item gets `encode` and `lifetime`. The model holds `lifetime` as a number or a text, as it holds the default value of a parameter. The text of an item record shows no content of `lifetime` and `value`.

**The 2 readers.**
- The placeholder reader of `common.invoker` gives 1 more result: the text has a step reference. An escaped `\{` is never the start of a step reference.
- The step-reference reader of `execution.path` gives the step ID and the path, or a refusal without a part of the text (decision 2). The model holds the step reference as text (decision 37).

**The error codes of the check.** The new codes:

| Code | Criterion |
|---|---|
| `missing-item-text` | IVA-02.1 |
| `item-reference-not-allowed` | IVA-02.2 |
| `encode-not-allowed` | IVA-02.3 |
| `lifetime-not-allowed`, `invalid-lifetime` | IVA-02.4 |
| `step-reference-not-allowed` | IVA-03.1 |
| `unknown-step` | IVA-03.2 |
| `extra-step-item-text`, `invalid-step-reference` | IVA-03.3 and a step reference without a closing brace, a step ID or a path |
| `reference-cycle` | IVA-04, 1 error at each item of a cycle |
| `unused-step` | IVA-05.1 |
| `missing-step-default` | IVA-05.2 |
| `step-id-in-use` | IVA-05.3 |

The check also uses the codes `invalid-path`, `invalid-placeholder`, `unknown-item`, `invalid-value`, `duplicate-value`, `invalid-id` and `missing-attribute` in the steps and in the items. The rule "only a public item has a default value" applies to a protected item only.

**Not changed.** The endpoint `POST /api/invokers/check`, its permission, its error form, the setting `invokers.max-size-mb`, the dependencies and the feature declaration of `core.invoker`. No new setting, secret or bootstrap property.

## Test strategy
- IVA-01: unit tests in `common` compare the XSD file and the JSON schema with the description. Unit tests through the check-run helper of `core.invoker` give the JSON form of a file with 2 steps. A `@WebMvcTest` slice test of the check endpoint gives the same JSON form. For IVA-01.2, the URL of each step points to a local HTTP server of the JDK, and the test expects 0 requests.
- IVA-02 and IVA-03: unit tests for the 2 readers in their modules. The cases: escapes, quoted braces, a brace in a filter, a text of 1 MB. Unit tests in `core` for each sub-item through the check-run helper.
- IVA-04: unit tests for these cases:
  - an item that names itself
  - a chain of computed items and a cycle through a step
  - 2 cycles with a shared item
  - a chain of 100,000 items, without a stack overflow
- IVA-05: unit tests for each sub-item.
- Each rule set of an operation gets 1 test with the error in an authentication step.
- No new full-application test: the check keeps no data. The existing integration test of the check endpoint stays green.
- The fixture: the example invoker file of the check tests, with an `authentication` element. The feature uses no fake of `testsupport`.

## Risks
| Risk | How the plan handles it |
|---|---|
| A rule set does not examine the steps, so an incorrect step passes the check. | The operations and the steps go to each rule set through 1 walk. Each rule set has a test with the error in a step. |
| A file of 10 MB has many items and references. A recursive search for cycles overflows the stack, and a slow search blocks a request thread. | The search is iterative, and its time grows linearly with the items and the references. A test uses 100,000 items. |
| A JSONPath with a brace cuts a step reference at the wrong place. | Decision 2. Tests with quoted braces and with a brace in a filter. |
| A private item text that is a credential goes to each OpenCelium user who can view the invoker. | The record of decision 4 says that an invoker file is not a place for a credential. An operation header with a literal token has the same risk. Error messages and logs hold no text of an item. |
| The example of the spec has 2 operations without `responses`: `method-A` and `getUsers`. The check refuses the example. | The spec follows its rule: a step follows each rule of an operation except the name. The example gets a `responses` element in the 2 operations. |
| The pagination feature changes the same rule sets and the same description. | The pagination plan starts after this feature closes. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 of the architecture document has the record of decisions 4 and 5. The open decision on OCEL names the step reference, and the open list has the place of the value of a step item.
- The writing guide has the technical names "brace" and "escape".
- The check of the example file of the spec gives a valid result with its JSON form.
