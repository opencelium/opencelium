# Workflows: the request of a node: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

Tasks 1 to 6 do not need the calculation of an expression. Task 7 waits for a task of the feature workflows-expressions-calculation, and task 8 also for a task of the feature execution-data.

The move of the fixed messages (plan, decision 4) is a mechanical change without new behaviour. It is 1 PR before task 1, outside this list (CONTRIBUTING.md, section 5.3).

The feature has no endpoint for a node, so an example test helps with the hand tests. It starts a small external system on the loopback address and executes the nodes of a small workflow. It prints each request that the external system gets, and each result. The command `./gradlew :execution:test --tests "*NodeRequestExampleTest" --info` shows what it prints. The external system gives these answers:

- `POST /tickets` gives the status code 201 and a JSON body with an `id`.
- `GET /missing` gives the status code 404 and a JSON body.
- `POST /login` gives a token. `GET /private` accepts only the last token.
- `GET /items` gives 5 array elements in pages of 2, and the total number 5.

Until task 8 is done, the preparation refuses each part of a node that has no implementation, for example a parameter, a paging kind or a reference. The exception names the part. Thus the engine sends no incorrect request. Tasks 2, 3 and 5 to 8 remove their parts from this refusal. The refusal of a secret global variable stays until task 8.

## Task 1: feat(execution): send the request of a raw request node
- **Criteria:** WRQ-04 (JSON), WRQ-07, WRQ-09 (the status code 404, the response)
- **Read:** plan: Approach, Modules and packages, Interfaces and contracts (the input, the results, the request client), decisions 2, 4, 5; architecture: 3.3, 6.8, decisions 49, 52, 53, 69, 76; execution-engine-arch: sections 3, 5
- **Function:** A `request` node with a fixed URL, fixed headers and a JSON body sends its request and gives its response. A failed request gives its reason and its message.
- **Tests:** NodePreparationTest, NodeRequestExampleTest (unit, `execution.node`); RequestMessagesTest (unit, `execution.authentication`); RequestNodeSendTest, RequestNodeProxyTest, FullResponseTest (unit with real HTTP, `execution.node` and `execution.request`)
- **Hand test:** 1. Run the example test with `POST /tickets`; expect the request with its JSON body, and the status code 201. 2. Change the path to `/missing`; expect `status-code`, 404 and the response body. 3. Change the port to a closed port; expect `no-connection`. 4. Set the test proxy as the global proxy; expect the request at the proxy. 5. Search the messages for the body; expect nothing.
- **Size:** approximately 400 lines
- **Depends on:** nothing
- **Status:** open

## Task 2: feat(execution): send parameters, form and text of a node
- **Criteria:** WRQ-02 (fixed values), WRQ-04 (form, text, the media type, XML)
- **Read:** plan: Approach, Interfaces and contracts (the results, the request client and the Request Builder), Risks; architecture: decisions 49, 62, 72; execution-engine-arch: sections 3, 9; the workflows spec (the format of a body)
- **Function:** A node sends its path parameters, its query parameters, and a form or text body. The preparation gives all incorrect fixed fields together, and the external system gets no request.
- **Tests:** NodePreparationTest, NodeErrorTest, NodeUrlTest, NodeBodyTest, NodeRequestExampleTest (unit, `execution.node`); RequestNodeSendTest (unit with real HTTP, `execution.node`)
- **Hand test:** 1. Run the example test with a form body with a list; expect 1 field for each element. 2. Send the path parameter `a/b`; expect `a%2Fb` in the URL. 3. Set an empty path parameter and a header with a line break; expect 2 errors and no request. 4. Set the media type `application/xml`; expect `unknown-format`.
- **Size:** approximately 350 lines
- **Depends on:** task 1
- **Status:** open

