# Writing guide for the documents

All Markdown documents in `docs/` and all tickets are written in ASD-STE100 Simplified Technical English (STE). This guide lists the rules that the project applies and the technical names that it permits. Code, Javadoc, and commit messages follow [CONTRIBUTING.md](../CONTRIBUTING.md), not this guide.

## Scope

The rules apply in 3 tiers:

- Strict STE, with the approved words and the technical names of this guide. This tier applies to the acceptance criteria, the tickets, the decisions and the glossary of the architecture document, and the documents for the users.
- The STE rules without the dictionary. This tier applies to the plans, the reasons for a decision, the open questions, the risks, the proposals, CONTRIBUTING.md, and the design guide. The sentence rules apply, and the writer can use a word outside the approved list when the word is clear.
- Exempt: the code, the Javadoc, the commit messages, the PR descriptions, the agent prompts, and the skills.

## Language rules

- Use approved words only. Examples: *must* (not *should*), *can* (not *may* or *might*), *make sure* (not *ensure* or *verify*), *permit* (not *allow*), *make* (not *create*), *give* (not *provide*), *through* (not *via*), *for example* (not *e.g.*). Do not write *etc.*: list the items.
- An acceptance criterion uses *must*, not *shall*. The requirement form "the system shall ..." is not STE.
- Use the active voice, the simple present for descriptions, and the imperative for instructions.
- Do not use -ing verb forms, perfect tenses, idioms, or contractions.
- Put an article before each noun.
- A sentence in a description has 25 words or less. A sentence in a procedure or in an acceptance criterion has 20 words or less.
- A paragraph has one topic and 6 sentences or less.
- Use a vertical list for 3 or more items.
- Write numbers as numerals.

## Names and references

