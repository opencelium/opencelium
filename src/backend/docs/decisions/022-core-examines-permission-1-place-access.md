# 22. Core examines a permission in 1 place, the access control. The roles of a session JWT are authorities for it

*(Extends decisions 7, 10 and 18.)*

*Why:* Decision 7 gives RBAC and ACLs, and decision 10 keeps permission logic out of the security filters. No decision says where core examines a role. A role check in each feature puts the same logic in many places, and the ACL story then has no 1 place to extend. A rule for a path in a security filter chain is permission logic in a filter. The session JWT already holds the roles (decision 18), so the access control needs no database read.

- **The authorities.** The authentication gives each role of a session JWT to Spring Security as the authority `ROLE_<role>`. The authentication examines no permission (decision 10).
- **The 1 place.** The access control of `core.authz` has each permission rule. The method security of Spring Security applies a rule to an endpoint.
- **The features.** A feature names the rule for its endpoint. A feature does not read a role, and a security filter chain has no rule for a role.
- **The rule "installation admin".** In the self-host mode, an OpenCelium user with the role `ADMIN` passes the rule. In the cloud mode, no OpenCelium user passes it. The settings API uses this rule.
- **The ACL story.** The ACL story adds its rules to the access control. It adds no second place (decision 7).

*(The role `MEMBER`, the rule "member" and the RBAC layer are in decision 55. The permission levels are part of the ACL detailed design. Who changes an installation setting in the cloud mode is also open. The 2 items are on the [open decisions](../architecture.md#open-decisions) list. The rule "tenant admin" and a permission rule on 1 resource are in decision 41. The 2 rules of the settings API are in decision 51. A permission rule with the stored sender is in decision 56. The second read of the stored sender by the delete of an OpenCelium user is in decision 60.)*