## Task 3: feat(execution): send the request of an operation node
- **Criteria:** WRQ-03 (a placeholder), WRQ-05 (a fixed URL), WRQ-06 (the steps before the request), WRQ-09 (the error condition, no credential in a message or log line)
- **Read:** plan: Interfaces and contracts (the input, the results, the request client, the paths of a response), Risks, decision 1; architecture: 3.3, decisions 49, 50, 52, 53, 62, 69, 76; the connectors-authentication spec
- **Function:** An `operation` node sends the authentication steps of its connector and then its request, with the values, the limits and the proxy of the connector. An error condition of the invoker gives a failed request. The connector test keeps its behaviour.
- **Tests:** OperationNodeSendTest, OperationNodeAddressTest, NodeErrorConditionTest (unit with real HTTP, `execution.node`); NodePreparationTest, NodeLogTest, NodeRequestExampleTest (unit, `execution.node`); AuthenticationRunTest (unit with real HTTP, `execution.authentication`)
- **Hand test:** 1. Run the example test with `GET /private`; expect the login first, and then the request with its token. 2. Change the URL to another host; expect `new-address` and no request. 3. Add an error condition for the status code 200; expect `error-condition`. 4. Test a connector with authentication steps in the application; expect the same result as before.
- **Size:** approximately 400 lines
- **Depends on:** task 2
- **Status:** open

## Task 4: feat(execution): keep the authentication values for a run
- **Criteria:** WRQ-06 (the kept value, the status code 401)
- **Read:** plan: Modules and packages, Interfaces and contracts (the input), Risks; architecture: 6.5, decisions 13, 53, 73; execution-engine-arch: section 16
- **Function:** The nodes of 1 run use the same values of the authentication steps, also when they execute at the same time. After the status code 401, the engine gets new values 1 time.
- **Tests:** RunKeptValuesTest (unit, `execution.authentication`); NodeAuthenticationTest (unit with real HTTP, `execution.node`); NodeRequestExampleTest (unit, `execution.node`)
- **Hand test:** 1. Run the example test with 2 nodes for `GET /private`; expect 1 login and 2 requests. 2. Start the 2 nodes on 2 threads; expect 1 login. 3. Make the external system refuse the first token; expect a second login and 1 repeat. 4. Remove the `lifetime` of the step item; expect 2 logins.
- **Size:** approximately 200 lines
- **Depends on:** task 3
- **Status:** open

## Task 5: feat(execution): read all pages of a list by number
- **Criteria:** WRQ-06 (the authentication steps and the status code 401 of a page), WRQ-08 (the paging kinds `offset` and `page`, the limit of the pages, the size limit)
- **Read:** plan: Modules and packages, Interfaces and contracts (the engine features, the paths of a response, the paging, the setting), Risks, decision 3; architecture: 3.3, 3.4, 6.4, decisions 13, 20, 24, 39, 53, 69, 76; execution-engine-arch: sections 5, 13; the invokers-pagination spec
- **Function:** An operation with the paging kind `offset` or `page` gives 1 response with the elements of all pages. After the status code 401 for an earlier value, the engine repeats that page 1 time. The settings API shows and changes the limit of the pages.
- **Tests:** PageNumberTest, PagedResponseTest (unit, `execution.paging`); NodePagingTest (unit with real HTTP, `execution.node`); NodeRequestExampleTest (unit, `execution.node`); RunLimitSettingsIntegrationTest, SettingsEndpointTest (full application, `core.dispatch` and `core.settings`)
- **Hand test:** 1. Run the example test with `GET /items`; expect 3 requests and 1 response with 5 elements. 2. Set the limit of the pages to 2; expect `too-many-pages` and 2 requests. 3. Add the authentication steps; expect 1 login for all pages. 4. Start core and send `GET /api/settings` as an admin; expect 10000 for `runs.max-pages`. 5. Set it to 0; expect the status code 400.
- **Size:** approximately 400 lines
- **Depends on:** task 4
- **Status:** open

