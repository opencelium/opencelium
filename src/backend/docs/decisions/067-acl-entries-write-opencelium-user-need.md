# 67. The ACL entries and the write of an OpenCelium user need the stored sender

*(Extends decisions 18, 22, 55 and 66. Changes the clause of decision 41 on the rule "tenant admin", for the access level Admin only. Changes the clause of decision 56 on the roles of the session JWT, for the ACL entries, for a change or a delete of an invoker, a connector, a global variable or a workflow template, for a connector test and for the icon of an invoker only.)*

*Why:* An ACL entry, a changed resource and an OpenCelium user stay after the session JWT of the sender expires. Core accepts the roles of a session JWT until it expires (decision 18). Thus a removed admin could give a lasting access.

- **The ACL entries.** For the access level Admin on a resource, the access control uses the rule "tenant admin" with the stored sender (decision 56). Only a read and a change of the ACL entries need this access level. At a change of the ACL entries, core asks again directly before the write. This applies to each resource with an ACL, in the 2 forms of the access rule (decision 41).
- **The change and the delete of a resource.** A change or a delete of an invoker, a connector, a global variable or a workflow template reads the stored sender with the rule of decision 70. At a change, core asks again directly before the write. This also applies to an upload that replaces an invoker. Runs of other OpenCelium users use the first 3 of these resources, and nobody can undo a delete. Thus the design rejects the option to permit a change or a delete by a locked owner.
- **The connector test and the icon of an invoker.** A connector test and a change of the icon of an invoker use the same rule. A connector test sends the kept credentials to the external system. Core asks again directly before it keeps an icon.
- **The OpenCelium users.** The make and the change of an OpenCelium user ask this rule a second time, directly before the write. The body of a request can arrive slowly, so the first read can be old.
- **The responses.** They are those of decision 56. But for the ACL entries, a sender without the stored role `ADMIN` keeps the access level from the owner and the ACL entries.
- **The cloud mode.** No OpenCelium user passes the rule, so core reads no stored sender for it.
- **The accepted risks.** A change at the same time as the delete or the lock can still apply. A connector test that runs at the time of the lock continues to its end. Until the session JWT expires, a removed admin can read a resource.

*(The access rule is in decision 41. The stored sender is in decision 56, and the second read of the sender of a delete is in decision 60. The OpenCelium user who passes the rule "tenant admin" in the cloud mode stays on the [open decisions](../architecture.md#open-decisions) list. The stored sender for a change and a delete of a workflow is in decision 70.)*
