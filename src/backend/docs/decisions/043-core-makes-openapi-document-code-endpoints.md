# 43. Core makes its OpenAPI document from the code of its endpoints. A bootstrap property turns the API documentation on, and the API documentation is then open

*(Extends decisions 13, 18, 19, 22 and 23. Changes the clause of decision 19 on the list of error codes in the plan. Closes the open decision on the REST API contract style, for the OpenAPI document only.)*

*Why:* The frontend and other HTTP clients must know the paths, the bodies, the status codes and the error codes of each endpoint. A file that a person writes next to the code becomes incorrect when an endpoint changes. The OpenAPI document shows the structure of the REST API without a login, so an operator decides if an installation shows it.

- **1 source.** The code of each endpoint gives its endpoint group, its summary and its description. It also gives each parameter, each body field and each status code with its error codes. Core makes the OpenAPI document from this code. The repository and the build output have no OpenAPI file.
- **The error codes.** The code of an endpoint names its error codes for each status code. Thus the plan of a feature does not keep a second list of them (decision 19).
- **The tokens and the permission rules.** Core names the token of each endpoint from the rules of the security filter chains (decision 18). It names the permission rule of each endpoint from its annotation (decision 22). Thus a new endpoint gets its token and its permission rule in the OpenAPI document without more code.
- **The error body.** Each error response has 1 form in the OpenAPI document: the problem-details form with the error code (decisions 19, 23). An error with more fields declares them.
- **The bootstrap property.** The property `springdoc.api-docs.enabled` turns the API documentation on. Its library owns the name, so the name does not change (decision 13). Its default is `false`. A value other than `true` or `false` stops the start. The paths and the options of the Swagger UI are fixed values of the code.
- **The access.** When the API documentation is on, its paths are open endpoints without a token. Each other endpoint keeps its token and its permission rule. The Swagger UI loads no file from another host, and a URL parameter cannot select another OpenAPI document.
- **The build check.** A test reads the OpenAPI document. A missing description and an endpoint that is not in the OpenAPI document stop the build ([6.9](../architecture.md#69-build-checks)).

*(The API documentation of the worker is not part of this decision, because the worker has no REST API (decision 4). The error response that no feature writes stays on the [open decisions](../architecture.md#open-decisions) list.)*
