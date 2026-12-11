# Invoker legacy format: the plan

## Approach
The converter is a new part of the invoker feature in core. It reads the element tree of an old invoker file and makes the element tree of an invoker file of `formatVersion` 1, in memory. Each converted element keeps the line number of its old part. The check service sends each old invoker file through the converter and then through the normal check. A second pass of the converter on the model of the converted invoker applies the 2 rules that need the check. They are the removal of a bad pagination (ILF-08) and the choice of the test operation (ILF-06). The check result tells that core converted the file and gives the conversion warnings. The check endpoint and the upload get the conversion from the check service, so the 2 callers get the same result.

## Modules and packages
All parts are in the module `core`, in the invoker feature:

| Package | Part |
|---|---|
| `core.invoker.legacy` | The converter: the old element tree in, the converted element tree and the conversion warnings out. The second pass: the 2 rules that need the check. The API of the part is 1 public class. |
| `core.invoker` | The fixed list of the warning codes and the warning with its line number and element path. The check part and the store part use them. |
| `core.invoker.check` | The check service: the call of the converter and of its second pass, the depth and the size of the XML form. The check endpoint gives the flag `converted` and the warnings. |
| `core.invoker.store` | The upload result item gives the flag `converted` and the warnings in 1 list with `name-in-use`. |

The converter reads the element tree of the XML parser of the check. Its second pass gets the model of the converted invoker from the check service and asks the rules through the API of the rules part. The check part uses the converter part, and the converter part does not use the check part.

A lower module is not possible. The XML parser and the rules are in `core.invoker` (section 3.4, decisions 37 and 39). The conversion is a part of the management workload. It sends no job message, so the 2 deployment shapes get it from the same core. The feature declaration of the invoker feature gets no new name.

## Decisions

1. **The output of the converter.** Which form does the converter give? Options: (a) an element tree of format 1, (b) the invoker model. Recommended: (a). The structure check, the model builder and the rules then examine the converted invoker without a change. Each converted element holds the line number of its old part. Thus an error of ILF-03 gets that line and the element path of the converted invoker without more code. With (b), the structure check does not run.

2. **The place of the conversion.** Where does core call the converter? Options: (a) in the check service, (b) in each caller: the check endpoint and the upload. Recommended: (a). The callers then get the same conversion, the same second pass and the same limits. With (b), each caller repeats the steps, and 1 caller can forget a step.

3. **The 2 rules that the converter takes from the check.** ILF-08 removes a pagination that breaks a rule of the pagination spec. ILF-06 needs the first operation that a connector test can execute. Option (a): the second pass gets the model of the converted invoker and asks the pagination rules and the test-operation rules of the check. Option (b): the converter has its own copy of these rules. Recommended: (a). Each rule then has 1 source. A copy can disagree with the check after a change of the check. The cost is a second model of 1 file. A pagination with a structure error has no model, so the first pass removes it (ILF-08).

4. **The list of the warning codes.** How does core keep the codes of the conversion warnings? Option (a): 1 fixed list in `core.invoker` with `name-in-use`, each code with 1 fixed message. A test stops the build when a change removes a code. Option (b): a second list next to the list of the upload warnings. Recommended: (a). The upload result item and the check result give the warnings in 1 list, and an HTTP client compares the codes of 1 list. The error codes of the check use the same rule (decision 37).

5. **The element path of an old part.** The path writer of the check uses the description of the format. The old format has no description. Option (a): a position for each old element when its parent element has 2 or more elements with its name. Option (b): the converter has a small list of the old elements that can repeat, and only these get a position. Recommended: (b). A path then has the form of the check: a position marks an element that the format permits more than 1 time. With (a), the path of the same old part changes from file to file. The list stays in the converter part and is not a second description of the invoker format.

6. **The expected files of the sample files.** Who writes the 14 expected files of ILF-09? Option (a): the test commit has the expected files, written by hand from the rules of the spec. Option (b): the converter writes them in the implementation commit, and gate 4 and the reviewer examine them. Recommended: (b). The 14 sample files have approximately 0.8 MB and 341 operations. Files of this size are too large to write and to review by hand without errors. The unit tests of ILF-05 to ILF-08 give the independent examination of each rule, and ILF-09 refuses each sample file with an error. Thus an expected file is a guard against a regression. In the test commit, the test of ILF-09 is red because the expected files are not there.

## Interfaces and contracts

**Endpoints.** The feature adds no endpoint. It changes 2 responses:

| Method and path | Change | Permission |
|---|---|---|
| `POST /api/invokers/check` | The check result of an old invoker file has `"converted": true` and `warnings`. | A session JWT |
| `POST /api/invokers` | The upload result item of an old invoker file has `"converted": true` and `warnings`, with `name-in-use` in the same list. | A session JWT, the rules of the invokers spec |

