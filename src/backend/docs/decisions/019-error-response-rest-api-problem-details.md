# 19. An error response of the REST API has the problem-details form with an error code. Each path of the REST API starts with `/api`

*(Changes the path of the settings endpoint of decision 13.)*

*Why:* An HTTP client must read the error responses of all features in 1 way, without a message text that can change. The problem-details form of RFC 9457 is a standard that Spring supports, so core adds no form of its own. An error code in 1 more field gives the HTTP client 1 stable value to compare. A request without a valid token gets the response of the bearer-token standard, which has a header and no body. The first part `/api` keeps the paths of the REST API apart from the pages of the frontend, for example `/login`. Thus a proxy can send the path `/api` to core and each other path to the frontend.

- The body of an error response has the problem-details form of RFC 9457 and 1 more field, `code`.
- The field `code` holds the error code, for example `invalid-credentials`. An error code does not change, and the HTTP client reads it and not the message text.
- Each feature writes the error responses of its endpoints in this form. The plan of the feature gives a list of its error codes, each with its status code.
- A request without a token that core accepts gets the status code 401, the header `WWW-Authenticate`, and no body (decision 18).
- Each path of the REST API of core starts with `/api`. For example, the settings endpoint of decision 13 has the path `/api/settings`.

*(The response to a refused permission and the more fields of an error response are in decision 23. The error of a redirect login is in decision 28. The error response to a request that reaches no endpoint of a feature is on the [open decisions](../architecture.md#open-decisions) list.)*
