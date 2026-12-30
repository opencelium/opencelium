# 25. The build rule for the secret fields examines the name and the type of a field. The build rule for the tenant documents examines each read and each write of a collection

*(Extends decisions 13, 15, 16, 20 and 21.)*

*Why:* [6.9](../architecture.md#69-build-checks) names the 5 build rules, but it does not say what each rule examines. A rule without an exact limit stops code that the design accepts, or it passes code that breaks the design (decision 21). A field for a password hash or for a token ID has a secret word in its name and holds no secret. An index is not a tenant document, and the data of the installation is outside the tenant rule (decision 20). A permit for a full package also passes the tenant documents that the package gets later.

- **The secret fields.** The rule examines each text field and each byte field of a `@Document` class. The fields of a tenant document without the annotation, of a superclass, of a subclass, and of each embedded class are also in the rule. A text in a list, in an array, in an optional value, or in a map value is also a text field. The secret words are `password`, `secret`, `token`, `credential`, `apikey`, `privatekey`, `passphrase`, `signaturekey`, and `accesskey`, in upper case or in lower case.
- **The permitted fields.** The rule permits a field with a secret word in 2 cases. The field has the type of the secret reference, or its name ends with `Hash` or `Id`.
- **The tenant documents.** The rule examines each read and each write of a collection outside the tenant-document access. A repository interface of Spring Data is also in the rule.
- **Outside the tenant rule.** The index operations are outside the rule. The tenant-document access makes the indexes of a tenant collection (decision 83). The building blocks that keep the data of the installation are outside the rule, and [6.9](../architecture.md#69-build-checks) names each one. The building blocks of the MongoDB connection are also outside the rule.
- **The 3 exceptions.** The 3 exceptions of [6.9](../architecture.md#69-build-checks) do not change (decision 16).
- **The modules.** The rules for `@Value` and for the cryptography apply to each module. The other 3 rules apply to `core` only, because only `core` has a database.
