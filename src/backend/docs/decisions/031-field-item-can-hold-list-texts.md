# 31. A field of an item can hold a list of texts, and a field can have a default. The address of a secret can be a list of texts

*(Extends decision 30. Changes its clause on a kept secret, for an address that is a list of texts.)*

*Why:* An LDAP configuration has 1 or more server URLs, and core sends the bind password to each of them. Decision 30 gives the secret of an item 1 address in 1 text. If 1 text holds all the server URLs, core cannot find the server URL that is new. With a list of texts, core compares each server URL with the stored server URLs, so a kept secret goes to no new address. Some fields, for example the email-link option or the timeout of an LDAP server, must have a value when the admin gives none. If the feature applies that default, a read of the settings API does not show the value that core uses.

- **A list of texts.** A field of an item can hold a list of texts. The setting definition gives the limits for each text, and it can limit the number of texts. The ID field and the secret field are not lists. The settings package knows no feature (decision 24).
- **The address of a secret.** The address of the secret of an item can be a list of texts. Each text of the list is then 1 address of that secret.
- **A kept secret.** An item keeps its secret only when the stored item has each text of the address. Core compares the texts exactly. An item with a new text in the address must give the secret again. An item that removes a text, or that gives the same texts in another order, keeps its secret. Thus core sends a kept secret only to an address of that secret (decision 13).
- **The default of a field.** A field of an item can have a default. The ID field and the secret field have no default. An item of a change must give each field without a default. The secret field is the exception: an item without a secret keeps its secret (decision 30).
- **Where the default applies.** The settings service gives the default for an item without a value in that field. The default applies in a read of the settings API and in the read of a feature. It also applies when the rule of the feature examines a change (decision 32).
- **The first setting.** The first setting with a list of texts is `ldap.directories`, an installation setting (decision 20). Its server URLs are the address of the bind password. Its timeout is a field with a default.

*(The rule of a feature that uses the secret of a change is in decision 32. An optional field without a default is in decision 51. A field with a list of sub-items is in decision 58.)*
