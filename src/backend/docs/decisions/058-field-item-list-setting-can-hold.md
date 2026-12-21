# 58. A field of an item of a list setting can hold a list of sub-items. Each sub-item has text fields with fixed names

*(Extends decisions 24 and 32. Changes the clauses of decisions 30, 31 and 51 on the value that a field of an item holds, for a list of sub-items only.)*

*Why:* The role map of an LDAP configuration or of an OIDC provider holds many groups, each with 1 role. Decisions 30, 31 and 51 give a field of an item 1 value, 1 secret or a list of texts. An LDAP group is a DN with `=` and `,`, so a text "group=role" needs an escape rule that each admin must know. In a JSON object with the groups as field names, 2 DNs of 1 group can differ in their letters and give 2 fields. A group can also contain `.` or start with `$`, and MongoDB limits the use of such a field name. A list of sub-items is a form of field, so the settings package still knows no feature (decision 24).

- **The list of sub-items.** A field of an item of a list setting can hold a list of sub-items. A sub-item has text fields only, and the setting definition gives the name of each text field. Thus no text of a sub-item is a field name in the settings document.
- **The number of sub-items.** The setting definition gives the smallest and the largest number of sub-items of the list.
- **An optional field.** The field can be an optional field (decision 51). An item without that field has no list.
- **A sub-item.** A sub-item has no ID, no secret, no default and no list. The ID field and the secret field of an item are not lists of sub-items (decision 31). A change gives the full list of sub-items of each item (decision 30).
- **The 2 checks.** The settings service examines the form of the list before it applies the rule of the feature (decision 32). The rule of the feature examines the values of the sub-items (decision 30). The settings package knows no feature (decision 24).
- **The first field.** The first field with a list of sub-items is the role map of `ldap.directories` and of `oidc.providers` (decision 59).

*(The role map and the role mapping are in decision 59.)*
