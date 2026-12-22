# 47. Core does not delete an invoker that a connector uses. The invoker feature declares the contract for this check, and the connector feature implements it

*(Extends decisions 36 and 44. Changes the clause of decision 41 on a resource without an access level, for the fact that a connector uses an invoker only.)*

*Why:* A connector holds only the key of its invoker, and each read uses the items of that invoker (decision 44). After a delete of the invoker, the connector has no items and no operation. The connector feature uses the invoker feature, so the invoker feature cannot use a type of the connector feature (decision 36). A connector of the invoker can belong to an OpenCelium user who is not the sender of the delete. The check and the delete are 2 operations on 2 collections, and core uses no transaction for them.

- **An invoker that a connector uses.** Core does not delete an invoker that a connector of the current tenant uses. The connectors of each owner count. A delete of a list with 1 such invoker deletes no invoker.
- **The contract.** The invoker feature declares 1 contract. For a list of invoker keys, the contract gives the keys that a connector of the current tenant uses. It gives no other field of a connector. The connector feature implements it on the tenant-document access (decisions 15, 16). The contract is a published type, and the build limits its name to the connector feature (decision 36). The invoker feature uses no type of the connector feature (decision 44).
- **The index.** The `connectors` collection has an index on the tenant ID and the invoker key for this check. The index is not unique.
- **The order of the checks.** Core examines the access to each invoker before this check (decision 41). Thus an unknown invoker key and an access level that is too low get their responses first.
- **The response.** A refused delete gets the status code 409 and the error code `invoker-in-use`. The field `keys` names each such invoker key (decision 23). The response names no connector and no owner.
- **The clause of decision 41.** The response shows the sender that a connector uses the invoker, also without an access level on that connector. This is an exception to the rule that such a connector does not exist for the sender (decision 41). Each endpoint of the connectors keeps that rule.
- **The accepted risk.** A make at the same time as the delete of its invoker can keep a connector without an invoker. The read of that connector shows no value, and its owner can delete it. The design accepts this risk.

*(The delete of a connector that a workflow uses is not part of this decision. A connector name of the owner in a response with the status code 409 is in decision 48. The delete of a global variable that a workflow uses is in decision 65.)*
