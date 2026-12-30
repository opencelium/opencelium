# 48. A connector accepts the 5 access levels of decision 41. Execute permits the use of a connector without a change

*(Extends decisions 41, 44 and 46. Closes a part of the open decision "ACL detailed design". Changes the clause of decisions 41 and 47 on a connector without an access level, for a connector name in a response with the status code 409 only.)*

*Why:* A team must use 1 connector in its workflows, but no member of the team must see or change its credentials. The engine also examines an access level when a workflow runs (decision 7). Thus Execute must have 1 meaning for each feature.

- **The access levels.** View permits a read and the list. Execute permits a use: the connector test and a node of a workflow. Edit permits a change, and Delete permits a delete. Admin permits a read and a change of the ACL entries. An ACL entry for all OpenCelium users of the tenant accepts Delete or a lower access level.
- **The credentials.** An access level gives no credential. A read shows each kept credential as `****`. But it shows a value that is only 1 reference to a global variable as its text. Each OpenCelium user who is not the owner must give each kept credential again for a change of a value (decision 46).
- **The invoker.** An access level on a connector gives no access level on its invoker (decision 44).
- **The clauses of decisions 41 and 47.** For a change by another OpenCelium user, the connector names of the owner count. Thus a response with the status code 409 can show that the owner has a connector with that connector name, also when the sender cannot read that connector. This is an exception to the rule that such a connector does not exist for the sender. The design accepts this risk.

*(The check of Execute at the save of a workflow, and the placeholder of a secret in a node, are in decision 62. The access levels of a global variable are in decision 63. The access levels of a workflow are in decision 70.)*
