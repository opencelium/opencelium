# Role mapping at login: the plan

## Approach
The LDAP configuration and the OIDC provider get optional fields for role mapping in their settings. The settings package gets a new form of field for the role map: a list of sub-items with text fields. The LDAP login strategy does the group search after the bind of the LDAP account. The OIDC login strategy reads the group claim from the examined ID token. Each strategy then calculates the roles from the groups and the role map, and it gives only the roles to the user feature. No group goes past the login strategy. The user feature sets the roles of an external OpenCelium user, applies the last admin rule and writes the log line. Then the session starts with the stored roles. For the management of the OpenCelium users, the user feature asks a contract if a link of an OpenCelium user has role mapping.

## Modules and packages
All parts are in `core`. Authentication, the users and the settings are features of core (section 3.4). The engine does not use them, so `execution` and `common` get nothing. The worker does not change, and the 2 deployment shapes behave the same.

| Package | Part |
|---|---|
| `core.settings` | The new form of field: a list of sub-items (plan decision 1). |
| `core.auth.rolemap` | The part of role mapping that the LDAP login and the OIDC login share: the fields of the role map, the rule for a valid role map (ARM-03), and the calculation of the roles from the groups (ARM-04, ARM-05). It uses neither login part. |
| `core.auth.ldap` | The fields of the group search (ARM-02), the DN rule of an LDAP group (ARM-03, item 2), the group search of the LDAP client, and the comparison of a group DN with the DN of a role map item. |
| `core.auth.oidc` | The group-claim field and the read of the group claim from the ID token. |
| `core.user` | The contract of role mapping (plan decision 3), and the operations of an LDAP login and an OIDC login that accept the roles. |
| `core.user.store` | The write of the roles of an external OpenCelium user (ARM-04, ARM-06), the last admin rule (ARM-09) and the log lines. |
| `core.user.admin` | The refused change of the roles of a mapped OpenCelium user (ARM-08). |

The user feature does not use the authentication (decision 36). Thus the user feature declares the contract of plan decision 3, and the 2 login strategies implement it. The shared types of role mapping are in a sub-package, because no other feature uses them (design guide rule 12). The user feature must not know a group (spec scope).

## Decisions

1. **The form of the role map in a setting.** The role map is a field of a list item. It holds pairs of a group and a role. Decisions 30, 31 and 51 give a field of an item 1 value, 1 secret or a list of texts. Options:
   - (a) A new form of field in the settings package: a list of sub-items. Each sub-item has text fields with fixed names. The list has a lower and an upper limit of sub-items, and it can be an optional field (decision 51). A sub-item has no ID, no secret, no default and no list.
   - (b) A list of texts, each text "group=role".
   - (c) A JSON object with the group as the name and the role as the value.

   Recommended: (a). An LDAP group is a DN, and a DN contains `=` and `,`, so (b) needs an escape rule that each admin must know. With (c), 2 DNs of the same group can differ in their letters, so an object does not keep the group unique. Also, a text from an IdP can contain `.` or start with `$`, which MongoDB limits in a field name. With (a), the settings package knows no feature (decision 24), and the rule of the feature examines the role (ARM-03). Candidate for section 7 of the architecture document; the architect agent drafts the record.

2. **The place that sets the roles of a login.** Options:
   - (a) The login strategy calculates the roles from the groups and the role map. It gives the roles to the user feature, and the user feature writes them.
   - (b) The login strategy gives the groups and the role map to the user feature, and the user feature calculates and writes the roles.

   Recommended: (a). The groups stay in the login strategy, so no type of the user feature holds a group (spec scope). The user feature does not read the form of an LDAP configuration or an OIDC provider. The user feature keeps the rules that need the user document:
   - the roles of an external OpenCelium user only (ARM-06),
   - the last admin rule (ARM-09),
   - the log line. Candidate for section 7 of the architecture document. The record changes the clauses of decision 55 on the default role and on a later login, for a login with role mapping only. The architect agent drafts the record.

3. **How the management of the OpenCelium users finds a mapped OpenCelium user.** Options:
   - (a) The user feature declares 1 contract: has a link of this OpenCelium user role mapping? The LDAP login and the OIDC login implement it from their settings. The user feature asks it at each change of the roles by an admin.
   - (b) Each login writes a mark "roles from role mapping" into the user document, and the change by an admin reads the mark.
   - (c) The user feature reads the 2 settings itself.

   Recommended: (a). With (b), the mark stays after an installation admin removes the role mapping, until the next login of that OpenCelium user. But then an admin must be able to change the roles at once (spec, out of scope). With (c), the user feature knows the form of the settings of the authentication, against decision 36 and design guide rule 2. Part of the record of plan decision 2.

## Interfaces and contracts

**The settings.** Each new field is a runtime setting (section 6.4, question 3). A group, a filter or a claim name gives no access, so it is not a secret. The fields are in the existing items, so their owner is the installation (decisions 20, 30, 31). Each field is optional and has no default (decision 51). No bootstrap property is added.

