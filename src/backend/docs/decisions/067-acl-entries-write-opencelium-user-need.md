# 67. The ACL entries and the write of an OpenCelium user need the stored sender

*(Extends decisions 18, 22, 55 and 66. Changes the clause of decision 41 on the rule "tenant admin", for the access level Admin only. Changes the clause of decision 56 on the accepted risks, and the clause of decision 60 on the deleted tenant admin, for the ACL entries only.)*

*Why:* An ACL entry and an OpenCelium user stay after the session JWT of the sender expires. Core accepts a session JWT without a database read (decision 18). Thus a removed admin could give a lasting access.

- **The ACL entries.** For the access level Admin on a resource, the access control uses the rule "tenant admin" with the stored sender (decision 56). Only a read and a change of the ACL entries need this access level. This applies to each resource with an ACL, in the 2 forms of the access rule (decision 41).
- **The OpenCelium users.** The make and the change of an OpenCelium user ask this rule a second time, directly before the write. The body of a request can arrive slowly, so the first read can be old.
- **The responses.** They are those of decision 56. But for the ACL entries, a locked sender and a sender without the stored role `ADMIN` keep the access level from the owner and the ACL entries.
- **The cloud mode.** No OpenCelium user passes the rule, so core reads no stored sender for it.
- **The accepted risks.** A change at the same time as the delete or the lock can still apply. A removed admin can change or delete a resource until the session JWT expires (decision 60).

*(The access rule is in decision 41. The stored sender is in decision 56, and the second read of the sender of a delete is in decision 60. The OpenCelium user who passes the rule "tenant admin" in the cloud mode stays on the [open decisions](../architecture.md#open-decisions) list. The stored sender for a change of a workflow by another OpenCelium user is in decision 70.)*
