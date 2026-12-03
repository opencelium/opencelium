# API documentation

## User story
As a developer of the frontend or of another HTTP client, I want a complete OpenAPI document of the core REST API, so that I can call each endpoint without a look at the backend code.

## Context
The REST API of core has endpoints for the login, the session, TOTP, the OIDC login and the settings. Only the code tells their paths, bodies, status codes and error codes. Each new feature adds endpoints, so a description outside the code and the build becomes incorrect. Sections 3.4, 5.1, 6.4, 6.7 and 6.9 of the architecture document apply.

## Scope
Core makes 1 OpenAPI document of its REST API from the code of the endpoints, and shows it in the Swagger UI. The feature does these things:

- Each endpoint of core has a full description in the OpenAPI document.
- The API documentation is off by default. An operator turns it on with a bootstrap property of core.
- The build fails when an endpoint has an incomplete description.
- The design guide gets 1 rule for each entry point of the REST API.

These terms apply in this specification:

- The **OpenAPI document** is the description of the REST API of core in the OpenAPI 3.1 form. Its path is `/api/docs` for JSON and `/api/docs.yaml` for YAML.
- The **Swagger UI** is the browser page that shows the OpenAPI document and sends requests to the endpoints. Its path is `/api/docs/ui`.
- The **API documentation** is the OpenAPI document and the Swagger UI together. Each of its paths starts with `/api/docs`.
- The yml property `springdoc.api-docs.enabled` turns the API documentation on. Its default in core is `false`. The paths and the options of the Swagger UI are fixed values of core.
- An **endpoint group** is a set of endpoints of 1 part of a feature, for example the TOTP endpoints. It has a name and a description.
- The **token of an endpoint** is the bearer token that the endpoint accepts: a session JWT, a refresh token, a login code, or none.
- A status code without a body has no body fields, for example the 401 of a request without a valid token (decision 19). The error code of a redirect is in its URL (decision 28).

The design guide gets rule 12, with this text:

**12. An entry point of the REST API describes its contract in the code**. The code of each endpoint gives its endpoint group, a summary and a description. It also describes each parameter, each field of a body and each status code with its error codes. The OpenAPI document also names the token and the permission rule of each endpoint. The OpenAPI document comes from the code only. The build fails when an endpoint has no endpoint group or no summary. It also fails when an endpoint group, an endpoint, a parameter, a body field or a status code has no description.

## Acceptance criteria
Each criterion has an ID and the form "Given ..., when ..., then ...".

### The access to the API documentation

- **AD-01** Given the default configuration, when an HTTP client asks for the OpenAPI document, then core must not give it. These rules apply:
  1. The same applies to the Swagger UI.
  2. A property value other than `true` or `false` stops the start, and the error names the property.
- **AD-02** Given the API documentation on, when an HTTP client asks for it without a token, then core must give it. These rules apply:
  1. No file comes from another host.
  2. A URL parameter cannot select another OpenAPI document.
  3. The other endpoints keep their tokens and permission rules.
- **AD-03** Given the OpenAPI document, when a person reads it, then it must show no secret and no stored data. These rules apply:
  1. Stored data is each tenant document and the data of the installation.
  2. No example is a real credential, for example the password of the default admin.

### The content of the OpenAPI document

- **AD-04** Given an endpoint, when a person reads the OpenAPI document, then the endpoint must have a summary and a description. The endpoint is in 1 endpoint group, and each endpoint group has a description.
- **AD-05** Given an endpoint, when the OpenAPI document shows it, then it must list each status code. These rules apply:
  1. Each status code has a description and its body fields.
  2. Each status code with error codes names them.
  3. The OpenAPI document has no other status code.
- **AD-06** Given a parameter or a body field, when the OpenAPI document shows it, then it must have a description. The OpenAPI document also shows the limits of the value, for example the maximum length.
- **AD-07** Given an endpoint, when the OpenAPI document shows it, then it must name the token of the endpoint. An endpoint with a permission rule also names the rule, for example "installation admin".

### The build check

- **AD-08** Given an endpoint without a mandatory item, when the build runs, then the build must fail and name it. The mandatory items:
  1. An endpoint group with a description, a summary and a description.
  2. A description of each parameter, body field and status code.

## Out of scope
- The API documentation of the worker. The worker has no REST API (decision 4).
- The WebSocket gateway and its messages.
- A hand-written OpenAPI file for each feature, and an OpenAPI file in the repository or in the build output.
- A runtime setting that turns the API documentation on. The property is a bootstrap value, and a change needs a restart.
- A permission rule for the API documentation. When it is on, the OpenAPI document and the Swagger UI are open.
- The list of the setting keys in the body of the settings API. The OpenAPI document gives that body in a general form, because each feature declares its own settings.
- The response that no feature writes, for example to a path without an endpoint or to an error that no feature handles. It is on the open decisions list (decision 19).
- STE for the texts of the OpenAPI document. The texts are part of the code.
- A tool that generates a client for the frontend, and a page of the frontend that shows the API documentation.

## Decisions that apply
Decisions 2, 4, 13, 15, 18, 19, 22, 23, 24, 27 and 28 of the architecture document.

A new decision is necessary for the API documentation. The code of the endpoints is the 1 source of the OpenAPI document. A bootstrap property turns the API documentation on, and the API documentation is then open. The decision extends decision 13 for the name and the place of that property. It closes the open decision on the REST API contract style, for the OpenAPI file only. The response that no feature writes stays open. The architect agent drafts it.

## Open questions
1. Must a production installation show the API documentation, for example to a customer who integrates with the API? Assumption until the answer comes: no, the API documentation is a tool for a development or test installation (assumption).