A conversion warning has the fields `line`, `path`, `code` and `message`. The warning `name-in-use` has no `line` and no `path`. The result of another file has no field `converted` and no conversion warning.

**The check service.** Its result has the flag `converted` and the warnings. For a converted invoker, it applies the 2 limits of the XML parser that the parser cannot apply to a converted tree (ILF-03):
- The depth: a converted tree deeper than the limit of IVF-09 gets the error `too-deep`, because an old array gets 1 more level.
- The size: the service reads the setting `invokers.max-size-mb`. The XML writer of the feature writes the XML form into an output that counts the bytes and keeps none.

**The warning codes.** The cause of each code is a rule of the spec:

| Code | The rule of the spec |
|---|---|
| `name-in-use` | The name-in-use rule of the invokers spec |
| `icon-removed` | The invoker: `icon` |
| `test-operation-changed` | The items: another operation becomes the test operation |
| `test-operation-removed` | The items: no operation can be the test operation |
| `extra-test-operation` | The operations: each other operation with `type="test"` |
| `path-parameter-renamed` | The URL: a character that a path parameter name does not permit |
| `content-type-header-removed` | The headers and the bodies: a request without a body |
| `field-type-removed` | The headers and the bodies: an unknown type |
| `duplicate-field-removed` | The headers and the bodies: a field before the last one with the same name |
| `field-part-removed` | The headers and the bodies: a child element of a field that is not a field |
| `body-fields-removed` | The headers and the bodies: the fields of a body with a text or binary `contentType` |
| `error-condition-not-found` | The responses: no field that only the `fail` body has, or a status that is not a success status |
| `pagination-part-removed` | The pagination: an element without its `@{x}` |
| `pagination-removed` | ILF-08, item 1. The pagination: the `pagination` of another operation |

**Error codes.** The feature adds no error code. The errors of a converted invoker use the codes of the check, `too-deep` and `invoker-too-large`.

**Settings and properties.** The feature adds no runtime setting, no bootstrap property, no dependency, no collection and no index.

## Test strategy

| Criterion | Test | What the test uses |
|---|---|---|
| ILF-01 | Full-application test against the local MongoDB: the upload, the result item, the download, the application log | The fixture of small old invoker files, the log capture of Spring Boot |
| ILF-02 | Slice test of the check endpoint, with the application log | The same fixture |
| ILF-03 | Slice test of the check endpoint for each error, with the depth and the size; full-application test of an upload that keeps nothing | The same fixture, a small value of `invokers.max-size-mb` |
| ILF-04 | Unit test of the converter: 1 old part for each warning rule | Old file parts as text blocks, the check helper of the rules tests |
| ILF-05 to ILF-07 | Unit tests of the converter: 1 old part for each rule, compared with its converted part | Old file parts as text blocks, the check helper of the rules tests |
| ILF-08 | Unit test of the converter for the pagination rules and for item 1 | The check helper of the rules tests |
| ILF-09 | Unit test of the check service over each sample file: no error, and equal content with its expected file | The equal-content assertion of `testsupport`, the sample files and the expected files in the test resources of core |

The test of the warning codes compares the list with a fixed text, the same as the test of the error codes.

## Risks

| Risk | How the plan handles it |
|---|---|
| A value of an old file goes into an exception text or a log line. | The converter puts no text of the file into an exception. The tests of ILF-01 to ILF-03 read the application log. |
| The second pass changes the tree after the structure check. | The whole check runs again after the second pass, so the result comes only from the normal check. |
| The converted tree is larger than the old file. | The converter counts the bytes that it adds to the XML form, and it stops when the count is larger than `invokers.max-size-mb`. Each rule that adds elements, for example a step item or an indexed field, adds its bytes to this count. The upload converts 1 file at a time, and the check service keeps no tree after the model. |
| The XML parser is not aware of namespaces, so an `xmlns:` attribute can arrive in another form. | A unit test of ILF-07 reads an XML body with a namespace from a real old file. |
| An expected file repeats a defect of the converter (decision 6). | The reviewer examines 1 operation of each kind in each expected file against the spec. The unit tests of each rule stay independent. |
| A sample file holds a credential. | Before the commit, the reviewer examines each private item, default value, URL and header item of the sample files. |
| The sample files come from OpenCelium 5. | They are invoker data, not code, so decision 6 does not apply (assumption). The 2 projects have the same license, the GNU GPL version 3. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 3.4 of the architecture document names the converter and the limits of a converted invoker in the block of the invoker check.
- The 14 sample files and their expected files are in the test resources of core.
- The test of the warning codes stops the build when a change removes a code.
