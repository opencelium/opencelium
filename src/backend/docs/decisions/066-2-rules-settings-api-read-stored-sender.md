# 66. The 2 rules of the settings API read the stored sender

*(Extends decisions 18, 20, 22, 41, 55 and 59. Changes the clause of decision 51 on the access rule, for the sender of a request only. Changes the clause of decision 56 on the roles of the session JWT, for the settings API only.)*

*Why:* An installation setting can give the role `ADMIN` to a new login (decision 59). Core accepts the roles of a session JWT until it expires (decision 18). Thus a removed admin could keep access after the session JWT expires.

- **The rules.** The rule "installation admin" reads the stored sender. For the tenant settings, the settings API uses the rule "tenant admin" with the stored sender (decision 56). This applies to each read and each change. The examination of a change can take a long time, for example the bind at an LDAP directory. Thus core applies the rule again directly before it keeps the change.
- **The responses.** They are those of decision 56.
- **The cloud mode.** No OpenCelium user passes the 2 rules, so core reads no stored sender.
- **The accepted risk.** A change at the same time as the delete or the lock can still apply. Each other rule without the stored sender keeps the clause of decision 56.

*(The stored sender is in decision 56, and the 2 owners of a setting are in decision 51. The OpenCelium user who passes the 2 rules in the cloud mode stays on the [open decisions](../architecture.md#open-decisions) list.)*
