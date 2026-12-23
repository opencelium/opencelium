# 40. Each resource with an ACL has a revision number. A change must give the revision number that the HTTP client read, and core keeps the change only when the stored revision number is the same

*(Extends decisions 7 and 19.)*

*Why:* 2 HTTP clients can read the same resource and change it. Without a condition, the second change removes the first change without a message. HTTP gives a standard for this problem (RFC 9110, RFC 6585), and many HTTP clients know it. 1 rule for all resources keeps the HTTP clients simple. The revision number is in the document, so 1 conditional update examines it and adds 1, without a lock and without a transaction.

- **The revision number.** The document of each resource of decision 7 holds a revision number. A new resource gets the number 1. Each write that changes the resource adds 1, also a replace that examines no revision number, for example an upload with replace.
- **The read.** A read of 1 resource gives its revision number in the header `ETag` as a strong `ETag`, for example `ETag: "8"`. The response to a change gives the next revision number in the same form.
- **The change.** A change must have the header `If-Match` with the revision number that the HTTP client read. Core compares strongly: a weak `ETag` and another revision number get the status code 412, and core keeps nothing. A change without `If-Match`, or with `*`, gets the status code 428. Core examines the access first: an unknown ID and a resource without access get the same status code 404 before core examines `If-Match`. A read after a failed conditional update keeps the access condition.
- **1 conditional update.** Core writes a change with 1 conditional update on the resource ID, the access condition and the revision number. Of 2 changes with the same revision number, only 1 matches.
- **Outside the rule.** The settings API (decisions 24 and 30).

*(A change of an ACL entry is in decision 41. An icon write is in decision 42. The result of a connector test is in decision 49. The connector session is in decision 54. The move of a resource to a new owner is in decision 60. A new owner during a change of a workflow is in decision 70.)*