## Task 6: feat(execution): follow the cursor and the next URL of a list
- **Criteria:** WRQ-03 (a text `{token}` in a cursor or a next URL), WRQ-08 (the paging kinds `cursor` and `link`, a next URL with another address)
- **Read:** plan: Approach, Interfaces and contracts (the paths of a response, the paging), decisions 1, 3; architecture: decisions 39, 50, 76; the invokers-pagination spec; the plan of workflows-expressions-calculation: Risks (a number with a large exponent)
- **Function:** An operation with the paging kind `cursor` or `link` gives 1 response with the elements of all pages. A repeated next value and a next URL with another address give a failed request.
- **Tests:** PageCursorTest, PageLinkTest (unit, `execution.paging`); NodePagingTest (unit with real HTTP, `execution.node`); NodeRequestExampleTest (unit, `execution.node`)
- **Hand test:** 1. Run the example test with the paging kind `cursor`; expect 3 requests and 5 elements. 2. Use the paging kind `link` with a relative URL; expect the same result. 3. Make the external system give the same cursor 2 times; expect `repeated-page`. 4. Make the next URL name another port; expect `next-address` and no request there. 5. Remove the total number and end the list with the status code 204; expect all elements.
- **Size:** approximately 250 lines
- **Depends on:** task 5
- **Status:** open

## Task 7: feat(execution): fill the values of a run in a request
- **Criteria:** WRQ-01, WRQ-02 (the values of a run), WRQ-03 (a text `{token}` in a value), WRQ-04 (the media type of a filled `contentType`), WRQ-05 (an `operation` node), WRQ-09 (no value in a message or log line)
- **Read:** plan: Approach, Interfaces and contracts (the input, the results, the secrets, the text of a value), Risks; architecture: 3.3, decisions 50, 61, 64, 68, 69, 71, 72, 76; execution-engine-arch: sections 3, 5, 9; the plan of workflows-expressions-calculation: Interfaces and contracts
- **Function:** A node sends the values of its references and its expressions. All incorrect fields come together with their path and their round, and the external system gets no request.
- **Tests:** NodeValueTest, NodeFillErrorTest, NodeFillAddressTest, NodeReferencesTest, NodeLogTest, NodeRequestExampleTest (unit, `execution.node`); OperationNodeSendTest (unit with real HTTP, `execution.node`)
- **Hand test:** 1. Run the example test with the `id` of the first response in the body; expect a number, not a text. 2. Use a missing value and an empty path parameter; expect 2 errors and no request. 3. Give the text `{token}` as a value; expect the same text at the external system. 4. Fill the host of the URL from a response; expect `new-address`. 5. Search the messages and the log for a value; expect nothing.
- **Size:** approximately 400 lines
- **Depends on:** tasks 2, 3, and task 5 of the feature workflows-expressions-calculation, which gives the text of a value
- **Status:** open

## Task 8: feat(execution): send a secret global variable in a header
- **Criteria:** WRQ-05 (a `request` node with a secret global variable), WRQ-09 (no credential in a message or log line)
- **Read:** plan: Interfaces and contracts (the input, the results, the secrets), Risks; architecture: 6.5, decisions 64, 68, 69, 71, 73, 76; execution-engine-arch: sections 5, 16
- **Function:** A header of a `request` node gets the value of a secret global variable, only for an address of that global variable. The preparation refuses a secret global variable in each other place.
- **Tests:** NodeSecretPlaceTest, NodeSecretHeaderTest, NodeLogTest, NodeRequestExampleTest (unit, `execution.node`); RequestNodeSendTest (unit with real HTTP, `execution.node`)
- **Hand test:** 1. Run the example test with `concat('Bearer ', {#global.token})` in a header; expect the secret at the external system. 2. Remove the address from the global variable; expect `new-address` and no read of the secret. 3. Put the secret into the body; expect `secret-place` without a round. 4. Read that header from a later node; expect `secret-in-request`. 5. Search the output of the application for the secret; expect nothing.
- **Size:** approximately 250 lines
- **Depends on:** task 7, task 6 of the feature workflows-expressions-calculation, and task 5 of the feature execution-data, which gives `secret-in-request` for a later read of that header
- **Status:** open
