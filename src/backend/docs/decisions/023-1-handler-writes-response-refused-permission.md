# 23. 1 handler writes the response to each refused permission. An error response can have more fields than `code`

*(Extends decision 19. Changes its clause on the writer of an error response, for a refused permission only.)*

*Why:* The access control refuses a request before the code of the feature runs (decision 22). Thus the feature cannot write that response, and 1 handler gives each feature the same response with the same error code. Decision 19 gives an error response only the field `code`. An error with more than 1 incorrect item needs a list that the HTTP client reads without the message text.

- **The refused permission.** A request that the access control refuses gets the status code 403. The body has the problem-details form with the error code `access-denied`.
- **The writer.** The access-denied handler of the main chain writes this response for each feature. A feature does not write it.
- **More fields.** An error response can have more fields than `code`. The plan of the feature lists each such field with its error code.
- **The example.** The error `invalid-settings` has the field `errors`. The field has 1 item for each incorrect setting key, with the key and the problem.

*(The field `keys` of the response `access-denied` is in decision 41. The response to a deleted sender of a rule with the stored sender is in decision 56.)*
