# 32. The rule of a feature can send the secret of a change to the address of that secret, before the change applies. Each request of the rule has a time limit

*(Extends decisions 13, 24 and 30.)*

*Why:* A wrong bind DN or a wrong bind password stops each LDAP login, and the admin sees this only at the next login. A bind before the change shows the fault in the response to the change, and a refused bind changes nothing. A separate test endpoint is a second path next to the settings API (decision 30). The rule of a feature runs before the settings document changes, so it is the place for the bind. No decision says that a rule can send a secret to another system, and decision 13 permits a plaintext only at its use. The rule examines the configuration of the change, so its time limit is the timeout of the change and not the stored one.

- **The secret of a change.** The secret of a change is the secret that an item of the change gives, or the secret that the item keeps (decision 30).
- **The use.** The rule of a feature can send the secret of a change to another system, to examine the value of the change. The rule sends the secret only to the address that the same item of the change gives.
- **The order of the checks.** The settings service examines the form of the change and the kept secrets before it applies the rule of the feature (decisions 30, 31). The settings service gives the rule the stored value that it examined, from 1 read of the settings document. Thus the rule of the feature gets no kept secret for a new address.
- **The plaintext.** The rule reads a kept secret through the secret provider SPI at the moment of use, and it zeroes the bytes after use (decision 24). The rule and the building block that sends the secret keep no copy of it after the check (decision 13).
- **A refused change.** When the other system refuses the secret, or when no address answers, the change is not valid, and core changes nothing (decision 30). The error `invalid-settings` gives the setting key and a problem of the feature (decision 23). The problem is a fixed code. No response and no log line shows the secret or an answer of the other system.
- **The time limit.** Each request of the rule to another system has a time limit. When the change gives that time limit, the rule uses the value of the change and not the stored value. For a field that the change does not give, the default applies (decision 31).
- **The first rule.** The first rule that sends a secret is the rule of `ldap.directories`. It binds with the bind DN and the bind password of the change, at the server URLs of the change in their order. The timeout of the change limits each request to an LDAP server.

*(The encryption of a connection that carries a secret stays on the [open decisions](../architecture.md#open-decisions) list.)*