| Setting | Field | Form |
|---|---|---|
| `ldap.directories` | `group-search-base` | Text, a DN (ARM-02). |
| `ldap.directories` | `group-search-filter` | Text, an LDAP filter with `{0}` (ARM-02). |
| `ldap.directories` | `role-map` | A list of sub-items (plan decision 1). |
| `oidc.providers` | `group-claim` | Text, the name of a claim. |
| `oidc.providers` | `role-map` | A list of sub-items (plan decision 1). |

A sub-item of `role-map` has the text fields `group` and `role`. The limits of the list follow the spec scope (50 items). The rule of each setting refuses the faults of ARM-02 and ARM-03 with the error `invalid-settings`. Item 3 of ARM-02 uses the filter parser of the LDAP client. The rule does not send a request to an LDAP server for the group search.

**The user feature.**
- The operation of an LDAP login and the operation of an OIDC login accept the roles of the role mapping. Without role mapping, the login gives no roles, and ARM-06 applies.
- The contract of role mapping (plan decision 3). It gets the LDAP link and the OIDC links of an OpenCelium user and tells if 1 link has role mapping. Each implementation answers for the links of its own kind. Without an implementation, for example in the cloud mode, no link has role mapping.

**The endpoints.** No new endpoint.

| Method and path | Change | Permission |
|---|---|---|
| `PATCH /api/settings` | The new fields; 400 `invalid-settings` for ARM-02 and ARM-03. | "installation admin" (decision 51) |
| `PATCH /api/users/{id}` | 409 with the new error code `mapped-roles` for ARM-08. | "tenant admin" with the stored sender (decision 56) |

**The log lines.** The user feature writes the line of a changed role (spec scope), the warning of ARM-05 and the warning of ARM-09. The LDAP login strategy writes the warning of ARM-07. Each line names the user ID or the directory ID, and no group.

## Test strategy
All tests are in `core`. A test that touches MongoDB is a full-application test against the local MongoDB (section 6.8).

| Criterion | Tests |
|---|---|
| ARM-01 | Unit tests of the new form of field. Full-application tests: a change and a read of the 2 settings through the settings API. |
| ARM-02, ARM-03 | Unit tests of the 2 rules, 1 test for each fault. 1 full-application test for the response 400. |
| ARM-04, ARM-05 | Unit tests of the calculation of the roles and of the DN comparison. Full-application tests of an LDAP login and an OIDC login: the stored roles, the roles of the session JWT and the log lines. |
| ARM-06 | Full-application tests: a login without role mapping, and an OIDC login of an OpenCelium user with a password. |
| ARM-07 | Full-application tests: the group search gets an error result, and the LDAP server does not answer. |
| ARM-08 | Full-application tests of the management of the OpenCelium users: a change of the roles, the email and the lock state of a mapped OpenCelium user. |
| ARM-09 | Full-application test: the last unlocked admin is a mapped OpenCelium user, and role mapping gives `MEMBER` only. |

The fakes and fixtures of `testsupport`:
- The fake LDAP directory gets group entries with LDAP accounts, and a group search with an error result. The silent LDAP server gives the time limit of AL-07.
- The fake IdP gives an ID token with a group claim through its login with claims.
- The request helpers of the LDAP login, the OIDC login, the settings and the users, and the local MongoDB.

## Risks
| Risk | How the plan handles it |
|---|---|
| A wrong group search base or filter stops each LDAP login of that LDAP configuration (ARM-07). The save does not show it. | The warning of ARM-07 names the directory ID. The first admin has a password and logs in with the local login to repair the configuration (decision 27). A group search at the save is a change of the bind rule (decision 32) and of the spec, so it is not in this feature. |
| A person who controls the LDAP server or the IdP gives `ADMIN` (spec scope). | The LDAP configuration has `ldaps` if the admin does not set the plain-LDAP option. The OIDC login accepts only an ID token with a correct signature (decision 29). |
| An IdP that stops the group claim, or an LDAP directory without the read permission for the groups, gives 0 groups. Each mapped OpenCelium user then gets only `MEMBER`. | The warning of ARM-05 names each such login. The last admin rule keeps 1 admin (ARM-09). |
| Another session of the OpenCelium user keeps its old roles. | A removed role applies at once to the management of the OpenCelium users (decision 56). Each other session JWT has the roles until the next refresh (decisions 18, 55). |
| 2 logins of the same person at the same time get different groups. | Each login writes the full set of roles, so the last write stays. The next login corrects the roles. |
| An admin changes the roles while an installation admin adds role mapping. | The next login of that OpenCelium user sets the roles from the role map. |
| A group search finds many entries. | The group search asks for the DN only and no attribute. The time limit of the LDAP login applies (spec scope). |
| A deleted mapped OpenCelium user logs in again. | The login makes a new OpenCelium user with the roles of the role map (ARM-04, rule 3). |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 7 of the architecture document has the records of plan decisions 1 and 2. Section 3.4 has a row for the role mapping. The rows of the LDAP login, the OIDC login, the users and the settings name it.
- The security-reviewer agent examined each task that changes `core.user`, `core.settings` or the login strategies.
