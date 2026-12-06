# Invoker format: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): refuse an unsafe or broken invoker file at the check
- **Criteria:** IVF-09, IVF-02 (the status code, the parts of an error and the syntax error; task 2 tests the 100 errors)
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, Test strategy, Risks, decisions 4, 6; architecture: 3.4, 6.4, decisions 13, 19, 20, 24, 36
- **Function:** `POST /api/invokers/check` answers each file: a file that is too large, of another media type, unsafe or not well-formed gets its error response or 1 error. Until task 2, a safe and well-formed file gets `valid` without the JSON form.
- **Tests:** InvokerFileParserTest (unit), CheckErrorCodeTest (unit), InvokerCheckEndpointTest (slice), InvokerCheckIntegrationTest (full application)
- **Hand test:** 1. Log in as the admin and keep the session JWT. 2. Send a file with `<!DOCTYPE` to `/api/invokers/check`: 1 error. 3. Send a file with a wrong end tag: 1 error with its line number. 4. Set `invokers.max-size-mb` to 1 and send a 2 MB file: 413 `invoker-too-large`. 5. Send a file as `text/plain`: 415 `unsupported-media-type`.
- **Size:** approximately 450 lines; above the target, but seam 1 of the plan has no smaller part that a person can hand-test
- **Depends on:** nothing
- **Status:** in work

## Task 2: feat(core): examine the invoker structure and give its json form
- **Criteria:** IVF-03, IVF-01 (task 5 adds the sample bodies), IVF-02 (the 100 errors)
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts, Test strategy, decisions 1, 3, 5, 6; architecture: 3.2, decisions 19, 25
- **Function:** The check names each unknown, missing or incorrect element and attribute, and a valid file gets its JSON form. The repository holds the XSD file and the JSON schema of the format, and the build fails when they differ from the description of the format.
- **Tests:** InvokerFormatFilesTest (unit, common), TypedValueTest (unit, common), InvokerStructureTest (unit), InvokerJsonFormTest (unit), InvokerCheckIntegrationTest (full application, the marker in each part of a valid file)
- **Hand test:** 1. Send the example file of the spec: `valid` and its JSON form. 2. Add an unknown attribute and remove the name: 2 errors with element paths. 3. Remove `formatVersion`: 1 error at `/invoker/@formatVersion`.
- **Size:** approximately 650 lines; above the target, but seam 2 of the plan has no smaller part that a person can hand-test
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(core): examine the ids, items, placeholders and urls of an invoker
- **Criteria:** IVF-04
- **Read:** plan: Interfaces and contracts, Test strategy, Risks, decision 6
- **Function:** The check names each incorrect ID, item, placeholder and URL with its line number and its element path.
- **Tests:** PlaceholderTextTest (unit, common), IdAndItemRulesTest (unit), PlaceholderAndUrlRulesTest (unit)
- **Hand test:** 1. Send the example file with `{unknown}` in a URL: 1 error. 2. Give the protected item a default value: 1 error. 3. Give an operation an ID that starts with a digit: 1 error with its element path.
- **Size:** approximately 250 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(core): examine the parameters and headers of an invoker
- **Criteria:** IVF-10
- **Read:** plan: Interfaces and contracts, Test strategy, decision 6
- **Function:** The check names each incorrect parameter and header with its line number and its element path.
- **Tests:** ParameterRulesTest (unit), HeaderRulesTest (unit)
- **Hand test:** 1. Add the header `Content-Type` to the example file: 1 error. 2. Remove the path parameter `ticketId`: 1 error at the URL. 3. Give a parameter of the type `string` the attribute `style`: 1 error.
- **Size:** approximately 200 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(core): examine the bodies and fields and give each body a sample
- **Criteria:** IVF-06, IVF-01 (the sample bodies of the JSON form)
- **Read:** plan: Modules and packages, Interfaces and contracts, Test strategy, decisions 1, 6
- **Function:** The check names each incorrect body and field with its line number and its element path. The JSON form of a valid file shows the sample body of each request and each response.
- **Tests:** BodyRulesTest (unit), FieldRulesTest (unit), SampleBodyTest (unit, each kind of body)
- **Hand test:** 1. Send the example file: the request and the response show a sample `body`. 2. Give a body of the type `text/plain` a field: 1 error. 3. Give 2 indexed fields the indexes 0 and 2: 1 error.
- **Size:** approximately 400 lines
- **Depends on:** task 3
- **Status:** open

## Task 6: feat(core): examine the responses, error conditions and paths
- **Criteria:** IVF-07
- **Read:** plan: Modules and packages, Interfaces and contracts, Test strategy, Risks, decisions 2, 6; architecture: 3.3, decision 3
- **Function:** The check names each incorrect response, error condition and path with its line number and its element path. The path dialect is in `execution`, with the dependency Jayway JsonPath of the plan; the security reviewer examines its known vulnerabilities in this PR.
- **Tests:** InvokerPathTest (unit, execution), ResponseRulesTest (unit), ErrorConditionRulesTest (unit)
- **Hand test:** 1. Give the example file the path `body.$[?(@.a =~ /x/)]`: 1 error. 2. Give a response with the status `404` an error condition: 1 error. 3. Write the path `body.$..[`: 1 error.
- **Size:** approximately 300 lines
- **Depends on:** task 2
- **Status:** open

## Task 7: feat(core): examine the test operation and record the invoker format
- **Criteria:** IVF-08
- **Read:** plan: Interfaces and contracts, Test strategy, Definition of done, decision 6; architecture: 3.2, 3.3, 3.4, section 7, open decisions
- **Function:** The check names an incorrect test operation with its line number and its element path. The architecture document gets record 37 of the plan, the rows of sections 3.2, 3.3 and 3.4 and the open-list entry for the placeholder and OCEL.
- **Tests:** TestOperationRulesTest (unit)
- **Hand test:** 1. Set `test` to an unknown operation ID: 1 error. 2. Give the test operation a required parameter without a default value: 1 error. 3. Send the example file of the spec: `valid`.
- **Size:** approximately 100 lines and the architecture document
- **Depends on:** tasks 4, 5 and 6
- **Status:** open