- Name a building block by its responsibility, for example *the connection resolver*. Do not name a Java class or interface. A code identifier appears only when it is a contract for an operator or for the build: a property, an environment variable, a jar, a port, a collection, or a package. A product or framework name that marks a selected technology, for example Spring RestClient or Quartz, is a technical name.
- Do not name Jira tickets in a document, because ticket numbers change and tickets are removed. A ticket links to a decision number or to a section heading of [architecture.md](architecture.md). A story is named by its subject, for example *the authentication story*.
- "(decision 11)" points to the numbered list in [architecture.md, section 7](architecture.md#7-architecture-decisions). The numbers do not change and are not used again.
- An architecture document gives the target design. It does not tell the state of the code, and it has no status markers, dates, or commit hashes. The code and the git history give the state.
- Give each term 1 meaning. When a word has more than 1 meaning in the project, write its qualifier each time. Examples:
  - *database login* (the MongoDB username and password of core) and *admin login* (the login of an OpenCelium user). A *log* is a different thing.
  - *database user*, *OpenCelium user* and *system user*.
  - *master key*, *setting key* and *env file key*.
  - *owner* of a file (on the host) and *owner* of a setting or of a secret (the installation or a tenant).
  - *MongoDB connection* and *broker connection*.

## Technical names

STE permits technical names and technical verbs that are standard in the industry. The documents use them as they are. A new industry term that STE does not approve is added to this list before use. The groups:

- Domain: invoker, connector, workflow, node, edge, graph, DAG (directed acyclic graph), trigger, tenant, current tenant, tenant document, reserved value, principal, Service Portal, OCEL, Global Params.
- Execution: job message, event, checkpoint, state machine, breakpoint, debugger, promise, future, virtual thread, scheduler, dispatcher, transport, snapshot, payload, codec, spool, background task.
- Software structure: module, library, jar, package, class, bean, interface, SPI (service provider interface), API, REST, JSON, endpoint, frontend, plug-in, runtime, default, log, application log.
- Documentation: building block, cross-cutting concept, runtime view.
- Protocols: WebSocket, JWT, OIDC, LDAP, HTTP(S), AMQP, broker, queue, TCP, DNS, `ldap` (a URL form), `ldaps`, StartTLS, TLS, CA (certificate authority), trust store (of the JVM).
- Data: database, collection, document, client, connection pool, cluster, credential, secret, setting, property, environment variable, yml file.
- Cryptography: root key, master key, DEK (data-encryption key), envelope encryption, AES-256-GCM, IV (initialization vector), plaintext, ciphertext, crypto-shredding, signature, signing key, HS256, associated data, key canary, key material, random (bytes), cryptography, public key, SHA-256, SHA-1, HMAC-SHA1.
- Access control: user, group, role, ACL (access-control list), RBAC (role-based access control), token, session, claim, claim mapping, 2FA/TOTP, provisioning, onboarding, offboarding.
- Products and tools: Spring Boot, Gradle, MongoDB, RabbitMQ, Kafka, SQS, Quartz, ArchUnit, Testcontainers, Mockito, n8n.
- Technical verbs (1): execute, deploy, dispatch, encrypt, decrypt, wrap, unwrap, authenticate, authorize, log in, publish, subscribe, schedule, configure.
- Technical verbs (2): scan, ping, parse, map, cache, mock, inject, mount, rotate, resume, pause, delete, boot, port (code from the legacy system).
- Process: SDD (spec-driven development), spec (specification), plan, task list, task, criterion, gate, lifecycle, pilot, definition of done, constitution, template, follow-up, assumption.
- Agents: LLM (large language model), agent, subagent, prompt, system prompt, context, skill, hook, slash command, model, tool, frontmatter, finding.
- Build: CI (continuous integration), linter, formatter, Spotless, commitlint, OpenAPI, OpenAPI document, API documentation, contract, diff, pull request, PR (pull request), commit, branch, refactoring (a change to the code that does not change its behaviour), starter (of Spring Boot).
- Technical verbs (3): review, approve, merge, squash, lint, anchor, draft, commit, push, resolve.
- Setup: wizard, step, screen, prompt, question, answer, setup file, value, menu, option, box, summary, subcommand, flag, placeholder, help text, setup state, launcher, phase, handover, file plan, renderer, batch mode, exit code, allow-list, filter, retry, timestamp, fail-fast, admin marker, env reference, environment snapshot.
- Terminal: terminal, console, shell, stdin, standard input, standard output, standard error, piped input, SSH, Enter, Ctrl+C, terminal library, scripted console, script, argument (command line), progress bar, backtick, backslash, carriage return, line feed, whitespace, echo (of the typed characters), escape code, control character, bidi control, Windows Terminal.
- Host: host, platform, CPU, Linux, macOS, Windows, Ubuntu, Debian, x86_64, arm64, systemd, unit file, launchd, plist, `sc.exe`, sudo, root, system user, service, PATH, permissions, owner, data directory, env file, tarball, license, Docker, Docker Compose, image (Docker image), layer (image layer), VM (virtual machine), distribution, working directory, core instance, `mongod`, `mongosh`, browser, backup, upgrade, migration, journal (of systemd).
- Data (2): URI, URL, byte, MB (megabyte), driver, repository, database dump, port (network), host name, IP address, IPv6 address, route, header (HTTP), status code (HTTP), HTTP client, issuer, percent-encoding, system property, bootstrap value, bootstrap property, bootstrap secret, environment (of a process), digit, hyphen, query, field (of a document or of a JSON body), error code, response (HTTP), unique index, partial index, upper case, lower case, TTL index (time-to-live index), collation, problem details (RFC 9457), ISO 8601, UTC, virtual host (of an AMQP broker), runtime setting, installation setting, tenant setting, secret setting, setting registry, settings service, secret storage, secret reference, secret provider, setting definition, advanced item (of a configuration), timeout, proxy, Base32.
- Access control (2): admin (administrator), default admin, username, password, login (noun), refresh (noun), logout (noun), login strategy, session JWT, refresh token, email, API key, protected endpoint, authentication provider, authentication manager, security filter chain, bearer token, entry point (of Spring Security), JWT encoder, JWT decoder, OAuth2, CSRF (cross-site request forgery), CORS (cross-origin resource sharing), cookie, JWT header, server session, refresh chain, main chain, session record, authority (of Spring Security), authorization manager, method security, access-denied handler, installation admin (a permission rule), identity provider (IdP), OIDC provider, ID token, issuer URL, client ID, client secret, discovery document (of OIDC), state (of OIDC), nonce, audience (of a token), OIDC link, email-link option, login code, login options, display name, SAML, login record, login verifier, login-code chain, PKCE (proof key for code exchange), PKCE verifier, redirect login, redirect URI, redirect (noun), exchange (noun), authorization request, token request, LDAP directory, LDAP server, LDAP account, LDAP password, LDAP configuration, LDAP link, LDAP OpenCelium user, DN (distinguished name), bind DN, bind password, LDAP bind (noun), user search base, user search filter, attribute (of an LDAP account), entry (of an LDAP directory), plain-LDAP option, local OpenCelium user, second factor, authenticator app, TOTP secret, TOTP code, time step (of TOTP), TOTP setup, TOTP challenge, challenge record, TOTP data, TOTP block, recovery code, otpauth URI, QR code, WebAuthn, SMS.
- Software structure (2): seam, dependency (of a class or a package), dependency cycle, feature package, sub-package, published type, package rule, feature declaration, annotation (of Java), array, map (a Java type of keys and values), optional value, superclass, subclass, embedded class (a class of the code of OpenCelium in a field of a document), runner (application runner, command runner, tenant runner, completion runner), singleton, Spring context, logger, log level, binder (Spring Boot binder), post-processor, thread, scoped value, thread-local variable, task executor, task scheduler (of Spring), task decorator, servlet filter, MDC (mapped diagnostic context), log pattern, loader (signing-key loader), reader (env file reader), exception handler, endpoint group.
- Class design: entry point (the role of a class), service (the role of a class), client (the role of a class), stored type, value type, result type, command (a value), collaborator, constructor, controller, listener, job, record (of Java), sealed interface, design pattern, strategy, registry.
- Invoker format: invoker format, XML, XML form, JSON form, XSD (XML schema definition), JSON schema, element (of XML), root element, parent element, child element, list element, attribute (of XML), namespace (of XML), depth (of XML), document type definition, external entity (of XML), syntax error, upload (a file, verb and noun), check endpoint, check result, line number, path (of an error), required data, item (of an invoker), secret flag, secret item, placeholder (of an invoker), authentication method (of an invoker), kind (of an authentication method or of a body), API username, API password, client-credentials flow, authorization-code flow, token URL, scope (of OAuth2), token parameter, lifetime (of a token), operation (of an invoker), test operation, connector test, HTTP method, path parameter, query parameter, query value, query string, required flag, body (of a request or of a response), media type, multipart, form body, GraphQL, query text, variable (of a GraphQL query), child field, text field (of an `xml` body), field default, success status, failure rule, body condition, license text, icon (of an invoker), case-sensitive.
- Test: unit test, slice test, integration test, full-application test, end-to-end test, hand test, fake, fixture, test matrix, mock.
- Products and tools (2): SnakeYAML, Logback, YAML, Jackson, JDK, JVM, MockMvc, Spring Boot Actuator, Spring Modulith, Spring Security, Spring Data, Spring LDAP, Tomcat, Nimbus, JJWT, curl, Vault, Microsoft Entra ID, Okta, Keycloak, Google, Microsoft Active Directory, OpenLDAP, Swagger UI.
- Technical verbs (4): type (on the keyboard), download (a file, verb and noun), install, probe, hash, mask, prompt, skip, run (a command or a service), print, generate, roll back, stage, render, bind, cancel, confirm, serialize, detect, decode, pin (a version), listen (a port), back up, log out, refresh (a session), expire, sign (a token), zero (the bytes of a key or of a plaintext), redirect (a browser), link (an account to an OpenCelium user), exchange (a code for a token), bind (to an LDAP directory), search (an LDAP directory).
