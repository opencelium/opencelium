# Role mapping at login: the tasks

Each task is 1 pull request. The size rule of a task is in CONTRIBUTING.md, section 5.3.
A feature has 8 tasks or less. The status line is the only status in this folder.
A task that changes the behaviour of a criterion changes spec.md in the same PR.
When a task is done, its PR replaces the task with its done stub.

## Task 1: feat(core): set the roles of ldap and oidc logins from role mapping
- **Criteria:** ARM-01, ARM-02, ARM-03, ARM-04, ARM-05, ARM-06, ARM-07, ARM-08, ARM-09
- **Read:** plan: all sections, decisions 1, 2, 3; architecture: 3.4, 6.4, 6.7, decisions 18, 24, 27, 29, 30, 31, 32, 36, 51, 55, 56
- **Function:** An installation admin sets the role mapping of an LDAP configuration and of an OIDC provider. At each login, the groups of the person set the roles of its OpenCelium user, and an admin cannot change these roles. The PR adds records 58 and 59 to section 7 and the role mapping to section 3.4.
- **Tests:** SettingListTest, RoleMapTest, LdapDirectoriesTest, OidcProvidersTest, LdapClientTest (unit); LdapDirectoriesEndpointTest, LdapRoleMappingLoginTest, LdapGroupSearchFailureTest, OidcRoleMappingLoginTest, LoginRolesIntegrationTest, MappedRolesChangeIntegrationTest (full application).
- **Hand test:** 1. Start core and the LDAP test directory with 1 group entry that holds 1 LDAP account. 2. Map that group to `ADMIN` in the LDAP configuration through `PATCH /api/settings`. 3. Log in with that LDAP account. 4. As the first admin, send `PATCH /api/users/{id}` with new roles for that OpenCelium user. 5. The session JWT has `ADMIN`, and the change gets 409 `mapped-roles`.
- **Size:** approximately 580 lines
- **Depends on:** nothing
- **Status:** in work
