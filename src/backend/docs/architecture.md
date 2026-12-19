# Backend architecture

This document tells how the OpenCelium backend is made and why. It gives the target design. It does not tell the state of the code. The contribution rules that come from this structure are in [CONTRIBUTING.md](../CONTRIBUTING.md).

## Contents

- [1. Introduction](#1-introduction)
- [2. Solution strategy](#2-solution-strategy)
- [3. Building block view](#3-building-block-view)
  - [3.1 Level 1: the 4 modules](#31-level-1-the-4-modules)
  - [3.2 Level 2: common](#32-level-2-common)
  - [3.3 Level 2: execution](#33-level-2-execution)
  - [3.4 Level 2: core](#34-level-2-core)
  - [3.5 Level 2: worker](#35-level-2-worker)
- [4. Runtime view](#4-runtime-view)
  - [4.1 Core starts](#41-core-starts)
- [5. Deployment view](#5-deployment-view)
  - [5.1 The deployment shapes](#51-the-deployment-shapes)
  - [5.2 Deployment modes](#52-deployment-modes)
  - [5.3 Transport detection rules](#53-transport-detection-rules)
- [6. Cross-cutting concepts](#6-cross-cutting-concepts)
  - [6.1 Domain model](#61-domain-model)
  - [6.2 Transport SPI and events](#62-transport-spi-and-events)
  - [6.3 Tenancy](#63-tenancy)
  - [6.4 Configuration placement](#64-configuration-placement)
  - [6.5 Secrets and keys](#65-secrets-and-keys)
  - [6.6 Persistence](#66-persistence)
  - [6.7 Authentication and authorization](#67-authentication-and-authorization)
  - [6.8 Test concept](#68-test-concept)
  - [6.9 Build checks](#69-build-checks)
- [7. Architecture decisions](#7-architecture-decisions)
  - [Open decisions](#open-decisions)
- [8. Glossary](#8-glossary)

## 1. Introduction

OpenCelium is a platform for API integration and workflow automation, similar to n8n. Users add **invokers**, configure **connectors**, and make **workflows**. A workflow gets data from one API, changes the data, and sends the data to another API. A workflow has 2 flow operators: **IF** for decisions and **LOOP** to do the same steps for each item of a collection. The terms are in the [glossary](#8-glossary).

## 2. Solution strategy

The platform has 2 different workloads:

1. **Management.** Users make connectors, design workflows, and schedule them. This workload is interactive and has a low volume.
2. **Execution.** Workflows execute: they call APIs, evaluate IF nodes, and go through LOOP nodes. This workload is like a batch job and grows with the data volume.

The architecture keeps these 2 workloads apart. All other structure comes from this separation. The strategy in short, with the decision that records each line:

- A modular monolith. The compiler enforces the module boundaries (decision 1).
- One build and 2 deployment shapes. Core finds the shape at runtime (decisions 2, 4).
- The engine is a library. The applications are thin hosts (decision 3).
- Promise-based dataflow execution, with checkpoints (decisions 8, 12).
- Workers without state. Each job message is self-contained (decision 9).
- The tenant context is in each tenant document, each job message, and each event (decisions 11, 15).
- Configuration in 2 places, and envelope encryption for the secrets (decisions 13, 14, 17).
- Authentication is a plug-in, separate from authorization (decisions 7, 10, 18).

## 3. Building block view

### 3.1 Level 1: the 4 modules

```mermaid
flowchart TB
    core["core<br/>Spring Boot application<br/>oc-app.jar, port 9090"]
    worker["worker<br/>Spring Boot application<br/>oc-worker.jar, port 9091"]
    execution["execution<br/>library: engine, nodes, IF, LOOP"]
    common["common<br/>library: workflow model, contracts, DTOs"]
    core --> execution
    worker --> execution
    execution --> common
```

Dependencies point only down. No module depends on `core` or on `worker`. A block that fits 2 modules goes to the lower module, because the lower position keeps more options open. The placement rules for new code are in [CONTRIBUTING.md, section 8](../CONTRIBUTING.md#8-backend-code-standards).

| Module | Type | Function |
|---|---|---|
| `common` | Library (plain jar) | The shared vocabulary: the workflow model (workflows, nodes, edges) and the invoker and connector descriptors. Also the access-control model (access levels, ACL entries) and the DTOs that core and the workers exchange (execution requests and results). The module has almost no framework dependencies, on purpose. See [3.2](#32-level-2-common). |
| `execution` | Library (plain jar) | The workflow execution engine, built on promise-based dataflow (decision 8). The module is not an application. Its beans are under `io.opencelium.execution`. The application that embeds the engine scans this package. See [3.3](#33-level-2-execution). |
| `core` | Spring Boot application, `oc-app.jar`, port 9090 | The management application. Only core uses MongoDB: with one static connection in `self-host` mode, and through the tenant catalog in `cloud` mode (decision 11). See [3.4](#34-level-2-core). |
| `worker` | Spring Boot application, `oc-worker.jar`, port 9091 | An engine host without state, fully isolated. The worker has no MongoDB access and no persistent state. Local log files are a temporary spool. The only purpose of the worker is to add execution capacity. See [3.5](#35-level-2-worker). |

Level 2 shows the blocks of each module and the package of each block. The 4 modules are fixed. A new feature becomes a package in one of them. It does not make a new module and does not change the dependency direction.

### 3.2 Level 2: common

The module `common` holds contracts only, with almost no framework dependencies.

| Block | Responsibility | Package |
|---|---|---|
| **Workflow model** | The node and edge model, and the node types, with Wait-for-Human. | `common.workflow` |
| **Descriptors** | The invoker and connector descriptors. The invoker descriptor is the invoker model, with 1 type for each term of the invoker format (decision 37). | `common.invoker`, `common.connector` |
| **Invoker format** | The description of the invoker format gives each element, each attribute, each type, and each fixed list. The XSD file and the JSON schema of the format come from it (decision 37). | `common.invoker` |
| **Access-control model** | The access levels View, Execute, Edit, Delete and Admin, with their order. The subject of an ACL entry, and the ACL entry. The access level that the owner and the ACL entries of a resource give to 1 OpenCelium user (decisions 7, 41). | `common.acl` |
| **Tenant context** | The tenant identifier, with the reserved values `self-host-tenant` and `system`, and the check of a tenant ID from outside core (decisions 11, 15). | `common.tenant` |
| **Kept values** | The contract of the kept values of a connector, with 2 operations. The first operation gives the valid kept values of 1 connector, and it sends the authentication steps for a missing kept value. The second operation ends the connector session. The building block of the authentication steps gets the implementation with each call (decision 53). | `common.connector` |
| **Secret contract** | The secret provider SPI and the secret reference. A secret reference does not show the value. | `common.secret` |
| **Transport contract** | The transport SPI, the job message, and the event vocabulary: results, logs, state, variable updates, heartbeat, audit. | `common.transport` |

### 3.3 Level 2: execution

The module `execution` is the engine library. It is identical in the 2 applications.

| Block | Responsibility | Package |
|---|---|---|
| **DAG Scheduler** | Data and control dependencies decide the order. Independent nodes and loop iterations execute at the same time. A limit applies for each external system. Writes to the same connector stay in order, if the branch is not marked as parallel-safe. | `execution.engine` |
| **Workflow Executor** | The promise graph: prepare and execute (decision 8). It executes the nodes and the IF and LOOP operators. | `execution.engine` |
| **Node types** | Connector operation, raw request, IF, LOOP, and wait. | `execution.node` |
| **State machine** | The execution states, the checkpoints, and the graph reconstruction (decision 12). | `execution.state` |
| **Debugger** | Debug sessions, breakpoints, pause and continue. | `execution.debug` |
| **Request Builder** | It evaluates the OCEL expressions and builds the request. HTTP(S) through Spring RestClient is the first protocol. The design permits other protocols. It gives the address of a request URL, without a secret (decision 50). It makes the prepared request of 1 operation from the values of a connector (decision 49). It puts the value of each step item into the request (decision 53). | `execution.request` |
| **Request client** | It sends 1 prepared request with the limits of 1 request, and it follows no redirect. It gives the reason and the status code (decision 49). It selects the proxy for the host of each request, from the proxy of the connector and the no-proxy hosts. It uses Spring RestClient on Apache HttpClient (decision 52). It gives the text that each path of a caller finds in a response, for example the path of a step reference (decision 53). | `execution.request` |
| **Authentication steps** | It sends the authentication steps that 1 request needs, in the order of the step references, and then that request. Before the first request, it compares the address of each request with the accepted addresses. It gives the values of the step items to the Request Builder (decision 53). | `execution.authentication` |
| **Path dialect** | It parses a path of an invoker: `body.$` or `header.$`, then a JSONPath of the Jayway dialect without the filter `=~`. It uses Jayway JsonPath and refuses a path outside the dialect (decision 37). It also tells if a path is a definite path, a path that names 1 place (decision 39). The invoker check of core and the engine read each path through it. It also reads a step reference: the step ID and the path (decision 38). | `execution.path` |
| **Execution logger** | The log stream of one execution. It writes the stream to local files (the spool) and sends it as events. | `execution.logging` |

### 3.4 Level 2: core

The module `core` has one package for each feature (modular monolith, decision 1).

| Block | Responsibility | Package |
|---|---|---|
| **Security filter chain** | 3 security filter chains authenticate the tokens that core issues (decisions 18, 28). The refresh chain applies to the refresh and the logout, and it accepts only a refresh token. The login-code chain applies to the exchange of a login code, and it accepts only a login code. The main chain applies to each other request, and it accepts only a session JWT. The session service starts, refreshes, and ends the sessions. The login strategies are plug-ins and depend on the deployment mode: local (with 2FA/TOTP), LDAP, OIDC, and Service Portal (decision 10). | The 3 security filter chains, the session service and the endpoints of the session in `core.auth.session`. The endpoint of the login, the selection of the login strategy and the local login strategy in `core.auth.login`. The types that the sub-packages share in `core.auth`. |
| **OIDC login** | The OIDC login strategy keeps 1 login record for each OIDC login (decision 29). The OIDC client reads the discovery document of an IdP, sends the authorization request with PKCE and the token request, and examines the ID token. The OIDC client has no endpoint, no database access, and no setting. With role mapping, the OIDC login strategy reads the groups of the person from the group claim of the examined ID token (decision 59). It gets the roles from the role mapping and gives only the roles to the user feature. The items of `oidc.providers` hold the group claim and the role map as optional fields (decisions 51, 58). | `core.auth.oidc` |
| **LDAP login** | The LDAP login strategy reads the LDAP configuration at each LDAP login. The LDAP client binds to an LDAP server and searches the LDAP directory, with a time limit for each request. The LDAP client has no endpoint, no database access, and no setting. With role mapping, the LDAP client also does the group search for an LDAP account, with the bind DN (decision 59). The block compares each group DN with the DNs of the role map. 2 DNs that name the same entry are the same group. The LDAP login strategy gets the roles from the role mapping and gives only the roles to the user feature. The items of `ldap.directories` hold the group search base, the group search filter and the role map as optional fields (decisions 51, 58). The rule of the setting examines these fields and sends no request for the group search (decision 32). | `core.auth.ldap` |
| **Role mapping** | The part of role mapping that the LDAP login and the OIDC login share (decision 59). It holds the fields of the role map for the settings of the 2 logins. The role map is a list of sub-items, each with 1 group and 1 role (decision 58). Its rule refuses a role map that is not valid, for example with a role other than `ADMIN` or `MEMBER`. It calculates the roles of a login from the groups of the person and the role map. A person without a mapped group gets only `MEMBER`. It has no endpoint, no database access and no setting of its own. It uses no login strategy, and the 2 login strategies use it. | `core.auth.rolemap` |
| **TOTP of the local login** | The TOTP layer of the local login strategy (decision 10). After a correct password, it gives a TOTP challenge to a local OpenCelium user with TOTP on. It keeps 1 challenge record for each TOTP challenge (decision 35), and it deletes the challenge records of 1 OpenCelium user when the user feature ends the sessions of that OpenCelium user. Its endpoints start and confirm the TOTP setup, complete the local login, and turn off TOTP. It generates the recovery codes and declares the setting `totp.max-wrong-codes`. The TOTP building block makes a TOTP secret, gives its otpauth URI 1 time, and compares a TOTP code with a TOTP secret (decision 34). The start of a TOTP setup finds no OpenCelium user for a user document with the delete mark (decision 60). | The TOTP layer in `core.auth.totp`. The TOTP building block in `core.secrets`. |
| **Own account** | A local OpenCelium user changes its own password and its own email with its current password. The change needs a session JWT and no role. The user feature compares the current password with the password hash, and it writes the change with 1 conditional update. A new password follows the password rules. It ends each TOTP challenge and each session of the OpenCelium user, but not the session of the request, through the contract of the end of the sessions (decision 56). In the cloud mode, the Service Portal keeps the password and the email, so core refuses each change. | The endpoints of the own account in `core.auth.account`. The password rules and the form of an email in `core.user`. |
| **Access control** | RBAC and ACL enforcement, with one authorization manager (decision 7). The method security of Spring Security applies a permission rule to an endpoint, for example the rules "installation admin" and "tenant admin" (decisions 22, 41). For the settings API, the method security accepts a sender who passes 1 of these 2 rules. The settings feature then asks the access control for each rule. It refuses a change of an owner whose rule the sender does not pass (decision 51). For a resource with an ACL, the access control adds the rule "tenant admin" to the access level of the access-control model. It gives the access level of the sender and the access condition of a query (decision 41). It holds the stored form of the ACL entries: the names of the stored fields, and the 1 mapping between the stored list and the access rule. The service of a feature gives it the owner and the ACL entries of the resource, and names the necessary access level. The access control refuses an access level that is too low, and the access-denied handler writes the response (decision 23). It also has the rule of the icon of an OpenCelium user: only that OpenCelium user changes it (decision 42). It holds the 2 roles `ADMIN` and `MEMBER`. The rule "member" permits the make of a resource to an OpenCelium user with 1 of the 2 roles (decision 55). The rule "tenant admin" with the stored sender reads the lock state and the roles of the sender from the database through a contract that the user feature implements (decision 56). The delete of an OpenCelium user asks this rule a second time, after its first write (decision 60). For the stored sender, a user document with the delete mark counts as a deleted OpenCelium user. | `core.authz` |
| **Share** | The rules of a share of 1 resource with an ACL, for each feature with an ACL. The share reads the body of an access endpoint and finds its OpenCelium user in the current tenant. It applies the owner rule, makes the changed ACL list, and writes the log line. It declares 1 contract, and the feature of each resource with an ACL implements it on its own collection (decision 16). The contract gives the owner and the stored ACL list only for a sender with Admin. It replaces the list with 1 conditional write that keeps the revision number (decision 41). The features with an ACL use the share, and the share uses no feature with a resource (decision 36). | `core.share` |
| **Users** | The OpenCelium users of a tenant, with the password hash and never the password. Password changes and the first-admin command. The OIDC links of an OpenCelium user, and the rules that find or make the OpenCelium user of an OIDC login. The LDAP link of an OpenCelium user, and the rules that find or make the OpenCelium user of an LDAP account. A new OpenCelium user of an LDAP login or an OIDC login gets the role `MEMBER` (decision 55). With role mapping, the login strategy gives the roles of each login (decision 59). The user feature writes them for an external OpenCelium user only. When that write removes `ADMIN` from the last unlocked admin, the OpenCelium user keeps `ADMIN`, and core writes a warning to the application log. The TOTP field of the user document (decisions 34, 35). It holds the state of TOTP, the secret references, and the last accepted time step. It also holds the wrong-code count and the end of the TOTP block. The user repository is on the tenant-document access (decision 16). The access rule of the icon of an OpenCelium user, through the access contract of the icons (decision 42). The short user list gives the user ID, the username and the icon fingerprint of each OpenCelium user of the tenant to each OpenCelium user with a session JWT. The user feature implements the contract of the stored sender (decision 56). An admin lists the OpenCelium users and makes a local OpenCelium user, and the response to the make shows the generated password 1 time (decision 57). An admin changes the email, the roles and the lock state of an OpenCelium user. Core refuses a change of the roles of a mapped OpenCelium user with the status code 409 (decision 59). For this check, the user feature declares a contract that tells if a link of an OpenCelium user has role mapping. The LDAP login and the OIDC login implement it. Each tenant keeps 1 unlocked OpenCelium user with the role `ADMIN`: core writes a change, counts the unlocked admins, and undoes the change at 0. A lock ends each session of the OpenCelium user through a contract of the user feature. The TOTP layer of the authentication implements the contract: it ends each open TOTP login and each session of the OpenCelium user (decision 56). An admin resets the password of a local OpenCelium user. The response shows the generated password 1 time (decision 57), and the reset ends each open TOTP login and each session of the OpenCelium user through the same contract (decision 56). An admin resets the TOTP data of an OpenCelium user. Core removes the TOTP data with 1 conditional update, and then deletes the TOTP secret and the recovery codes through the secret provider (decision 34). An admin deletes an OpenCelium user and names a new owner for its resources (decision 60). The first write puts a delete mark on the user document. Then the delete asks the access control for the rule "tenant admin" with the stored sender a second time. A user document with the delete mark counts as a locked OpenCelium user for each login, each refresh and the last admin rule. The delete ends the sessions through the same contract, removes the TOTP data, deletes the icon, and deletes the user document last. The user feature declares the contract of the move, and the feature of each resource with an owner implements it. | `core.user`. The short user list in `core.user.directory`. The management by an admin in `core.user.admin`. |
| **Current tenant** | The tenant runner binds the current tenant of a request or a background task (decision 15). The request filter, the task decorator and each background task call it. The principal contract gives the tenant of a principal. The tenant-document access is the 1 path from a repository to its tenant documents. | `core.tenant` |
| **Tenant catalog** | The system database and the per-tenant Mongo connections (decision 11). | `core.tenant` |
| **Management** | CRUD of workflows, connectors, and invokers. The invoker importer. | `core.workflow`, `core.connector`, `core.invoker` |
| **Invoker check** | The check endpoint `POST /api/invokers/check` examines 1 invoker file, keeps nothing, and sends no request (decision 37). The XML parser reads the file in 1 pass, refuses a document type definition, and limits the depth. The rules of the invoker format examine the invoker model. The check result gives the JSON form of a valid file, or the errors with their codes. The block declares the installation setting `invokers.max-size-mb`. An old invoker file of OpenCelium 5 has no attribute `formatVersion`. At the check and at the upload, the converter makes an invoker of `formatVersion` 1 from it, in memory. The check examines the converted invoker, and core keeps no old XML text. The XML form of the converted invoker must not be larger than `invokers.max-size-mb`. The result gives the first 100 conversion warnings or less. A change of an invoker gets the same check, without a file. Core reads the JSON form of the changed invoker into the element tree of the invoker format. Each error gives the JSONPath of its part in place of a line number. | `core.invoker` |
| **Invoker storage** | The invoker repository keeps each invoker as a tenant document of the `invokers` collection, on the tenant-document access (decision 16). The invoker key is the document ID. A unique index keeps each invoker name unique for its owner. Each invoker document holds a revision number (decision 40). It also holds its owner and its ACL entries (decision 41). An upload and a make need the rule "member" (decision 55). Each operation of the invoker storage names its access level. A read and a download need View, a change needs Edit, a delete needs Delete, and the 2 access endpoints need Admin. Without an access level, the invoker does not exist for the OpenCelium user. An OpenCelium user with Edit changes the full invoker, 1 operation, or some parts of an invoker. Core keeps a change only when the stored invoker has the revision number of the header `If-Match`. An OpenCelium user with Delete deletes 1 invoker or a list of invokers. Core examines each invoker key of a list before the delete. With an unknown invoker key or an access level that is too low, core deletes no invoker. Core keeps no copy of a deleted invoker. The access endpoints `GET` and `PUT /api/invokers/{key}/access` show and set the ACL entries. A change of an ACL entry keeps the revision number. The list gives the invokers that the sender owns and the invokers that an ACL entry gives to the sender. With `all=true`, the list gives each invoker of the tenant to the tenant admin. The list and the read give the fingerprint of the icon of each invoker. View permits the read of the icon, and Edit permits the set and the removal of the icon, through the access contract of the icons (decision 42). A delete of an invoker also deletes its icon, after the invoker. Core does not delete an invoker that a connector uses. The access to each invoker comes first, and then a contract of the invoker feature gives the invoker keys that the connectors use (decision 47). The invoker feature gives the items of the config of an invoker to the connector feature through the published types of 1 sub-package (decision 44). For the read of a connector, 1 operation of these types names no access level. | `core.invoker` |
| **Connector storage** | The connector repository keeps each connector as a tenant document of the `connectors` collection, on the tenant-document access (decision 16). The connector key is the document ID. A unique index on the tenant, the owner and the connector name in lower case keeps each connector name unique for its owner. Each connector document holds its owner and its ACL entries, in the stored form of the access control (decision 41). It also holds a revision number, and a make gives the revision number 1 (decision 40). It holds the value of each public item as text, and a secret ID in place of the value of each protected item. The secret storage keeps the value of each protected item as 1 secret of the tenant (decision 45). A make needs the rule "member" (decision 55) and View on the invoker. It reads the items of that invoker through the published types of the invoker feature (decision 44). Each operation of the connector storage names its access level (decision 48). A read and the list need View, a change needs Edit, a delete needs Delete, and the 2 access endpoints need Admin. Without an access level, the connector does not exist for the OpenCelium user. The access endpoints `GET` and `PUT /api/connectors/{key}/access` show and set the ACL entries through the share. A change of an ACL entry keeps the revision number. The list gives the connectors that the sender owns and the connectors that an ACL entry gives to the sender, each with the access level of the sender. With `all=true`, the list gives each connector of the tenant to the tenant admin. A change of the fields or of the values is 1 conditional update with the revision number of the header `If-Match` (decision 40). A change of the values keeps each new secret, then writes the connector document, then deletes each replaced secret. A change of a value by an OpenCelium user who is not the owner must give each kept credential again (decision 46). A delete reads and deletes 1 connector document in 1 operation, then deletes its secrets. A delete of a list examines each connector key first, and with an unknown connector key core deletes no connector. The connector feature implements the contract of the invoker feature that gives the invoker keys that the connectors use (decision 47). An index on the tenant and the invoker key is for this contract. The connector document also holds the accepted addresses of the connector (decision 50). It also holds the result of the last connector test, and the test endpoint `POST /api/connectors/{key}/test` writes it (decision 49). It also holds the connector session: the kept values of the connector, each as 1 secret of the tenant. The connector feature implements the contract of the kept values, and each change that removes the test result also removes the connector session (decision 54). The body of each endpoint of the feature has a fixed limit, a value of the code (decision 13). | `core.connector` |
| **Proxy** | The global proxy of a tenant and the rules of the 2 proxy levels (decision 52). The block declares the tenant setting `proxy.servers` with the rule of its feature (decisions 30, 51). It holds the rules of the proxy fields for the global proxy and for the connector proxy. It gives the effective proxy of a connector, without the proxy password. The block has no endpoint and no collection. The connector feature uses it, and it uses the settings feature and no type of the connector feature (decision 36). | `core.proxy` |
| **Icons** | The icon endpoint `/api/icons/{kind}/{id}` sets, reads and removes the icon of 1 subject: 1 invoker or 1 OpenCelium user (decision 42). The access contract gives the access rule of each kind, and the feature of the kind implements it. The icon feature examines the upload, makes a clean PNG that fits in 256 × 256 pixels, and calculates its fingerprint. It keeps 1 tenant document of the `icons` collection for each icon, on the tenant-document access. The features of the subjects read the fingerprint of an icon and delete the icon of a deleted subject. A delete of an OpenCelium user deletes its icon before the user document (decision 60). | `core.icon` |
| **Execution quota** | The quota check for each execution. See the note below the table. | `core.subscription` |
| **Triggers** | Quartz, webhook, manual, and test. | `core.trigger` |
| **Execution Dispatcher** | It sends jobs through the transport SPI (decision 4). It enforces the quota. | `core.dispatch` |
| **Global Params storage** | Storage and resolution of the Global Params. | `core.variables` |
| **REST API and WebSocket gateway** | The REST API of each feature, under the path `/api`, with the error form of decision 19. A read of 1 resource gives the header `ETag`. A change of a resource with an ACL must have the header `If-Match` (decision 40). A change of an ACL entry has no header `If-Match` (decision 41). The read of an icon gives its fingerprint in the header `ETag`, and a set and a removal of an icon have no header `If-Match` (decision 42). The WebSocket gateway (STOMP, JWT handshake) with the live streams and the execution state API. | The REST API in each feature package. The gateway in `core.monitoring`. |
| **Log aggregation** | It reads the worker events and writes metadata and live status to MongoDB. | `core.monitoring` |
| **Notifications** | The notification channel SPI: email, Slack, and others. | `core.notification` |
| **Admin status** | Service and worker status, and the queued jobs. | `core.admin` |
| **Audit** | Append-only storage and a query API. | `core.audit` |
| **Settings** | The setting registry collects the setting definitions of the features. Each setting definition names the owner of its setting: the installation or a tenant (decisions 20, 51). The settings service reads and changes the installation settings in the `settings` collection. It reads and changes the tenant settings of the current tenant in 1 tenant document of the `tenant_settings` collection, on the tenant-document access (decision 51). The settings API `GET/PATCH /api/settings` gives the settings of the 2 owners (decisions 13, 19, 24). The rule "installation admin" permits the installation settings, and the rule "tenant admin" permits the tenant settings (decisions 22, 41, 51). A change gives the settings of 1 owner only. A setting can hold a list of items, and each item can hold 1 secret (decisions 30, 31). A field of an item can be optional, and a setting definition can name a field that the secret of an item must have (decision 51). A field of an item can also hold a list of sub-items with text fields, for example the role map of the role mapping (decisions 58, 59). The rule of a feature can examine a change at another system with the secret of the change (decision 32). | `core.settings` |
| **Keys** | The root key, the DEK wrap and unwrap, the generation guard, and the start canary (decision 14). The system DEK of the first start and the signing key of the installation (decision 17). The DEK of a tenant from its first secret (decision 14). The DEK access reads and writes it through the tenant-document access (decision 33). The token signature: it signs each token that core issues and examines each signature. | `core.secrets.keys` |
| **Secret storage** | The secret provider implementation (decision 14). It keeps each secret of the installation as a ciphertext in the `secrets` collection (decision 24). It keeps each secret of a tenant as a ciphertext in the `tenant_secrets` collection, as a tenant document on the tenant-document access (decision 33). | `core.secrets` |
| **Bootstrap configuration** | The `opencelium.*` bootstrap properties, the defaults, the env file reader (decision 26), and the failure analyzer. | `core.config` |
| **Multipart configuration** | The fixed limits of a multipart request for each endpoint of core. Tomcat keeps each part in memory and writes no part to a disk. The limits are values of the code, not bootstrap properties. | `core.config` |
| **MongoDB connection** | The connection resolver (decision 11), the client factory, and the start ping. | `core.config.mongo` |
| **Setup** | The launcher selects the wizard or the normal start, and it finds the configuration file. The wizard asks the bootstrap values in the terminal, before Spring, and writes the yml file and the env file (decision 26). The admin marker and the completion runner make the first admin (decision 27). | `core.setup` |

**Execution quota.** The total quota comes from the Service Portal in cloud mode, or from a license file in self-hosted mode. Core keeps the current usage encoded in MongoDB. To browse and to build is free at all times. The Execution Dispatcher enforces the quota for each execution. Test executions and debugger sessions also count.

### 3.5 Level 2: worker

The module `worker` holds the application wiring only. It grows nothing, on purpose. Its one block is the **Transport Endpoint**: it reads self-contained job messages from the broker and sends all output back as events.

## 4. Runtime view

### 4.1 Core starts

This scenario tells what occurs when core starts, in the order of the code. Each step stops the application with the report `APPLICATION FAILED TO START` if its check is not successful. The report names the property or the action. Before step 1, the launcher finds the configuration file, and the env file reader reads the env file next to it (decision 26).

1. The **defaults post-processor** adds the documented defaults for the bootstrap values that are not set:
   - the deployment mode `self-host`
   - the data directory
   - the MongoDB URI in self-host mode
   - the log pattern `logging.pattern.correlation` (decision 15)

   It writes one `(default)` line to the log for each applied default. It also writes a warning if the Boot 3 property `spring.data.mongodb.uri` is set.
2. The **bootstrap properties** bind and validate `opencelium.deployment-mode`, `opencelium.data-dir`, and `opencelium.master-key-file`.
3. The **data directory guard** makes the data directory if there is none. It makes sure that the directory is writable.
4. The **static connection resolver** reads `spring.mongodb.*` and validates the connection. It does not accept the settings that Boot ignores.
5. The **start-up ping** pings the server and lists the collections, with a 5 s timeout.
6. The **client factory** makes the Mongo client. Spring then makes its Mongo beans for the system database.
7. The **root-key resolver** finds the root key: `OC_MASTER_KEY`, then the file from `opencelium.master-key-file`, then `<data-dir>/master.key`. If no source has a key, it stops in cloud mode. In self-host mode it generates a new key file if the `keys` collection is empty, and it stops if the collection is not empty (decision 14).
8. The **key canary** unwraps the oldest wrapped DEK after Spring has made all beans. A wrong key stops the start here, not at the first secret that a workflow uses.
9. The **signing-key loader** reads the system DEK and the signing key from the database that the yml file names. It decrypts the signing key into memory. On a new installation it generates and stores the 2 keys. A stored signing key that does not decrypt stops the start (decision 17).

When Spring makes the beans, the **setting registry** collects the setting definitions of the features (decision 24). A setting key with 2 setting definitions stops the start, and the error names the setting key.

As the last step of the start, the **completion runner** makes the first admin of a self-host installation (decision 27).

Steps 1 to 3 and the env file reader are in `core.config`. Steps 4 to 6 are in `core.config.mongo`. Steps 7 to 9 are in `core.secrets.keys`. The setting registry is in `core.settings`. The launcher and the completion runner are in `core.setup`.

## 5. Deployment view

### 5.1 The deployment shapes

The 2 deployment shapes, monolith and distributed, are equal. Each shape must operate at all times. Core finds the shape at runtime. The shape is not a build variant and not a configuration property. One `./gradlew build` of one commit makes the monolith jar alone or the 2 jars, with the same version.

| Shape | Artifacts | Transport |
|---|---|---|
| **Monolith**, small installations | `oc-app.jar` (`:core:bootJar`) | `local`. Core selects it automatically when no broker is set. The Execution Dispatcher calls the executor in the same process. No infrastructure other than MongoDB is necessary. |
| **Distributed**, large installations | `oc-app.jar` and N × `oc-worker.jar` | `amqp`. Core selects it automatically when a broker connection is set. The broker connection is a runtime setting in the database. An administrator sets it through the UI or the API. Core applies it without a restart. The Execution Dispatcher publishes **self-contained jobs** to the broker (RabbitMQ or another AMQP broker). A job has the workflow snapshot, the credentials, and the Global Params. It is encrypted on the broker. Workers get the jobs with at-least-once delivery. They publish the results and the logs as events. |
| **Custom**, special environments | the same as distributed | `custom`. A transport SPI implementation from the user on the classpath replaces the automatic detection (Kafka, SQS, and others). |

There is **no HTTP dispatch path**, on purpose (decision 4). Workers read from the broker. They are not servers. The worker has an HTTP port (9091), but core does not dispatch through it. Live-run streams go to the frontend on this path: broker events, then Log aggregation in core, then the WebSocket gateway. WebSocket sessions are only in core. Worker memory does not supply them.

This is why the engine is a library. The same execution code compiles into the 2 applications. Thus local and brokered execution cannot become different. One rule keeps this true: execution features go to `execution`, and transport contracts go to `common`. They do not go directly to `core` or to `worker`.

### 5.2 Deployment modes

The deployment mode is the second axis. It is a bootstrap value in the yml file, `opencelium.deployment-mode`:

- `self-host`: one tenant, the default. A self-hosted installation has exactly one tenant.
- `cloud`: many tenants behind the Service Portal (decision 11).

**Tenancy and deployment shape are independent.** Each shape can operate with one tenant (self-hosted) or with many tenants (cloud, decision 11). The tenant ID travels in the job messages and in the events. Thus the transports and the workers do not have to know about tenants.

### 5.3 Transport detection rules

The rules (decision 4):

- A broker that is set but not reachable causes a **visible dispatch error**. Core does not change to `local` without a message. The admin status API shows the broker health.
- A change to `amqp` at runtime applies to new dispatches only. Local executions that are in progress complete in the same process.
- Test executions always use `local`.
- Workers read the broker address from the environment or from the yml file. They have no database and no UI. A move to a different broker thus also means a new deployment of the workers.

## 6. Cross-cutting concepts

### 6.1 Domain model

The terms are in the [glossary](#8-glossary). The project keeps the OpenCelium vocabulary on purpose. The domain terms carry team knowledge. Only the legacy code is not permitted (decision 6).

**Node types.** A workflow has 4 types of nodes:

- **Connector-operation node**: one operation of a configured connector.
- **Raw request node**: a request without an invoker and without a connector. The user specifies the target, the headers, and the body directly. HTTP(S) is the first protocol. The design permits other protocols as plug-ins.
- **IF node**: a decision. The data goes to one branch or to the other branch.
- **LOOP node**: the same steps for each item of a collection. The iterations can execute as parallel batches.

A fifth type, the **Wait-for-Human node**, stops the execution until a person answers (decision 12).

**Workflow graph rules.** A workflow is a true DAG, not a chain:

- **One or more start nodes.** A workflow can have more than one entry point. All start nodes become active when the workflow starts. In the promise model, a start node is a node whose input promises are complete at the start.
- **Fan-out and parallel paths.** The output of one node can go to more than one branch. The branches execute at the same time. Example: data from one API goes to 4 different APIs at the same time. Branches can come together in one end node. This is an AND-join: the end node waits for all branches. Branches can also go to their own ends without a join.
- **More than one connector.** The nodes of one workflow can belong to different connectors. The engine limits the parallel requests for each external system. Thus parallel execution does not overload one target API.
- **Parallel LOOP.** The iterations of a LOOP can execute as parallel batches. The degree of parallelism is a setting of each LOOP node, with safe defaults. The limit for each external system also applies.
- **Raw request node.** The node has its own target, headers, and body, with OCEL templates. It does not depend on an invoker or on a connector. HTTP(S) is the first protocol. The Request Builder permits other protocols.

### 6.2 Transport SPI and events

The dispatch goes through a **transport SPI** with plug-in implementations: `local`, `amqp`, and `custom` (decision 4). The shapes and the detection rules are in [5. Deployment view](#5-deployment-view).

**Events from the worker to core.** One pipe carries all event families:

- execution **results**
- **log** streams
- execution **state changes**, with checkpoints, for the state machine of decision 12
- **variable updates**: Global Params that a workflow writes during the execution. Workers do not write to MongoDB. The update travels as an event, and core writes it to the database.
- worker **heartbeat and registration**: dynamic membership, shown in the admin status view
- **audit events**

A new requirement extends this vocabulary. It does not open a second channel next to the transport.

### 6.3 Tenancy

The tenant context is a basic part of the design (decision 11). The tenant ID is in 4 places: the principal, each tenant document, each self-contained job message, and each event that a worker publishes. The persistence and API layers enforce the isolation. The engine and the transports do not know about tenants.

In `self-host` mode there is exactly one tenant, with one static MongoDB connection at the start. In `cloud` mode core keeps a **system database** with the **tenant catalog**: tenant ID, cluster, database name, status, and the connection credential. Scheduled and triggered executions find the tenant purely from the catalog. Thus they execute with nobody logged in, and they survive restarts. The details are in decision 11.

**The current tenant** is the tenant for which a request or a background task runs (decision 15). Only the tenant runner binds it, for 1 task, in a scoped value. The request filter gives the tenant runner the tenant ID of the authenticated principal, from the principal contract. A background task gives the tenant runner the tenant ID of the record that starts the task. The task decorator carries the bound tenant to a task on another thread. In the self-host mode the same path binds `self-host-tenant`.

A **tenant document** belongs to exactly 1 tenant and holds its ID in the field `tenantId`. The tenant-document access of `core.tenant` is the 1 path from a repository to its tenant documents. It applies the tenant limit to each operation, and an operation without a current tenant stops. The **data of the installation** belongs to no tenant (decision 20). Examples are the tenant catalog, the system DEK, the signing key, the installation settings, and the secrets of the installation.

The log line of a task shows the tenant of the task through the MDC key `tenant`. In the self-host mode each application log line shows `self-host-tenant` ([6.4](#64-configuration-placement)).

### 6.4 Configuration placement

The place of a configuration value is a rule, not a decision for each feature (decision 13). There are exactly 2 places:

| Place | What goes there | How to change a value |
|---|---|---|
| **yml file** (`opencelium.*` and standard Spring properties) | Only the values that the application must have before it can reach a database | Edit the file and restart the application |
| **Database** (`settings` collection, `tenant_settings` collection, secret storage) | All other values | `PATCH /api/settings`. The change applies at runtime, without a restart |

**The three placement questions.** Ask the questions in this order for each new value. The first "yes" decides.

**1. Must the application have the value before it can reach a database?** If yes: **bootstrap value (yml file).**

Two namespaces, one rule:

- A property that Spring already owns keeps its standard name, for example `server.port` and `spring.mongodb.uri`. The property is not copied into our namespace.
- `opencelium.*` holds only values that Spring has no concept of: the deployment mode, the data directory, and the master-key file. These values are one typed record of bootstrap properties in `core.config`. The code binds and validates them by hand, not through the automatic binder of Spring. Thus each error names its property.

All bootstrap values are validated at the start. A bad value, or a mandatory value that is not set, stops the application at the start. The error names the property. Cloud mode changes what the URI points at, not the rule. In cloud mode the yml URI is the **system database** of core (the tenant catalog, decision 11). Core finds the per-tenant connections from the catalog at runtime, not from the yml file. The list of bootstrap values is small on purpose. It must grow only in rare cases. A bootstrap value that gives access to something is a bootstrap secret. It is in the env file next to the yml file, and the yml file holds only its placeholder (decision 26).

**2. Does the value give access to something?** Examples: passwords, API tokens, private keys, broker credentials. If yes: **secret.**

A secret is kept in the database, but encrypted through the secret provider SPI. All other code holds only a secret reference, which does not show the value. Two more rules apply:

- Plaintext is only in memory, only at the moment of use. The code does not cache plaintext.
- No API returns a secret value. A write endpoint accepts a value, and its response shows masked output. A read endpoint returns masked output. A lost credential is entered again. It is not recovered.

**The 2 exceptions.** The setup response of TOTP shows a new TOTP secret 1 time, and the confirm response shows the new recovery codes 1 time. No other response shows them (decision 34). The response to the make of an OpenCelium user and to a password reset shows a generated password 1 time (decision 57).

**3. Not 1 and not 2?** Then: **runtime setting (database).**

A runtime setting is declared in the code. A feature declares a setting definition in its own package: the setting key, the type, the default value, and the rule for a valid value. The setting registry collects the setting definitions at the start (decision 24).

The `settings` collection holds **only the values that are different from the defaults**, in 1 document for the installation settings. A setting without a field in the document has the default of the code. Thus a new installation has no document and a complete configuration. A reset removes the field of the setting, and the default applies again. 1 change of more than 1 setting is 1 update of the document, so it changes all the settings or none.

The `tenant_settings` collection has the same form for the tenant settings (decision 51). It holds 1 tenant document for each tenant, with only the values that are different from the defaults. A tenant without a document has the defaults of the code. 1 change gives the settings of 1 owner only, so it is 1 update of 1 document.

Code reads a setting only through the settings service. The API changes a setting through `GET/PATCH /api/settings`. Unknown keys and invalid values are not accepted. A component subscribes to the change notifications of the settings service. It does not read a value one time at the start. This is what makes a change effective without a restart.

**The 2 owners.** A setting and a secret belong to the installation or to 1 tenant (decision 20). An installation setting applies to the whole installation. It is data of the installation, in the `settings` collection of the database that the yml file names. A tenant setting applies to 1 tenant, and it is in 1 tenant document of the `tenant_settings` collection, in the database of that tenant (decision 51). Each setting definition names the owner of its setting, and the setting registry tells it. A secret of a tenant setting is a secret of that tenant.

The settings API gives the settings of the 2 owners. The rule "installation admin" permits a read and a change of the installation settings (decision 22). The rule "tenant admin" permits a read and a change of the tenant settings of the current tenant (decisions 41, 51). A change gives the settings of 1 owner only.

**Examples.**

| Value | Question | Placement |
|---|---|---|
| HTTP port | 1 | yml: `server.port` (standard Spring) |
| MongoDB URI (self-hosted: *the* database, cloud: the system database) | 1 | yml: `spring.mongodb.uri`, or the host-style properties `spring.mongodb.host`, `port`, … (standard Spring, see [6.6 Persistence](#66-persistence)). The wizard writes the placeholder `${OC_MONGO_URI}` there, and the env file gives the whole URI (decision 26). |
| Deployment mode | 1 | yml: `opencelium.deployment-mode`. Values: `self-host` (the default) or `cloud` |
| Data directory (local state, for example the generated `master.key`) | 1 | yml: `opencelium.data-dir`. Default on Linux: `/var/lib/opencelium`, if that directory is available and writable. Default in all other cases: `./data`. Core makes the directory at the start. The directory must be writable. In a container, mount it as a volume. |
| Master (root) encryption key | 1 | **Outside the yml file and the database.** Core finds the key in this order: the `OC_MASTER_KEY` environment variable, then the file that `opencelium.master-key-file` names, then `master.key` in the data directory. In self-host mode, core generates the file in the data directory on a new installation. In cloud mode a start without a key stops. The key value is not in the yml file and not in the env file at any time (decision 26). Rules and guards: decision 14. |
| Tenant ID in the application log lines | 1 | yml: `logging.pattern.correlation` (standard Spring). The pattern applies from the first log line. Default: `[%X{tenant:-self-host-tenant}] ` in self-host mode, `[%X{tenant:--}] ` in cloud mode. It prints the MDC key `tenant`, which holds the current tenant (decision 15). |
| Broker host name, port, vhost | 3 | Runtime setting (installation setting) |
| Broker username | 3 | Runtime setting (installation setting). The broker username gives no access without the broker password. |
| Broker password | 2 | Secret of the installation (a secret reference in the broker setting, decision 20) |
| Global proxy: proxy URL, proxy username, no-proxy hosts | 3 | Runtime setting (tenant setting `proxy.servers`, decision 52) |
| Proxy password of the global proxy | 2 | Secret of the tenant (a secret reference in the proxy setting, decision 51) |
| Connector credentials | 2 | Secret |
| Default LOOP parallelism | 3 | Runtime setting |

The broker connection is the most important example of a value with 2 parts. Its plain parts are a runtime setting (question 3). Its password is a secret (question 2) that the setting refers to. This is what makes the transport (decision 4) settable from the UI without a restart. There is **no transport property** (decision 4). Core finds the transport from the broker setting. Thus the broker setting and the selected transport always agree. Workers are the one exception to database settings. They have no database and no UI, so they read the broker address from the environment or from the yml file.

The procedure to add a new value is in [CONTRIBUTING.md, section 8.1](../CONTRIBUTING.md#81-how-to-add-a-configuration-value).

### 6.5 Secrets and keys

Secrets use envelope encryption with 2 key layers (decision 14). One **root key** for each installation encrypts only DEKs. Its self-hosted name is the master key. One **DEK** for each tenant encrypts the secrets of that tenant (AES-256-GCM, a new IV for each secret). The root key is outside each database. Core finds it at the start, from the environment, from a key file, or from the data directory. A DEK is kept wrapped in the database of its tenant.

Each installation has 1 **system DEK** from the first start, in the 2 deployment modes. The system DEK is kept wrapped in the database that the yml file names. This is the system database in the cloud mode and the 1 database in the self-host mode. The system DEK encrypts the **signing key** of the tokens of core (decision 17). The rules and the guards are in decisions 14 and 17.

The system DEK also encrypts the **secrets of the installation**, for example the broker password (decision 20). The secret storage keeps the secrets of the installation in the `secrets` collection of the database that the yml file names (decision 24).

Core makes the DEK of a tenant at the first secret of that tenant (decision 14). The wrapped DEK of a tenant is a tenant document of the `keys` collection. Each secret of a tenant is a tenant document of the `tenant_secrets` collection (decision 33). In the self-host mode, the `keys` collection of the 1 database holds the wrapped DEKs of the 2 owners. For example, the TOTP secret and the recovery codes of a local OpenCelium user are secrets of the tenant (decision 34).

```mermaid
flowchart LR
    subgraph CLOUD["Cloud mode"]
        direction LR
        subgraph CORE["Core"]
            RK["Root key<br/>from the environment or a key file<br/>found at the start, in no database"]
        end
        subgraph SYS["System database"]
            DEKS["System DEK<br/>(wrapped)"]
            SECS["Catalog credentials<br/>(ciphertext)"]
            SECI["Secrets of the installation<br/>(ciphertext)"]
            SIGS["Signing key<br/>(ciphertext)"]
        end
        subgraph TA["Tenant A: its own database"]
            DEKA["DEK A<br/>(wrapped)"]
            SECA["Secrets of the tenant<br/>(ciphertext)"]
        end
        subgraph TB["Tenant B: its own database"]
            DEKB["DEK B<br/>(wrapped)"]
            SECB["Secrets of the tenant<br/>(ciphertext)"]
        end
        RK -- wraps --> DEKS
        RK -- wraps --> DEKA
        RK -- wraps --> DEKB
        DEKS -- encrypts --> SECS
        DEKS -- encrypts --> SECI
        DEKS -- encrypts --> SIGS
        DEKA -- encrypts --> SECA
        DEKB -- encrypts --> SECB
    end

    subgraph SELF["Self-host mode"]
        direction LR
        subgraph CORE2["Core"]
            MK["Master key<br/>from the environment, a key file,<br/>or the data directory"]
        end
        subgraph DB["MongoDB: 1 database"]
            DEKS1["System DEK<br/>(wrapped)"]
            SIG1["Signing key<br/>(ciphertext)"]
            SECI1["Secrets of the installation<br/>(ciphertext)"]
            DEK1["DEK<br/>(wrapped)"]
            SEC1["Secrets of the tenant<br/>(ciphertext)"]
        end
        MK -- wraps --> DEKS1
        MK -- wraps --> DEK1
        DEKS1 -- encrypts --> SIG1
        DEKS1 -- encrypts --> SECI1
        DEK1 -- encrypts --> SEC1
    end

    classDef keymat fill:#EEEDFE,stroke:#534AB7,color:#26215C
    classDef secret fill:#E1F5EE,stroke:#0F6E56,color:#04342C
    class RK,MK,DEKS,DEKA,DEKB,DEK1,DEKS1,SIGS,SIG1 keymat
    class SECS,SECI,SECA,SECB,SEC1,SECI1 secret
```

### 6.6 Persistence

The core application excludes the Mongo auto-configuration of Boot. Each Mongo client comes from one path:

- The **connection resolver** finds the connection of a tenant. It is the seam for decision 11. The **static connection resolver** serves the connection of the yml file. In cloud mode the tenant catalog supplies the other connections.
- The **client factory** makes one client for each cluster and login. Tenants whose databases are on the same server with the same login share one connection pool.

In self-hosted mode the yml server is *the* database. In cloud mode it is the **system database**. The tenant connections come from the tenant catalog.

- **How to set the server.** Use `spring.mongodb.uri`, or Boot's host-style properties (`spring.mongodb.host`, `port`, `username`, …). Do not use the 2 together. If the 2 are set, core stops with an error that names the properties. Options that the excluded auto-configuration applied are not accepted: `spring.mongodb.ssl.*` and `spring.mongodb.representation.uuid`. The error names the URI option to use instead. Boot 4 does not read the Boot 3 property `spring.data.mongodb.uri`. If it is set, core writes a warning to the log that points to `spring.mongodb.uri`. The URI option `proxyPassword` is not accepted, because the MongoDB Java driver 5.8 writes it to the log in plaintext.
- **Guard 1: no silent default.** In self-hosted mode core uses the documented default `mongodb://localhost:27017/opencelium` when nothing is set. It writes one log line that names the default (the zero-configuration first start). In cloud mode the server is mandatory. If it is not set, core stops and names the property.
- **Guard 2: an immediate ping in the 2 modes.** The driver connects only at the first use. Without the ping, an unreachable server shows as a driver timeout approximately 30 s into the first use. Thus core pings the server at the start, with a 5 s timeout. The check also lists the collections of the database. Thus a wrong login, or no login where one is necessary, also stops the start. If the server is not reachable, core stops with a clear error and a list of options.
- **Log safety.** All connection strings in logs and error messages are masked. The password and the secret option values become `****`.
- **The yml client is for the system scope only.** In cloud mode no tenant document goes through it. Tenant data flows only through the clients that the catalog specifies.

### 6.7 Authentication and authorization

**Authentication** is a plug-in strategy (decision 10). It produces a principal: identity, tenant, and group or claim mappings. The available strategies depend on the deployment mode. Self-hosted: local credentials, LDAP, and OIDC. Cloud: only the Service Portal. In the 2 modes core issues its own 2 tokens after a login (decision 18):

- The **session JWT** expires after a short time. Each request to a protected endpoint carries it, and core reads no database to accept it.
- The **refresh token** gives a new session JWT and a new refresh token. A logout with it ends the session.

Core signs the 2 tokens with the signing key of the installation (decision 17). IdP and portal tokens do not reach the frontend. After a redirect login, the HTTP client exchanges a login code for the 2 tokens (decision 28). The sequence diagrams of the login flows are in [docs/security/README.md](security/README.md). The diagrams of the 2 redirect logins show the exchange of the login code. The diagram of the local login shows the TOTP step.

**Authorization** is RBAC and per-resource ACLs (decision 7). It uses the principal. Security filters have no permission logic. Enforcement is in core for the API access, and in the execution engine for the resolution of parameters and credentials at runtime.

### 6.8 Test concept

A test is in the module of the code that it tests. But not each module gets each type of test:

| Module | Unit | Slice | Full application | Why |
|---|---|---|---|---|
| `common` | ✅ only | — | — | A plain data model. There is nothing to slice and nothing to boot. |
| `execution` | ✅ only | — | — | A library without an application to start. The engine, IF, and LOOP are tested with `new` and Mockito. External APIs are mocked at the Spring RestClient interface. Promise-graph tests complete the node promises in controlled orders, also in the worst orders. Examples: the right branch before the left branch, or a failure in the middle of a join. The executor and the clock are always injected. If `@SpringBootTest` seems necessary here, the code is in the wrong module. |
| `core` | ✅ | ✅ | ✅ | The full application. Unit tests for the services. `@WebMvcTest` and `@JsonTest` slices. Each test that touches MongoDB is a full `@SpringBootTest` against a real MongoDB. The 1 exception is the code that runs before Spring, for example the wizard and the start ping: its tests use the real MongoDB without a Spring context. Do not use `@DataMongoTest`: the core application excludes the Mongo auto-configuration of Boot and uses its own Mongo configuration, and slices ignore that exclusion. Such a test passes against the wrong client. |
| `worker` | ✅ | ✅ | ✅ | The same types as core, but much fewer tests. The worker is only a thin shell for the engine. |

**The 1 exception.** The tests of the request client of `execution`, the tests of the run of the authentication steps and the full-application tests of the connector test send real HTTP requests to WireMock on the loopback address. A mock of Spring RestClient gives no real time limit, no real TLS connection and no real redirect (decision 49). The run of the authentication steps sends each request through the request client, so its tests also use WireMock. WireMock is a test dependency with a pinned version.

**The test proxy.** The tests of a request through a proxy also use a test proxy on the loopback address. It forwards an `http` request, opens a tunnel for `CONNECT`, records the header `Proxy-Authorization` and can refuse a request. It is in the test fixtures of `execution`, so the tests of core use the same fake (decision 52).

The mechanics of the MongoDB tests, the test helpers, and the commands are in [CONTRIBUTING.md, section 9](../CONTRIBUTING.md#9-testing).

The intended result: most product logic (the graph walk, IF, LOOP, data mapping) is in the 2 unit-only modules. Thus most tests take milliseconds. The slow `@SpringBootTest` suite stays small. It answers one question: do the API, MongoDB, and the engine operate together? In the distributed shape the question extends to core, the broker, and the worker.

### 6.9 Build checks

ArchUnit rules make these 5 rules build failures. Decisions 21, 25, 29, 33, 34 and 51 give the limits of the rules.

1. No class uses `@Value`.
2. Only `core.secrets` uses key material for cryptography (decision 21). Only `core.secrets` calculates a TOTP code with a TOTP secret (decision 34).
3. A `@Document` class has no plaintext field with a secret word in its name (decision 25).
4. Only the settings service reads and writes the `settings` collection and the `tenant_settings` collection (decision 51).
5. A class reads and writes a tenant document only through the tenant-document access of `core.tenant` (decisions 15, 25).

Rules 1 and 2 apply to each module. Rules 3 to 5 apply to `core` only, because only `core` has a database.

The rule for the tenant documents does not apply to the data of the installation (decision 20). These building blocks are outside the rule:

- the tenant-document access of `core.tenant`
- the MongoDB connection of `core.config.mongo`: the client, the client factory, and the start-up ping. They read no document.
- the data of the installation:
  - the repository of the installation settings of `core.settings`
  - the part of the secret storage of `core.secrets` that keeps the secrets of the installation
  - the part of the DEK access of `core.secrets.keys` that keeps the system DEK

The parts that keep the secrets and the DEK of a tenant are in the rule (decision 33). The repository of the tenant settings of `core.settings` is also in the rule (decision 51).

The index operations of a feature are also outside the rule.

The rule for the tenant documents has 3 exceptions. They are operations of the start of core:

- The wizard runs before Spring, with its own MongoDB client. Each read and each write of the wizard is outside the tenant-document access.
- The completion runner of the wizard reads the admin marker by its document ID, which is the tenant ID. It deletes the marker after the admin exists (decision 27).
- The start checks of the root key read the `keys` collection of the database that the yml file names, without a tenant (decision 14). The signing-key loader reads and writes only the system DEK and the signing key there. They are data of the installation, not tenant documents (decision 17).

A test of `core` reads the OpenAPI document (decision 43). These are also build failures:

- An endpoint is not in the OpenAPI document.
- An endpoint group, an endpoint, a parameter, a body field or a status code has no description.
- An endpoint has no endpoint group, no summary or no token in the OpenAPI document.

Spring Modulith examines the boundaries of the feature packages of `core` (decision 36). These are also build failures:

- The features make a dependency cycle.
- A feature uses a type of a sub-package of another feature, and the type is not a published type.
- A feature uses a feature that its feature declaration does not name.

## 7. Architecture decisions

The decisions are recorded so that they are not discussed again without a reason. Each decision can be changed, on purpose. The numbers do not change and are not used again.

1. **Modular monolith, not microservices.** One deployable unit by default. The compiler enforces the module boundaries (`common`, then `execution`, then `core` and `worker`). ArchUnit rules examine the feature-package boundaries in `core`. Real microservices (an auth service, a scheduler service, …) add operational cost without a benefit at this scale. The only split that is worth its cost is the split along the 2 workloads: management and execution. Even that split is not mandatory at runtime.

2. **The deployment shape is decided at runtime, not a build variant.** Two different builds mean that 2 artifacts must be tested at each release. One artifact whose transport is found at runtime (decision 4) is one artifact to trust.

3. **The engine is a library. The applications are thin hosts.** Thus local and brokered execution share one implementation. And the engine logic must be testable with unit tests, without Spring.

4. **Dispatch through a transport SPI with plug-ins: `local | amqp | custom`.** *(It replaces "HTTP first, queue later". The transport is found at runtime, not set in the configuration.)*

    - The monolith shape uses the in-process `local` transport. No infrastructure is necessary.
    - The distributed shape must have a message broker (`amqp`, at-least-once delivery).
    - The SPI lets users add Kafka, SQS, and other brokers.
    - There is no HTTP dispatch path. Workers read from the broker. They are not servers.
    - No property sets the transport. An earlier draft had `opencelium.execution.transport`. It was removed on purpose. No broker set: `local`. A broker connection set: `amqp`. The broker connection is a runtime setting (decision 13), so the UI can set it without a restart. A custom SPI implementation on the classpath replaces the automatic detection.
    - A broker that is set but not reachable causes a visible dispatch error. Core does not change to `local` without a message.

5. **Tests are in the package of the code that they test.** The rule and the reasons are in [CONTRIBUTING.md, section 9.2](../CONTRIBUTING.md#92-test-file-location).

6. **A rewrite from zero.** Legacy OpenCelium code is not ported. The domain vocabulary (invoker, connector) is kept on purpose. The rule is in [CONTRIBUTING.md, section 10](../CONTRIBUTING.md#10-what-not-to-commit).

7. **Platform-wide access control: RBAC and ACLs for each resource.**

   *Why:* Role checks alone are not precise enough. "Share this one workflow with that one colleague" must not make a new role necessary.

    - **RBAC** (component × action) is the general layer. **Each resource** (workflow, connector, invoker, data-store entry) also has an ACL: subject, permission, this resource.
    - **First increment: ACLs on connectors and workflows.** The ACL is kept on each resource document. It is enforced in Mongo queries, REST, the scheduler, and WebSocket topic subscriptions. Execution logs use the ACL of the workflow.
    - **Permission model:** grants to users and groups. Levels: View, Execute, Edit, Delete, Admin. RBAC roles give the defaults. ACL entries change them for one resource. The creator gets Admin and can give Admin to others.
    - Enforcement is in core (API access) **and** in the execution engine (resolution of parameters and credentials at runtime, identical on the 2 transports). Thus the ACL model itself belongs in `common`.

   *(The first resource with an ACL, the stored form of an ACL entry, and the access levels of an invoker are in decision 41. The access levels of a connector and the access level Execute are in decision 48. The roles, the RBAC layer and the defaults that a role gives are in decision 55. The other parts of the detailed design are on the [open decisions](#open-decisions) list.)*

8. **Promise-based (dataflow) execution.**

   *Why:* A DAG with fan-out, AND-joins, and parallel loops maps naturally to promises. Blocked waits hold threads and serialize branches. A reactive framework changes each method signature.

    - The lifecycle of a node has 2 phases. **Prepare** is immediate. The engine parses the node and evaluates the OCEL that it can already evaluate. It identifies the inputs that are not available yet and subscribes to the promises that will deliver them. Then it continues with the next node. **Execute** is triggered: when the last input promise completes, the placeholders get the real data and the request is sent.
    - Graph semantics: fan-out = more than one subscriber on one promise. AND-join = `allOf` over the branch promises. Parallel LOOP = a bounded batch of iteration promises.
    - Implementation: promises (`CompletableFuture` style) for coordination. **Virtual threads** do the operations in a node, so that the code in a node looks sequential. **Structured concurrency** for the branch scopes, so that a branch with a failure cancels the other branches that execute in parallel. No reactive framework.
    - The preparation is bounded. LOOP iterations are prepared in windows, only when necessary, not all 50,000 at the start.
    - Visibility: each promise and node carries the execution ID and the node ID into logs and events. The node state (`prepared`, `waiting-on`, `running`, `done`, `failed`) can be examined. This supplies the live WebSocket stream.
    - Testability: engine tests must be able to complete promises in controlled orders, also in the worst orders. The executor and the clock are always injected.

9. **Workers are fully isolated and have no state.** No MongoDB access, no persistent state. The job message is self-contained: workflow snapshot, credentials, and Global Params, encrypted on the broker. All output leaves the worker as events. Local log files are a temporary spool. Thus a worker can be removed or replaced at each time, and more workers add capacity. And infrastructure that only core has cannot get into the engine.

10. **Authentication is a plug-in strategy, separate from authorization.**

    *Why:* The authentication methods vary with the deployment mode. The authorization (decision 7) must stay identical. Thus no side can know the internals of the other side.

    - Authentication produces a principal: identity, tenant, and group or claim mappings. Authorization (RBAC and ACLs, decision 7) uses the principal. Security filters have no permission logic.
    - The available strategies depend on the deployment mode (`opencelium.deployment-mode`: `self-host` or `cloud`, a yml bootstrap value).
    - **Self-hosted:** local credentials, LDAP, and OIDC if necessary. Core is the OIDC client. Users and the tenant are in the database of core. External IdPs map claims to users and groups with just-in-time provisioning. 2FA/TOTP is a layer on the local strategy.
    - **Cloud:** only the external **Service Portal**, on 2 paths that end in the same portal-issued token. Path (a) is the OIDC redirect flow. The portal authenticates the user itself (portal-native credentials) or connects to an external IdP (Google, Apple, …). The offered methods are a configuration of the portal that core does not see. Path (b) is a direct credential login. The user enters a user name and a password in the OpenCelium login form. Core exchanges them at the authentication API of the portal for the access token and the claims. This path is for portal-native accounts only. Brokered-IdP users must use the redirect flow. In cloud mode the portal owns the claim mapping and the provisioning.
    - Core trusts only the portal issuer. It keeps a copy of the user row, which is not the source of truth. The token or login response of the portal supplies the **tenant identifier only**. A login tells who the user is. It is not the key that opens database connections. The connection resolution is the tenant catalog of decision 11.
    - Core always issues its own session JWT and its own refresh token (decision 18). IdP and portal tokens do not reach the frontend.
    - Sequence diagrams for the 3 flows: [docs/security/README.md](security/README.md).

11. **The tenant context is a basic part of the design. In cloud mode, core keeps a system database with a tenant catalog.**

    *Why:* Connection data that arrived at login stopped the scheduled executions. After a restart of core with nobody logged in, no tenant data was reachable. Core must be able to find the database of each tenant at each time, by itself.

    - **The Service Portal owns the business** (SaaS vocabulary: the control plane): tenant identity and lifecycle (onboarding, suspension, deletion), subscriptions, and placement. It is the only component with **admin access to the shared MongoDB clusters**. Provisioning makes the scoped database user of the tenant, with rights on that one database only. It gives `(cluster, dbName, credential)` to core. Core has no cluster-admin rights at any time. It can reach the tenants that it serves. It cannot make, drop, or list databases.
    - **The system database of core** (`spring.mongodb.uri` in cloud mode) is the internal map. It holds the **tenant catalog**: tenant ID, then cluster, database name, status, and the connection credential. The credential is a **system-scope** secret reference. It is encrypted under the **system DEK**, which is kept wrapped in the system database and wrapped by the root key like each DEK (decision 14). It is not encrypted under the DEK of the tenant. That DEK is in the database of the tenant, so that is circular. The system database also holds data that core owns: analytics and usage, per-tenant quotas and flags, the tenant-admin view, and the scheduler state.
    - The catalog is a **projection, not the source of truth**. Portal provisioning events or the portal API fill it. Core compares it with the portal periodically and corrects the differences. User logins do not fill it at any time.
    - **Tenant databases are on shared MongoDB clusters** (SaaS vocabulary: the data plane). The isolation is by database name (one database for each tenant) and by the scoped database user, not by physical server. Core keeps **one Mongo client for each cluster and login**. A client carries connection pools and monitor threads. Tenants that share a cluster and a login share one client. Premium or isolated tiers are only a different placement in the catalog.
    - **Logins carry identity only** (the tenant ID as a token claim). Scheduled and triggered executions find the tenant purely from the catalog. Thus they execute with nobody logged in, and they survive restarts.
    - **Each record carries the tenant ID.** The tenant ID is in the principal and on each document in the database (workflows, connectors, executions, variables, ACL entries, audit records). It is also in the self-contained job message and on each event that a worker publishes. The engine and the transports do not know about tenants. The persistence and API layers enforce the isolation.
    - **Self-hosted** is the same code path with one static tenant: one MongoDB connection at the start.

    *(It replaced "cloud starts without a database, connection data arrives with the portal login". That design left scheduled executions without access to tenant data.)*

12. **Executions have checkpoints. The promise graph can be rebuilt.** *(Extends decision 8.)*

    *Why:* A workflow must be able to wait days for a human answer without a thread that waits. It must survive restarts of core and of workers. It must be able to continue on a *different* worker. In-memory promises that are held for days make this impossible.

    - Above the node states of decision 8 is an execution-level state machine: `RUNNING → PAUSED | WAITING | COMPLETED | FAILED`. `PAUSED` is a debugger breakpoint. `WAITING` is Wait-for-Human. Transitions and checkpoints flow as events to core. Core writes them to Mongo after each completed node.
    - Resume = rebuild the promise graph from a checkpoint. The promises of the completed nodes start as complete. The execution continues from the first nodes that are not complete. A resume job message carries the checkpoint (the self-contained rule of decision 9, extended to resumes). Thus each worker can take it.
    - The **Execution Debugger** is the same mechanism, driven interactively on the `local` transport. A breakpoint pauses the execution. The UI examines the node state and the variables through the visibility of decision 8. *Continue* completes the held promise.

    *(The state machine and the checkpoint design are part of the execution engine, not of the debugger.)*

13. **Configuration is in 2 places: the yml file or the database.**

    *Why:* The legacy platform kept all configuration in `application.yml`. Each change meant shell access and a restart. The `/application-config` yml-editor endpoint was a temporary solution for this. It is not ported.

    - **The yml file holds only what the application must have to start.** The list is small on purpose. A change means a restart. Standard Spring properties keep their standard names. `opencelium.*` holds only values that Spring has no concept of.
    - **All other values are database settings.** They can be changed at runtime through `GET/PATCH /api/settings` (the path rule: decision 19).
    - **Credentials are database values with 2 more rules.** They are encrypted through the secret provider SPI. The default is a Mongo storage with AES-256-GCM, a new IV for each secret, and key versions. The master key is found outside the yml file and the database (decision 14). No API can read a credential back. Domain documents hold a secret reference. The value is decrypted only at the moment of use. It is not cached in plaintext.
    - The build checks of [6.9](#69-build-checks) enforce this.

    *(The master-key clause is in decision 14. The path rule of the REST API is in decision 19. The env file of a bootstrap secret is in decision 26. The response that shows a new TOTP secret or new recovery codes is in decision 34. The response that shows a generated password is in decision 57. The placement questions and the examples are in [6.4 Configuration placement](#64-configuration-placement).)*

14. **Envelope encryption: one root key for each installation, one DEK for each tenant.** *(Changes the master-key clause of decision 13 and extends its secret storage. Diagram: [6.5 Secrets and keys](#65-secrets-and-keys).)*

    *Why:* The effect of a lost key is limited to one tenant. Tenant offboarding becomes crypto-shredding: when the wrapped DEK is deleted, the secrets of that tenant cannot be recovered from the live data. Backups from before the deletion still hold the wrapped DEK. They stay decryptable under the root key until the backup retention period deletes them. A rotation of the root key has a low cost: N small DEKs are wrapped again, and the secrets are not encrypted again.

    - Two key layers. One **root key** (self-hosted name: master key) for each installation. It encrypts only DEKs. One **data-encryption key (DEK)** for each tenant. It encrypts the secrets of that tenant (AES-256-GCM, a new IV for each secret). The system DEK encrypts the catalog credentials (decision 11), the signing key (decision 17), and the secrets of the installation (decision 20).
    - The root key is **outside each database**. Core finds it at the start in this order: (1) the `OC_MASTER_KEY` environment variable, (2) the file from `opencelium.master-key-file`, (3) `master.key` in the data directory. In self-host mode, core generates the file there on a new installation (`SecureRandom`, 32 bytes, `chmod 600`, with a backup warning in the log). The key is not made from a passphrase and has no hard-coded default. If the variable and the file property are set together, the start stops with an error.
    - **Generation only in self-host mode, and only on a new installation.** In cloud mode all nodes must use the one key that the operator gives, so a start without a key stops and names `opencelium.master-key-file`. In self-host mode, if the database already holds a wrapped DEK but no source has a key, the application **stops at the start** and names the problem. The same occurs if the found key cannot unwrap the DEK (GCM authentication makes a wrong key a clear, detectable error). The application does not generate a replacement key without a message. Secrets under a lost key are locked, not corrupted. Recovery is "restore the original key" or an explicit secrets reset. The database for this check is the one that the yml file names: the only database in self-hosted mode, the system database in cloud mode.
    - DEKs are **managed by the application only**. A DEK is generated at the first secret of a tenant. It is kept wrapped in the database of that tenant. The system DEK is generated at the first start and is kept wrapped in the database that the yml file names (decisions 11, 17). A DEK is unwrapped in the memory of core at use. No UI, API, or configuration shows a DEK.
    - The wrap authenticates the tenant ID and the DEK version as associated data. Thus a wrapped DEK that is copied to another tenant does not unwrap.
    - Self-hosted is the same code path with exactly one tenant.
    - The root key does not leave core: not to the workers, not to the broker, and not to a job message.

    *(The generation of the system DEK and the signing key is in decision 17. The env file is not a source of the root key: decision 26. The worker-side key material for encrypted job payloads is on the [open decisions](#open-decisions) list.)*

15. **One current tenant for each request and for each background task. Only the tenant runner binds it, in a scoped value.** *(Extends decision 11.)*

    *Why:* Decision 11 puts the tenant ID on each document, but a rule without 1 place of enforcement is easy to omit. A tenant that arrives as a parameter can differ from the tenant that selects the database. A tenant that a thread keeps after its task leaks into the next task. The self-host mode uses the same bind path, so an omitted bind shows in the hand tests of that mode. The log pattern is a standard Spring property, so core adds no log configuration file.

    - **The current tenant** is the tenant for which a request or a background task runs. Only the tenant runner binds it, for 1 task, in a scoped value. The value ends with the task, also after an error. The task decorator carries the bound tenant to a task on another thread. Code that reads the current tenant without a bound tenant gets an error. Core has no default tenant.
    - **The source of the tenant.** The request filter binds the tenant of the authenticated principal through the tenant runner. The principal gives its tenant ID through the principal contract. The filter reads no header, no parameter, and no body. The WebSocket gateway binds the tenant of the session for each message through the tenant runner, with the same rule. A background task binds, through the tenant runner, the tenant ID of the record that starts it, for example a schedule or an event. Thus it runs with nobody logged in (decision 11).
    - **The self-host mode binds `self-host-tenant` on the same path.** The request filter and each background task of the self-host mode bind `self-host-tenant` through the tenant runner. In the self-host mode the tenant runner starts no task for a different tenant. In the cloud mode it starts no task for a reserved value. In the 2 modes it starts no task for a tenant inside the task of another tenant.
    - **The form of a tenant ID.** A tenant ID has 1 to 64 characters: the letters `a` to `z`, the digits, and the hyphen. The first character and the last character are not a hyphen. The reserved values `self-host-tenant` and `system` have this form. From outside core, for example from the Service Portal, core accepts only a tenant ID with this form that is not a reserved value.
    - **The tenant-document access is the 1 path from a repository to its tenant documents.** It reads the current tenant and stops without one, before a query goes to MongoDB. It uses the MongoDB connection of the current tenant ([6.6](#66-persistence)). It adds the condition on the field `tenantId` to each read, each change, and each delete. It does not accept a new document of another tenant, and it does not accept a change of the field `tenantId`. Thus a document of another tenant does not exist for the current tenant, and no role and no ACL entry opens it (decision 7).
    - **The log line of a task carries the tenant ID.** The tenant runner writes the tenant ID into the MDC key `tenant` for the time of the task. The default of the Spring property `logging.pattern.correlation` prints the key. For a line without a bound tenant, it prints `self-host-tenant` in the self-host mode and `-` in the cloud mode: `[%X{tenant:-self-host-tenant}] ` and `[%X{tenant:--}] `. An operator who sets a log pattern prints the key with `%X{tenant}`. The log lines of the engine carry the execution ID (decision 8).

16. **The repositories are in the package of their feature, on the tenant-document access.** *(Extends decision 1.)*

    *Why:* A shared persistence package makes each feature depend on it, and it grows with each feature. The features share only the tenant limit, and the tenant-document access of decision 15 holds that limit in 1 place. A feature package that owns its repository stays self-contained, as decision 1 intends.

    - A repository of a tenant document is in the core package of its feature, for example the user repository in `core.user`.
    - Each operation of such a repository goes through the tenant-document access of `core.tenant` (decision 15). A repository has no query without the tenant limit. The build rule of [6.9](#69-build-checks) enforces this.
    - The repositories of the admin marker and of the wrapped DEKs are also in their feature packages. The 3 operations of the start that are outside the tenant-document access are in [6.9](#69-build-checks).

17. **Core signs its tokens with 1 signing key for each installation. The system DEK encrypts the signing key, and the key has its own collection.** *(Extends decisions 10 and 14. Changes the clause of decision 14 on the generation of a DEK, for the system DEK.)*

    *Why:* A session JWT from 1 core instance must be valid on each other core instance and after a restart. Thus a key in the memory of 1 instance, or a new key at each start, is not possible. A key in the yml file makes the bootstrap list of decision 13 larger, and the root key encrypts only DEKs (decision 14). Core examines a token before it knows the tenant, so the key belongs to the installation and not to a tenant. Each request uses the key, so core holds it in memory and does not decrypt it for each request. The start checks read each document of the `keys` collection as a wrapped DEK, so the signing key has its own collection.

    - **Key material.** The signing key is key material of the installation, the same as the root key and each DEK. Thus the secret rules of decision 13 do not apply to it. Core holds the decrypted signing key in its memory until core stops. Core does not send the key to the frontend, to a worker, or to the broker.
    - **The system DEK.** Each installation has 1 system DEK from the first start, in the 2 deployment modes. The wrap of the system DEK authenticates the reserved value `system` as the tenant ID. Thus the guards of decision 14 apply to each installation after its first start.
    - **The signing key.** Core generates the signing key at the first start. The key has 32 random bytes. The system DEK encrypts it with AES-256-GCM and a new IV. The associated data holds the purpose and the version of the key.
    - **The collections.** The system DEK and the signing key are in the database that the yml file names. The wrapped system DEK is in the `keys` collection, and the encrypted signing key is in the `signing_keys` collection. The `keys` collection holds only wrapped DEKs.
    - **1 signing key for all core instances.** Unique indexes accept only 1 system DEK and only 1 signing key for each version. When an index does not accept the key of a core instance, that instance reads the key in the collection. Thus each core instance and each start use the same signing key.
    - **A signing key that does not decrypt.** If the signing key in the database does not decrypt, core stops at the start and names the problem. Core does not generate a replacement key without a message. A reset of the secrets (decision 14) also deletes the signing key.
    - **The signature.** Core signs each token with HS256, because only core examines the signature. The JWT header field `kid` gives the version of the signing key. The building block of the keys signs each token and examines each signature, because cryptography is only in `core.secrets` ([6.9](#69-build-checks)). The package `core.auth` holds no key.

18. **A session has 2 signed tokens: a session JWT and a refresh token. Core keeps 1 session record for each session, as a tenant document.** *(Extends decisions 10 and 15.)*

    *Why:* Core accepts a session JWT without a database read, so a logout cannot end it and it must expire after a short time. A refresh token and a session record give the session a longer life, and a logout deletes the record. A refresh arrives without a session JWT, so in the cloud mode only the refresh token can give the tenant. A tenant ID without a signature is against decision 15, and a session record in the system database adds 1 more exception to [6.9](#69-build-checks). Thus the refresh token is a signed JWT with the tenant ID, and a security filter chain authenticates it before the tenant bind. With bearer tokens, core has no server session and no CSRF token, and the refresh rules limit the damage of a copied token.

    - **The 2 tokens.** Core signs the session JWT and the refresh token with the signing key (decision 17). The JWT header field `typ` gives the type of a token. Core does not accept a refresh token as a session JWT, and it does not accept a session JWT as a refresh token.
    - **The claims.** The session JWT holds the ID of the OpenCelium user, the tenant ID, the session ID, and the roles. Core reads no database to accept a session JWT, and a change of the roles applies at the next refresh. The refresh token holds the ID of the OpenCelium user, the tenant ID, the session ID, and a token ID. Thus in the cloud mode the principal of a refresh token gives the tenant of a refresh and of a logout (decision 15).
    - **Bearer tokens.** Core gives the 2 tokens in the body of the response to a login and to a refresh. The HTTP client sends each token as a bearer token in the header `Authorization`. Core keeps no server session, sets no cookie, and uses no CSRF token.
    - **The 2 security filter chains.** The refresh chain applies to the refresh endpoint and to the logout endpoint, and it accepts only a refresh token. The main chain applies to each other request, and it accepts only a session JWT. Only the feature of an endpoint can open that endpoint to a request without a session JWT.
    - **The session record.** Core keeps 1 session record for each session in the `sessions` collection, as a tenant document (decision 16). The record holds the token ID of the newest refresh token of the session. It holds no token and no hash of a token, because a token ID gives no access without the signature of core. A TTL index on the end of the session deletes an old record.
    - **The refresh.** A refresh gives a new session JWT and a new refresh token, and the old refresh token stops. A second use of a refresh token ends the session, also when 2 refreshes come at the same time. A refresh for a locked or deleted OpenCelium user also ends the session.
    - **The end of a session.** A refresh does not move the end of the session, and no token expires after that end. A logout ends the session, but core accepts a session JWT of that session until it expires. The times of a session are values of the code, not bootstrap values and not runtime settings (decision 13).

    *(The login code of a redirect login and the login-code chain are in decision 28. The TOTP challenge of a local login is in decision 35. The end of the sessions of 1 OpenCelium user, and the stored sender of a request of an admin, are in decision 56.)*

19. **An error response of the REST API has the problem-details form with an error code. Each path of the REST API starts with `/api`.** *(Changes the path of the settings endpoint of decision 13.)*

    *Why:* An HTTP client must read the error responses of all features in 1 way, without a message text that can change. The problem-details form of RFC 9457 is a standard that Spring supports, so core adds no form of its own. An error code in 1 more field gives the HTTP client 1 stable value to compare. A request without a valid token gets the response of the bearer-token standard, which has a header and no body. The first part `/api` keeps the paths of the REST API apart from the pages of the frontend, for example `/login`. Thus a proxy can send the path `/api` to core and each other path to the frontend.

    - The body of an error response has the problem-details form of RFC 9457 and 1 more field, `code`.
    - The field `code` holds the error code, for example `invalid-credentials`. An error code does not change, and the HTTP client reads it and not the message text.
    - Each feature writes the error responses of its endpoints in this form. The plan of the feature gives a list of its error codes, each with its status code.
    - A request without a token that core accepts gets the status code 401, the header `WWW-Authenticate`, and no body (decision 18).
    - Each path of the REST API of core starts with `/api`. For example, the settings endpoint of decision 13 has the path `/api/settings`.

    *(The response to a refused permission and the more fields of an error response are in decision 23. The error of a redirect login is in decision 28. The error response to a request that reaches no endpoint of a feature is on the [open decisions](#open-decisions) list.)*

20. **A setting and a secret belong to the installation or to 1 tenant. The system DEK encrypts the secrets of the installation.** *(Extends decisions 11, 13 and 14.)*

    *Why:* Decision 13 gives 1 `settings` collection and 1 secret storage, but it does not say whose they are. In the cloud mode the broker connection is 1 value for all tenants, so it cannot be in the database of 1 tenant. Decision 14 gives a DEK for each tenant, and a secret of the installation has no tenant. The system DEK already encrypts the catalog credentials (decision 11), and it exists from the first start (decision 17). Thus a secret of the installation needs no new key. The data of the installation is not a tenant document ([6.3](#63-tenancy)), so [6.9](#69-build-checks) gets no new exception.

    - **The owner of a setting.** The owner of a setting is the installation or 1 tenant. An installation setting applies to the whole installation, and a tenant setting applies to 1 tenant. For each setting, the setting registry tells if it is an installation setting or a tenant setting.
    - **The installation settings.** Core keeps the installation settings in the `settings` collection of the database that the yml file names. An installation setting is data of the installation and not a tenant document. The settings service gives an installation setting to each task, with a current tenant or without one.
    - **The secrets of the installation.** A secret that an installation setting refers to is a secret of the installation, for example the broker password. A secret of the installation is data of the installation and not a tenant document. The system DEK encrypts it, the same as the catalog credentials (decision 11). The secret storage keeps the ciphertext in the database that the yml file names. Its secret reference is a system-scope secret reference.
    - **The tenant settings and the secrets of a tenant.** A tenant setting is a tenant document in the database of its tenant, on the tenant-document access (decisions 15, 16). The DEK of a tenant encrypts the secrets of that tenant (decision 14).
    - **The build rules.** The rule for the tenant documents does not apply to the data of the installation, so [6.9](#69-build-checks) gets no new exception. Code reads each setting only through the settings service (decision 13).

    *(Who changes an installation setting in the cloud mode is on the [open decisions](#open-decisions) list. The collection of the secrets of a tenant is in decision 33. The collection of the tenant settings and their access rule are in decision 51.)*

21. **The cryptography rule of the build applies to key material. A password hash and a random value that is not a key are outside the rule.** *(Extends decisions 13 and 17.)*

    *Why:* [6.9](#69-build-checks) keeps cryptography in `core.secrets`, but no section says what the rule examines. A build rule must have an exact limit, or it stops code that the design accepts. The users block keeps the password hash and generates passwords ([3.4](#34-level-2-core)), and a session gets random IDs (decision 18). None of them uses a key. Decision 17 uses the rule to keep each key out of the other packages. The glossary ties the cryptography of core to its key material.

    - **What the rule examines.** The rule applies to code that uses key material: to encrypt, decrypt, wrap, unwrap, sign, or examine a signature. Only `core.secrets` holds key material and does these operations.
    - **The password hash.** A password hash is outside the rule. The users block makes the hash, and an admin login compares the password of an OpenCelium user with it.
    - **Random values.** A random value that is not key material is outside the rule. Examples are a generated password, a session ID and a token ID.
    - **Other packages.** For an operation with key material, a package calls a building block of `core.secrets`. It holds no key (decision 17).

    *(A public key of an IdP is in decision 29. The calculation of a TOTP code with a TOTP secret is in decision 34.)*

22. **Core examines a permission in 1 place, the access control. The roles of a session JWT are authorities for it.** *(Extends decisions 7, 10 and 18.)*

    *Why:* Decision 7 gives RBAC and ACLs, and decision 10 keeps permission logic out of the security filters. No decision says where core examines a role. A role check in each feature puts the same logic in many places, and the ACL story then has no 1 place to extend. A rule for a path in a security filter chain is permission logic in a filter. The session JWT already holds the roles (decision 18), so the access control needs no database read.

    - **The authorities.** The authentication gives each role of a session JWT to Spring Security as the authority `ROLE_<role>`. The authentication examines no permission (decision 10).
    - **The 1 place.** The access control of `core.authz` has each permission rule. The method security of Spring Security applies a rule to an endpoint.
    - **The features.** A feature names the rule for its endpoint. A feature does not read a role, and a security filter chain has no rule for a role.
    - **The rule "installation admin".** In the self-host mode, an OpenCelium user with the role `ADMIN` passes the rule. In the cloud mode, no OpenCelium user passes it. The settings API uses this rule.
    - **The ACL story.** The ACL story adds its rules to the access control. It adds no second place (decision 7).

    *(The role `MEMBER`, the rule "member" and the RBAC layer are in decision 55. The permission levels are part of the ACL detailed design. Who changes an installation setting in the cloud mode is also open. The 2 items are on the [open decisions](#open-decisions) list. The rule "tenant admin" and a permission rule on 1 resource are in decision 41. The 2 rules of the settings API are in decision 51. A permission rule with the stored sender is in decision 56. The second read of the stored sender by the delete of an OpenCelium user is in decision 60.)*

23. **1 handler writes the response to each refused permission. An error response can have more fields than `code`.** *(Extends decision 19. Changes its clause on the writer of an error response, for a refused permission only.)*

    *Why:* The access control refuses a request before the code of the feature runs (decision 22). Thus the feature cannot write that response, and 1 handler gives each feature the same response with the same error code. Decision 19 gives an error response only the field `code`. An error with more than 1 incorrect item needs a list that the HTTP client reads without the message text.

    - **The refused permission.** A request that the access control refuses gets the status code 403. The body has the problem-details form with the error code `access-denied`.
    - **The writer.** The access-denied handler of the main chain writes this response for each feature. A feature does not write it.
    - **More fields.** An error response can have more fields than `code`. The plan of the feature lists each such field with its error code.
    - **The example.** The error `invalid-settings` has the field `errors`. The field has 1 item for each incorrect setting key, with the key and the problem.

    *(The field `keys` of the response `access-denied` is in decision 41. The response to a deleted sender of a rule with the stored sender is in decision 56.)*

24. **Core keeps the installation settings in 1 document, and each secret of the installation in 1 document of the `secrets` collection. A secret reference names the owner and the secret ID.** *(Extends decisions 13, 14, 17 and 20.)*

    *Why:* Decision 20 gives the owner and the database of a setting and of a secret, but not the form of the data. A change of more than 1 setting must change all of them or none, and 1 update of 1 document gives that without a transaction. When each feature declares its own settings, the settings package knows no feature (decision 1). The wrap of the system DEK already uses `system` as the tenant ID, so this value also names the installation as an owner. The `keys` collection holds only wrapped DEKs, so a ciphertext has its own collection (decision 17). Associated data with the owner and the secret ID stops a ciphertext that a person copies to another secret.

    - **The settings document.** The `settings` collection has 1 document for the installation settings. The document has 1 field for each value that is different from its default.
    - **A change and a reset.** 1 update of the document applies all the changes of a request, or none. A reset removes the field of the setting, and the default applies again.
    - **The setting definitions.** A feature declares each of its settings in its own package, as a setting definition. The setting registry collects the setting definitions at the start. A setting key with 2 setting definitions stops the start.
    - **The secret reference.** A secret reference has the owner and the secret ID, and it shows no value. The owner is a tenant ID. The reserved value `system` is the owner of each secret of the installation.
    - **The secret provider SPI.** The SPI has 3 operations: it keeps a secret, it reads a secret, and it deletes a secret. A read gives the plaintext as bytes, and the caller zeroes the bytes after use.
    - **The ciphertext.** The secret storage keeps each secret of the installation as 1 document of the `secrets` collection. The collection is in the database that the yml file names.
    - **The associated data.** The associated data of a secret has the owner, the secret ID, and the DEK version. Thus a ciphertext under another secret ID or another owner does not decrypt.

    *(The form of a setting with a list of items is in decision 30. The collection of the secrets of a tenant is in decision 33. The change notifications of the settings service and how a change reaches another core instance are on the [open decisions](#open-decisions) list. The document of the tenant settings is in decision 51.)*

25. **The build rule for the secret fields examines the name and the type of a field. The build rule for the tenant documents examines each read and each write of a collection.** *(Extends decisions 13, 15, 16, 20 and 21.)*

    *Why:* [6.9](#69-build-checks) names the 5 build rules, but it does not say what each rule examines. A rule without an exact limit stops code that the design accepts, or it passes code that breaks the design (decision 21). A field for a password hash or for a token ID has a secret word in its name and holds no secret. An index is not a tenant document, and the data of the installation is outside the tenant rule (decision 20). A permit for a full package also passes the tenant documents that the package gets later.

    - **The secret fields.** The rule examines each text field and each byte field of a `@Document` class. The fields of a tenant document without the annotation, of a superclass, of a subclass, and of each embedded class are also in the rule. A text in a list, in an array, in an optional value, or in a map value is also a text field. The secret words are `password`, `secret`, `token`, `credential`, `apikey`, `privatekey`, and `passphrase`, in upper case or in lower case.
    - **The permitted fields.** The rule permits a field with a secret word in 2 cases. The field has the type of the secret reference, or its name ends with `Hash` or `Id`.
    - **The tenant documents.** The rule examines each read and each write of a collection outside the tenant-document access. A repository interface of Spring Data is also in the rule.
    - **Outside the tenant rule.** The index operations are outside the rule. The building blocks that keep the data of the installation are outside the rule, and [6.9](#69-build-checks) names each one. The building blocks of the MongoDB connection are also outside the rule.
    - **The 3 exceptions.** The 3 exceptions of [6.9](#69-build-checks) do not change (decision 16).
    - **The modules.** The rules for `@Value` and for the cryptography apply to each module. The other 3 rules apply to `core` only, because only `core` has a database.

26. **A bootstrap secret is in an env file next to the yml file. The yml file holds only a placeholder, and the environment of the process has priority over the 2 files.** *(Extends decisions 13 and 14.)*

    *Why:* Core must have the MongoDB URI before it can reach a database, and the URI holds the database password. Thus the secret storage cannot keep this secret (decision 13). The yml file is readable by a group, so the secret goes to a second file that only its owner can read. A placeholder without a value stops the start, so a lost env file does not start core on the default database ([6.6](#66-persistence)). 1 copied file must not give the master key and the database password together (decision 14). A copy of an environment value in a file applies without a message when the variable is absent at a later start.

    - **The bootstrap secret.** A bootstrap secret is a bootstrap value that gives access to something. The first one is the MongoDB URI, which holds the database password. The env file is a part of the yml place of decision 13, not a third place.
    - **The 2 files.** The wizard writes `spring.mongodb.uri: ${OC_MONGO_URI}` into the yml file. The env file `opencelium.env` is in the same directory and gives the whole URI, with its percent-encoding, in `OC_MONGO_URI`. The wizard writes the env file with permissions for its owner only. On a file system without such permissions, the wizard prints a warning.
    - **The start.** At each start, core reads the env file next to the configuration file that has the highest priority. Its entries apply as environment variables, with the name rules of Spring Boot. A start without a `spring.config.*` location looks for the configuration file in `./config/`, then in `./`, then in `/etc/opencelium/` on Linux and macOS.
    - **The priority.** A value has 5 sources. The first source with the value applies: (1) a command-line argument, (2) a system property, (3) the environment of the process, (4) the env file, (5) the yml file.
    - **The form.** Core accepts only the form that the wizard writes: a comment, an empty line, `KEY=value`, or `KEY="value"`. A line in another form, or a file that core cannot read, stops the start. The error names the file and the line number, and it shows no value. When `OC_MONGO_URI` has no value, core stops, and the error names the variable and the env file.
    - **The master key.** The env file is not a source of the root key. `OC_MASTER_KEY` in the env file stops the start, and core reads this variable only from the environment of the process (decision 14).
    - **No copy.** The wizard takes a bootstrap value from an environment variable of its process and does not ask for it. It writes no line in the yml file and no entry in the env file for that value. Thus the environment stays the only source of the value.

27. **Core makes the first admin of a self-host installation at the start. The admin marker gives the admin username of the wizard to the first start.** *(Extends decision 10.)*

    *Why:* A new self-host installation has no OpenCelium user, so nobody can log in through the local strategy (decision 10). The wizard runs before Spring, so the users block of the start makes the password hash and the user document, in 1 place. Another process can do the first start, and a first start can fail, so the handover is a document in the database. The marker is data for 1 start and not a configuration value, and a bootstrap property stays in the files after that start. A start without a terminal, for example in a container, does not see the wizard and must also have an admin. A setup token is a second login path with its own end time and its own cleanup.

    - **The admin marker.** The admin marker is 1 document of the `admin_marker` collection, in the database that the first start uses. Its document ID is the tenant ID. It holds the admin username and no secret. The wizard writes it after the files and before the start.
    - **The start with a marker.** The completion runner is the last step of the start. It makes the admin of the marker through the users block, then it deletes the marker. When an admin exists, it only deletes the marker. Thus a start that stops before it deletes the marker loses no admin and makes no second admin.
    - **The start without a marker.** When the tenant has no OpenCelium user, the completion runner makes the default admin with the admin username `admin`. A tenant with an OpenCelium user and no admin gets no default admin. Thus a deleted admin does not come back.
    - **The admin password.** The first admin gets the fixed admin password of the documentation, without a forced change and without a lock. Each reader of the documentation knows this password until the admin changes it. Thus core writes a warning with the admin username to the log when it makes the default admin. The log does not show the admin password.
    - **Each process.** Each process that starts core runs the completion runner. When 2 processes make the admin at the same time, the users block accepts only 1 admin, and the other process continues. When the admin username belongs to an OpenCelium user that is not an admin, the start stops and keeps the marker.
    - **The mode and the tenant.** The completion runner runs in the self-host mode only, and it binds `self-host-tenant` through the tenant runner (decision 15). In the cloud mode the Service Portal owns the OpenCelium users, so core makes no admin (decision 10). The operations on the marker are in the exceptions of [6.9](#69-build-checks).
    - **No setup token and no setup state.** The first admin logs in through the local strategy, with the normal admin login. Core keeps no setup state after the first start, and the API has no block for a new installation.

28. **A redirect login gives the frontend a login code, a signed token of a third type. The HTTP client exchanges the login code for the 2 tokens of the session.** *(Extends decisions 10, 15 and 17. Changes the clause of decision 18 on the 2 security filter chains. Changes the clause of decision 19 on the form of an error response, for a redirect login only.)*

    *Why:* A redirect login ends with a redirect of the browser, and a redirect has no body for the 2 tokens of decision 18. A token in a URL stays in the history of the browser, and a cookie or a server session is against decision 18. The exchange arrives without a session JWT, so in the cloud mode only a signed token gives the tenant before the tenant bind (decision 15). A random code in a collection gives no tenant, and a collection in the system database adds 1 more exception to [6.9](#69-build-checks). A person can copy the URL, so a login verifier binds the login code to the browser that started the login (RFC 9700). The frontend cannot read a response that core gives to the browser, so an error also goes to the frontend in the URL.

    - **The redirect login.** A redirect login is a login that redirects the browser to an IdP or to the Service Portal. The OIDC login strategy and the redirect path of the Service Portal use the login code (decision 10).
    - **The login code.** The login code is a signed token of a third type, and core signs it with the signing key (decision 17). It holds the ID of the OpenCelium user, the tenant ID, the session ID, a code ID, and the hash of the login verifier. It holds no token and no code of an IdP or of the Service Portal (decision 10).
    - **The type.** The JWT header field `typ` gives the type of the login code (decision 18). Core accepts a login code only at the exchange endpoint. Core does not accept it as a session JWT or as a refresh token.
    - **The login-code chain.** A third security filter chain, the login-code chain, applies to the exchange endpoint only, and it accepts only a login code as the bearer token. Thus the request filter binds the tenant of the login code, also in the cloud mode (decision 15). The refresh chain and the main chain do not change.
    - **The session.** Core starts the session before it redirects the browser to the frontend. Until the exchange, the session record holds the code ID of the login code. It holds no login code and no login verifier (decision 18).
    - **The login verifier.** The HTTP client makes a random login verifier and sends only its hash when it starts the login. The login code holds that hash, and the HTTP client gives the login verifier at the exchange. Core refuses an exchange with a wrong login verifier, and the login code stays valid. The login verifier and its hash are not key material (decision 21).
    - **The exchange.** The HTTP client sends the login code as a bearer token and gets the 2 tokens in the body of the response (decision 18). Only an exchange with the correct login verifier uses the login code, and a login code has 1 use. A second use ends the session, but core accepts a session JWT of that session until it expires (decision 18). An exchange for a locked or deleted OpenCelium user ends the session, as a refresh does (decision 18).
    - **The life of a login code.** A login code expires after a short time. That time is a fixed value, not a bootstrap value and not a runtime setting (decision 13).
    - **The redirect to the frontend.** Core redirects the browser to the frontend, and no parameter of a request changes the target. The login code or the error code is after the `#` of the URL, so the browser sends it to no server.
    - **An error.** An error of an endpoint that the browser opens is a redirect to the frontend with an error code and without a body. The URL shows no message text and no value of the request. The exchange endpoint keeps the problem-details form, and the plan of the feature lists each error code (decision 19).

29. **Core keeps 1 login record for each OIDC login, as a tenant document. A public key of an IdP is not key material.** *(Extends decisions 10, 15, 16, 21 and 25.)*

    *Why:* Until the IdP answers, core must keep the state, the nonce and the PKCE verifier of a login. A server session is against decision 18, and a signed value in the browser cannot refuse a second answer and shows the PKCE verifier. A document in the database lets each core instance complete the login, and a read with a delete gives the record 1 use. The self-host mode binds `self-host-tenant` also on an open endpoint (decision 15), so the record is a tenant document without a new exception to [6.9](#69-build-checks). The PKCE verifier gives no access without the code of the IdP and the client secret, so the record holds no secret (decision 13). The build rule for cryptography finds each key type, and a public key of an IdP is not a key of core (decision 21).

    - **The login record.** Core keeps 1 login record for each OIDC login in the `oidc_logins` collection, as a tenant document (decision 16). The record holds the state, the nonce, the PKCE verifier, the provider ID, and the hash of the login verifier (decision 28).
    - **No secret.** The record holds no token and no code of the IdP, and it holds no client secret. The PKCE verifier gives no access without the code of the IdP and the client secret.
    - **1 use.** When the IdP answers, core reads and deletes the record in 1 operation of the tenant-document access (decision 15). Thus each core instance can complete the login, and a second answer finds no record.
    - **The life of a login record.** A TTL index deletes the record of a login that the person does not complete. Core also refuses an answer of the IdP after that time. The time is a fixed value, not a bootstrap value and not a runtime setting (decision 13).
    - **The tenant.** In the self-host mode, the open endpoints of the login run with the current tenant `self-host-tenant` (decision 15). The OIDC login strategy is not available in the cloud mode (decision 10).
    - **Random values.** The state, the nonce, the PKCE verifier, and the login verifier are random values and not key material. A hash of such a value uses no key. Thus they are outside the cryptography rule (decision 21).
    - **The public key of an IdP.** A public key of an IdP is not key material, because core does not find or generate it for its own cryptography. The OIDC client examines the signature of an ID token with that key. The OIDC client signs nothing, encrypts nothing, and holds no key of core (decision 17).
    - **The 1 building block.** Only the OIDC client of `core.auth.oidc` examines a signature outside `core.secrets`, and only with a public key of an IdP.

    *(The login record of a Service Portal login is on the [open decisions](#open-decisions) list. The database of the indexes of a tenant collection in the cloud mode is also on that list.)*

30. **A setting can hold a list of items, and each item can hold 1 secret. The settings document keeps the list in 1 field, with a secret reference in each item.** *(Extends decisions 13, 20 and 24.)*

    *Why:* An installation can have more than 1 OIDC provider, each with a client secret, and decision 24 gives a secret setting only 1 secret. Setting keys for each item limit the number of items, and endpoints of the feature add a second path next to the settings API. A list in 1 field of the settings document changes all its items or none in 1 update, without a transaction (decision 24). A read shows a masked value for each secret, so a client that sends a read back must not replace a secret with the mask. An item thus needs an ID that does not change, so that core finds the secret that the item keeps. When an item keeps its secret and gets a new address, core sends the secret to that address, which is against decision 13.

    - **The list.** A setting definition can declare a list of items as the value of its setting. It names the fields of an item, the ID field, and at most 1 secret field. The settings package knows no feature (decision 24).
    - **The rule of the feature.** A setting definition can have a rule of its feature for a valid value. The settings service applies the rule before it changes the settings document.
    - **The database value.** The settings document keeps the list in the field of its setting key. Each item keeps a secret reference in its secret field, and the secret storage keeps the ciphertext (decision 24).
    - **A change.** A change gives the full list. 1 update of the settings document applies the change, or it changes nothing (decision 24).
    - **The masked value.** A read and the response to a change show a masked value for the secret of each item. A change that gives the masked value as a secret is not valid. No API gives the plaintext or the secret reference (decision 13).
    - **A kept secret.** An item of a change without a secret keeps the secret of the item with the same ID. An item with a new address for its secret must give the secret again, for example an OIDC provider with a new issuer URL. Thus core sends a kept secret only to the address of that secret (decision 13).
    - **A removed secret.** After the update, core deletes the secret of each removed item and each replaced secret. A reset of the setting deletes the secret of each item.
    - **The read of a feature.** A feature reads its setting only through the settings service (decision 13). The settings service gives the feature each item with its secret reference, and never the plaintext. The feature reads the plaintext through the secret provider SPI at the moment of use, and it zeroes the bytes after use (decision 24).
    - **The first list.** The first setting with a list is `oidc.providers`, an installation setting. Each client secret of the setting is a secret of the installation (decision 20).

    *(A field with a list of texts and the default of a field are in decision 31. The rule of a feature that sends the secret of a change is in decision 32. A list setting of a tenant, and a secret that must have another field of its item, are in decision 51. A field with a list of sub-items is in decision 58. The change notifications of the settings service stay on the [open decisions](#open-decisions) list.)*

31. **A field of an item can hold a list of texts, and a field can have a default. The address of a secret can be a list of texts.** *(Extends decision 30. Changes its clause on a kept secret, for an address that is a list of texts.)*

    *Why:* An LDAP configuration has 1 or more server URLs, and core sends the bind password to each of them. Decision 30 gives the secret of an item 1 address in 1 text. If 1 text holds all the server URLs, core cannot find the server URL that is new. With a list of texts, core compares each server URL with the stored server URLs, so a kept secret goes to no new address. Some fields, for example the email-link option or the timeout of an LDAP server, must have a value when the admin gives none. If the feature applies that default, a read of the settings API does not show the value that core uses.

    - **A list of texts.** A field of an item can hold a list of texts. The setting definition gives the limits for each text, and it can limit the number of texts. The ID field and the secret field are not lists. The settings package knows no feature (decision 24).
    - **The address of a secret.** The address of the secret of an item can be a list of texts. Each text of the list is then 1 address of that secret.
    - **A kept secret.** An item keeps its secret only when the stored item has each text of the address. Core compares the texts exactly. An item with a new text in the address must give the secret again. An item that removes a text, or that gives the same texts in another order, keeps its secret. Thus core sends a kept secret only to an address of that secret (decision 13).
    - **The default of a field.** A field of an item can have a default. The ID field and the secret field have no default. An item of a change must give each field without a default. The secret field is the exception: an item without a secret keeps its secret (decision 30).
    - **Where the default applies.** The settings service gives the default for an item without a value in that field. The default applies in a read of the settings API and in the read of a feature. It also applies when the rule of the feature examines a change (decision 32).
    - **The first setting.** The first setting with a list of texts is `ldap.directories`, an installation setting (decision 20). Its server URLs are the address of the bind password. Its timeout is a field with a default.

    *(The rule of a feature that uses the secret of a change is in decision 32. An optional field without a default is in decision 51. A field with a list of sub-items is in decision 58.)*

32. **The rule of a feature can send the secret of a change to the address of that secret, before the change applies. Each request of the rule has a time limit.** *(Extends decisions 13, 24 and 30.)*

    *Why:* A wrong bind DN or a wrong bind password stops each LDAP login, and the admin sees this only at the next login. A bind before the change shows the fault in the response to the change, and a refused bind changes nothing. A separate test endpoint is a second path next to the settings API (decision 30). The rule of a feature runs before the settings document changes, so it is the place for the bind. No decision says that a rule can send a secret to another system, and decision 13 permits a plaintext only at its use. The rule examines the configuration of the change, so its time limit is the timeout of the change and not the stored one.

    - **The secret of a change.** The secret of a change is the secret that an item of the change gives, or the secret that the item keeps (decision 30).
    - **The use.** The rule of a feature can send the secret of a change to another system, to examine the value of the change. The rule sends the secret only to the address that the same item of the change gives.
    - **The order of the checks.** The settings service examines the form of the change and the kept secrets before it applies the rule of the feature (decisions 30, 31). The settings service gives the rule the stored value that it examined, from 1 read of the settings document. Thus the rule of the feature gets no kept secret for a new address.
    - **The plaintext.** The rule reads a kept secret through the secret provider SPI at the moment of use, and it zeroes the bytes after use (decision 24). The rule and the building block that sends the secret keep no copy of it after the check (decision 13).
    - **A refused change.** When the other system refuses the secret, or when no address answers, the change is not valid, and core changes nothing (decision 30). The error `invalid-settings` gives the setting key and a problem of the feature (decision 23). The problem is a fixed code. No response and no log line shows the secret or an answer of the other system.
    - **The time limit.** Each request of the rule to another system has a time limit. When the change gives that time limit, the rule uses the value of the change and not the stored value. For a field that the change does not give, the default applies (decision 31).
    - **The first rule.** The first rule that sends a secret is the rule of `ldap.directories`. It binds with the bind DN and the bind password of the change, at the server URLs of the change in their order. The timeout of the change limits each request to an LDAP server.

    *(The encryption of a connection that carries a secret stays on the [open decisions](#open-decisions) list.)*

33. **Core keeps each secret of a tenant in 1 document of the `tenant_secrets` collection, as a tenant document. The wrapped DEK of a tenant is a tenant document of the `keys` collection.** *(Extends decisions 14, 15, 16, 17, 20, 24 and 25.)*

    *Why:* Decision 24 gives a collection to the secrets of the installation, but no decision gives one to the secrets of a tenant. With 1 secret provider for the 2 owners, a feature uses the same SPI for each secret. The building block for the secrets of the installation reads the `secrets` collection without a tenant (decision 20). In 1 collection for the 2 owners, its permit also passes the secrets of a tenant (decision 25). The start checks already read the `keys` collection without a tenant and take each document as a wrapped DEK (decisions 14, 17). Thus the DEK of a tenant in that collection needs no new exception to [6.9](#69-build-checks), and the wrap keeps the 2 owners apart.

    - **1 secret provider.** 1 secret provider keeps the secrets of the 2 owners. It selects the collection from the owner of the secret reference (decision 24). The secret provider SPI does not change.
    - **The collection of each owner.** The secrets of the owner `system` stay in the `secrets` collection (decision 24). Each secret of a tenant is 1 document of the `tenant_secrets` collection. The `tenant_secrets` collection holds only tenant documents.
    - **The tenant-document access.** The secret storage reads, writes, and deletes a secret of a tenant only through the tenant-document access (decisions 15, 16). Thus the secret is in the database of its tenant, and it does not exist for another tenant.
    - **The DEK of a tenant.** Core makes the DEK of a tenant at the first secret of that tenant (decision 14). The wrapped DEK is a tenant document of the `keys` collection, on the tenant-document access.
    - **1 collection for the wrapped DEKs of the 2 owners.** In the self-host mode, the `keys` collection of the 1 database holds the wrapped system DEK and the wrapped DEK of `self-host-tenant` (decision 17). The wrap authenticates the tenant ID, so a wrapped DEK of 1 owner does not unwrap for another owner (decision 14).
    - **1 DEK for all core instances.** A unique index accepts only 1 DEK of a tenant for each version. When the index does not accept the DEK of a core instance, that instance reads the DEK in the collection (decision 17).
    - **The build rules.** The secret storage and the DEK access each have a part for the data of the installation. Of these 2 building blocks, only those parts are outside the rule for the tenant documents (decision 25). The 3 exceptions of [6.9](#69-build-checks) do not change: the start checks already read the `keys` collection without a tenant.

    *(The TOTP secret and the recovery codes are in decision 34. The collection of the tenant settings is in decision 51. The database of the indexes of a tenant collection in the cloud mode is on the [open decisions](#open-decisions) list.)*

34. **A TOTP secret and each recovery code are secrets of the tenant. Only `core.secrets` calculates a TOTP code, and 1 response shows each of these secrets 1 time.** *(Extends decisions 10, 14, 20, 24 and 33. Changes the clause of decision 13 that no API reads a credential back, for a new TOTP secret and new recovery codes only. Changes the clause of decision 21 on a random value that is not key material, for a TOTP secret only.)*

    *Why:* Core must read a TOTP secret to calculate a TOTP code, so core cannot keep only a hash of it. The authenticator app must get the TOTP secret, and the person must get the recovery codes, so 1 response shows each value. The calculation uses the TOTP secret as the key of HMAC-SHA1, and the build rule for cryptography already finds each key type (decisions 21, 29). A recovery code of 10 digits has 10,000,000,000 values, so a person with a copy of the database can try each value against a hash. A ciphertext under the DEK of the tenant gives that person nothing to try, because the root key is outside each database (decision 14). With 10 recovery codes, 1 guess in 1,000,000,000 is correct, compared with 3 in 1,000,000 for a TOTP code, so more digits add no protection.

    - **A secret, not key material.** A TOTP secret is a secret of the tenant and not key material. The secret rules of decision 13 apply to it, with the 1 exception of this decision.
    - **The storage.** A TOTP secret is 1 secret of the tenant, and each recovery code is 1 secret of the tenant (decisions 20, 33). The DEK of the tenant encrypts each of them (decision 14), and core keeps no hash of them. After core removes a secret reference from the user document, core deletes that secret (decision 30).
    - **The user document.** The user document holds the state of TOTP, the secret references, and the last accepted time step. It holds no TOTP secret and no recovery code (decisions 13, 25).
    - **The 2 responses.** The setup response shows a new TOTP secret 1 time, as text and in the otpauth URI. The confirm response shows the new recovery codes 1 time. No other response and no log line shows them, and core does not recover a lost value.
    - **The calculation of a TOTP code.** The calculation uses a TOTP secret as the key of HMAC-SHA1 (RFC 6238). The cryptography rule applies to this calculation, and only a building block of `core.secrets` does it (decision 21).
    - **Other packages.** The package `core.auth` gives a TOTP code to that building block and gets only the result. It gets a TOTP secret only as the text for the setup response.
    - **The recovery codes.** A recovery code has 10 digits and 1 use. It is a random value and not a key, so it is outside the cryptography rule (decision 21). The TOTP block limits the wrong recovery codes of an OpenCelium user (decision 35).
    - **The plaintext.** Core reads a TOTP secret or a recovery code through the secret provider SPI at the moment of use. It zeroes the bytes after use and keeps no copy (decisions 13, 24).

    *(The TOTP challenge, the wrong-code count, and the TOTP block are in decision 35.)*

35. **Core keeps 1 challenge record for each TOTP challenge, as a tenant document. The user document holds the wrong-code count for the TOTP block.** *(Extends decisions 10, 15, 16, 20, 21, 24, 29 and 34. Changes the clause of decision 18 on the 2 tokens in the response to a login, for a local login with TOTP on only.)*

    *Why:* After a correct password, core must keep the state of the local login until the HTTP client gives a TOTP code. A server session is against decision 18, and a signed token of a fourth type cannot stop after 1 use without a record. A record in the database lets each core instance complete the local login, and a delete of the record gives the TOTP challenge 1 use. TOTP is only in the self-host mode, which binds `self-host-tenant` on an open endpoint (decision 15), so the record is a tenant document. A count on the challenge record starts again at 0 with each new TOTP challenge, so the user document holds the count. The limit of the wrong codes gives no access, and the self-host mode has 1 tenant, so it is an installation setting (decisions 13, 20).

    - **The TOTP challenge.** When TOTP is on, the response to a correct password holds a TOTP challenge and no token (decision 18). The TOTP challenge is a random value. It is not a token, so the 3 security filter chains do not change (decision 28).
    - **The challenge record.** Core keeps 1 challenge record for each TOTP challenge in the `totp_challenges` collection, as a tenant document (decision 16). The record holds the hash of the TOTP challenge, the ID of the OpenCelium user, and the end. The TOTP challenge is not key material, and its hash uses no key (decisions 21, 29).
    - **1 use.** After a correct TOTP code or recovery code, core deletes the record in 1 operation of the tenant-document access (decision 15). Then the session service starts the session (decision 18). Thus a TOTP challenge starts 1 session at most, and each core instance can complete the local login.
    - **The life of a TOTP challenge.** A TTL index deletes the record of a local login that the person does not complete. Core also refuses a TOTP challenge after its end. The time is a fixed value, not a bootstrap value and not a runtime setting (decision 13).
    - **The tenant.** Only a local OpenCelium user of the self-host mode can have TOTP on (decision 10). The open endpoint of the TOTP challenge runs with the current tenant `self-host-tenant` (decisions 15, 29).
    - **The wrong-code count.** The user document holds the wrong-code count and the end of the TOTP block. Thus the count applies to each TOTP challenge of the OpenCelium user and on each core instance. A wrong code in a request that turns off TOTP also counts.
    - **The limit.** The installation setting `totp.max-wrong-codes` gives the limit of the wrong codes (decision 20). The TOTP layer declares the setting definition, and an installation admin changes the setting through the settings API (decisions 22, 24). Core reads the setting through the settings service at each wrong code, and core keeps no copy of the value.
    - **The TOTP block.** At the limit, core refuses each code of that OpenCelium user for a fixed time (decision 13). The open sessions of that OpenCelium user continue (decision 18).

    *(The change notifications of the settings service stay on the [open decisions](#open-decisions) list.)*

36. **Each feature package of core names the features that it can use, and Spring Modulith examines these boundaries in the build.** *(Extends decision 1.)*

    *Why:* Decision 1 gives the feature-package boundaries to rules of the build, but no rule examined a dependency between 2 feature packages. Thus a class could use each class of another feature. Spring Modulith has these rules, and it examines the code with ArchUnit.

    - **The feature package.** A feature package is a package directly under `io.opencelium.core`. A sub-package is internal to its feature.
    - **The feature declaration.** The feature declaration of a feature package names each other feature that the feature can use. The build fails on a use of a feature that the feature declaration does not name. It also fails on a feature package without a feature declaration.
    - **No dependency cycle.** The features do not make a dependency cycle.
    - **The published type.** A feature can give a name to a sub-package or to a type of a sub-package. Another feature can use it only when its feature declaration has that name. The build can limit a name to 1 feature.
    - **The library.** The annotations of Spring Modulith are in the code. Core does not have the library at runtime.

37. **The invoker format has 1 model in `common`, with an XML form for the invoker files and a JSON form for the REST API. 1 building block of `execution` reads each path of an invoker.** *(Extends decisions 3 and 19.)*

    *Why:* OpenCelium users write invoker files, and the engine evaluates the paths of an uploaded file on shared workers. The reader of a path uses Jayway JsonPath with its dependency json-smart, so it is not in `common`. A worker has no `core`, so the reader is not in `core`. The filter `=~` runs a regular expression of the file without a time limit, so 1 regular expression can use a CPU without an end. A later version can add a feature of the dialect, but a removed feature breaks files. No decision says which change of the format needs a new version.

    - **The contract of the format.** The package `common.invoker` holds the invoker model, the description of the format, the XSD file, and the JSON schema. The description is the 1 source of the structure: the check of core uses it, and the build compares the 2 files with it. The XSD file accepts some files that the check refuses.
    - **The fields of a body.** The fields help the workflow editor. They are not a rule for the real data, and a workflow can use other data. In the JSON form, each body also has a sample body. Core makes it from the fields, and the invoker model does not hold it.
    - **The path dialect.** A path of an invoker uses the Jayway dialect of JSONPath, without the filter `=~`. 1 building block of `execution.path` parses each path with Jayway JsonPath and refuses a path outside this dialect. The check and the engine use it (decision 3), and the invoker model holds a path as text.
    - **The version of the format.** A new optional element or attribute keeps the value of `formatVersion`. A change that refuses a valid file, or that changes its meaning, gets a new version. Core converts a file of an earlier version at the check and at the upload. An earlier core refuses a later optional element as an unknown element.
    - **The error codes of the check.** The check result is not an error response (decision 19). The package `core.invoker` keeps its error codes in 1 list, each with 1 fixed message. A code does not change, and the build fails when a change removes a code.
    - **The size limit.** The installation setting `invokers.max-size-mb` gives the largest size of 1 invoker (decisions 13, 20). The package `core.invoker` declares the setting and reads it at each check (decision 24).

    *(The relation of the placeholder of an invoker and OCEL is on the [open decisions](#open-decisions) list. The step reference and the exception to the version rule for the text of an item are in decision 38. Paging and the exception to the version rule for the path `header.$.link.NAME` are in decision 39.)*

38. **The values of an invoker go through the config, and the step references give the order of the authentication steps. A step reference is a second form next to the placeholder.** *(Extends decisions 3, 13 and 37. Changes the clause of decision 37 on the version of the format, for the text of an item only.)*

    *Why:* Many external APIs give a token only in the response to a first request, and each other request of a connector must send it. With 1 path for these values, an operation names an item and does not know which authentication step gives the value. A second order in the file can disagree with the step references, so the step references are the only source of the order. An item name does not start with `#`, so a step reference is never a placeholder. A conversion cannot give a text to a private item, and `\{` repairs a brace in a default value, so a second version gives little. The format and its check replace no value, so they give no facts for the relation of the 2 forms and OCEL.

    - **The 2 forms.** A placeholder `{name}` names an item of the config. A step reference `{#stepId.path}` names an authentication step and a path in its response. An item name does not start with `#`. Thus a step reference is not a placeholder.
    - **The private items.** A private item has a text, and the text gives the rule for its value. A computed item makes its value from its text and from the items that its placeholders name. A step item gets its value from the response of an authentication step, through 1 step reference.
    - **The values go through the config.** A request of an operation or of an authentication step gets a value of the config only through a placeholder. A step reference occurs only in a step item: in its text and in its `lifetime`. Thus a value of an authentication step goes to a request only through a step item.
    - **The order of the authentication steps.** The step references give the order of the authentication steps, and the file gives no other order. An authentication step runs before each request that needs the value of 1 of its step items. A reference cycle has no order, so the check refuses it.
    - **The path and the 2 readers.** The path of a step reference is a path of the path dialect (decision 37). The reader of a step reference is in `execution.path`, because it must know that dialect. The reader of a placeholder is in `common.invoker`. The check and the engine use the same 2 readers (decision 3).
    - **The text of an item.** The check result and the REST API give the text of each item. The text is not a secret, and core does not encrypt it. Thus an invoker file is not a place for a credential (decision 13).
    - **The version of the format.** The rules of this decision for the text of an item are part of version 1 of the format. They refuse a private item without a text, and a placeholder in the default value of an asked item. In the text of an item, `\{` gives the character `{`, and `\:` gives the character `:`. This is the 1 exception to the version rule of decision 37.

    *(The relation of the 2 forms and OCEL stays on the [open decisions](#open-decisions) list. The value of a step item for a request of core is in decisions 53 and 54. The place of that value for a worker is also on that list. The second exception to the version rule of decision 37 is in decision 39.)*

39. **Paging is a part of the execution of 1 operation in the engine. The engine sends the page requests in sequence and gives 1 response.** *(Extends decisions 3, 12 and 37. Changes the clause of decision 37 on the version of the format, for the path `header.$.link.NAME` only. Changes the clause of decision 38 on the 1 exception to that rule.)*

    *Why:* Many external APIs give a long list in pages, and a workflow node must get the list as 1 response. The response of a page gives the value for the next request. The engine reads 1 next value and writes all array elements at 1 place, so each path of a pagination must name 1 place. A response gives the next URL, and a page request to another host sends the credentials of the connector to that host. Without this decision, a header value is a text, and the path `header.$.link.NAME` reads no value from it. Thus no valid file uses this path for a value, and a second version gives little.

    - **Paging in the engine.** Paging is a part of the execution of 1 operation, and it is in `execution`. The 2 deployment shapes get paging from the same engine (decision 3). The check of core examines a pagination and sends no page request.
    - **The 1 response.** The engine sends the page requests of 1 operation in sequence. It gives 1 response, with the array elements of all pages in 1 page array. A checkpoint holds this response and no page (decision 12).
    - **The model and the rules.** An operation of the invoker model holds its pagination. An authentication step has the same model, and its pagination is always empty. The description of the format gives the structure of a pagination, with the fixed list of the paging kinds. The rules of each paging kind are rules of the check in `core.invoker` (decision 37).
    - **The paths and the target.** Each path of a pagination is a definite path: it names 1 place of the response. The reader of a path in `execution.path` tells if a path is a definite path. A target names 1 place of the request and is not a path, so its reader is in `common.invoker`. The check and the engine use the same 2 readers (decision 3).
    - **The next URL.** A next URL has the scheme, the host and the port of the first request of the operation. If not, paging stops with an error. The engine follows no redirect of a page request to another scheme, host or port. Thus the credentials of a connector go only to the external system of the first request.
    - **The version of the format.** The pagination is a new optional element, so it keeps `formatVersion` 1. In each path of an invoker, `header.$.link.NAME` gives the URL of the link with the relation type `NAME` (RFC 8288). This meaning is a part of version 1 of the format. It is the second exception to the version rule of decision 37, and decision 38 holds the first.

    *(The limit of paging is on the [open decisions](#open-decisions) list.)*

40. **Each resource with an ACL has a revision number. A change must give the revision number that the HTTP client read, and core keeps the change only when the stored revision number is the same.** *(Extends decisions 7 and 19.)*

    *Why:* 2 HTTP clients can read the same resource and change it. Without a condition, the second change removes the first change without a message. HTTP gives a standard for this problem (RFC 9110, RFC 6585), and many HTTP clients know it. 1 rule for all resources keeps the HTTP clients simple. The revision number is in the document, so 1 conditional update examines it and adds 1, without a lock and without a transaction.

    - **The revision number.** The document of each resource of decision 7 holds a revision number. A new resource gets the number 1. Each write that changes the resource adds 1, also a replace that examines no revision number, for example an upload with replace.
    - **The read.** A read of 1 resource gives its revision number in the header `ETag` as a strong `ETag`, for example `ETag: "8"`. The response to a change gives the next revision number in the same form.
    - **The change.** A change must have the header `If-Match` with the revision number that the HTTP client read. Core compares strongly: a weak `ETag` and another revision number get the status code 412, and core keeps nothing. A change without `If-Match`, or with `*`, gets the status code 428. Core examines the access first: an unknown ID and a resource without access get the same status code 404 before core examines `If-Match`. A read after a failed conditional update keeps the access condition.
    - **1 conditional update.** Core writes a change with 1 conditional update on the resource ID, the access condition and the revision number. Of 2 changes with the same revision number, only 1 matches.
    - **Outside the rule.** The settings API (decisions 24 and 30).

    *(A change of an ACL entry is in decision 41. An icon write is in decision 42. The result of a connector test is in decision 49. The connector session is in decision 54. The move of a resource to a new owner is in decision 60.)*

41. **Each resource with an ACL holds its owner and its ACL entries in its document. The access control gives the access rule in 2 forms, and the rule "tenant admin" gives Admin on each resource of a tenant.** *(Extends decisions 7, 11, 15, 22, 23 and 40. Changes the clause of decision 7 on the first increment. Changes the clause of decision 22 on the 1 place, for a permission rule on 1 resource only. Changes the clause of decision 40 on a write that changes the resource, for a change of an ACL entry only.)*

    *Why:* The invokers are the first resources that OpenCelium users share, before the connectors and the workflows of decision 7. Decision 40 asks for 1 conditional update with the access condition, so the ACL entries must be in the document of the resource. A feature needs the access rule as an access level and as a query condition, and 2 copies of 1 rule drift. The engine also enforces an ACL and cannot use `core`, so the access-control model of `common` gives the access level (decision 7). The method security runs before core reads a resource, and it does not see a resource ID in a body. The resources of an OpenCelium user who leaves must stay available, so 1 rule gives an admin of the tenant access to them.

    - **The first resource with an ACL.** The invoker is the first resource with an ACL. The connectors and the workflows get the same stored form and the same access control (decision 7).
    - **The access levels.** An access level is a permission level of decision 7. The access-control model of `common.acl` holds the 5 access levels in 1 order: View, Execute, Edit, Delete, Admin. Each access level contains each lower access level. A feature names the access levels that its resource accepts.
    - **The access levels of an invoker.** An invoker accepts View, Edit, Delete and Admin. View permits a read and a download. Edit permits a change, and Delete permits a delete. Admin permits a read and a change of the ACL entries. An invoker has no access level Execute, because only a connector and a workflow run.
    - **The stored form.** The document of a resource holds the user ID of its owner in the field `owner` and its ACL entries in the list `acl`. An ACL entry holds its subject and the name of its access level. The subject is the user ID of 1 OpenCelium user, or all OpenCelium users of the tenant. A resource has 1 ACL entry or less for each subject. An ACL entry for a group adds a third subject and changes no stored ACL entry.
    - **The tenant.** An ACL entry is a part of the document of its resource, and it holds no tenant ID. The tenant ID of that tenant document applies to it (decisions 11, 15). Thus an ACL entry gives no access to an OpenCelium user of another tenant.
    - **The access rule.** The owner has Admin, and no ACL entry changes this. The tenant admin has Admin. An ACL entry gives its access level to its subject. The highest of these access levels applies. Without an access level, the resource does not exist for the OpenCelium user.
    - **The rule "tenant admin".** The rule "tenant admin" is a second permission rule of the access control for a role (decision 22). In the self-host mode, an OpenCelium user with the role `ADMIN` passes the rule. In the cloud mode, no OpenCelium user passes it. The tenant admin has Admin on each resource of the current tenant only. The rule gives no access to the data of the installation, so it is not the rule "installation admin" (decision 20).
    - **The 2 forms.** The access-control model of `common.acl` gives the access level that the owner and the ACL entries give to 1 OpenCelium user. Thus the engine can use the same calculation (decision 7). The access control of `core.authz` adds the rule "tenant admin" to that access level. It also gives the access rule as the access condition, a condition of a query on the fields `owner` and `acl`. In core, a feature asks only the access control, and it holds no copy of the access rule (decision 22).
    - **A permission rule on 1 resource.** The method security does not apply a permission rule on 1 resource. The service of the feature reads the owner and the ACL entries of the resource 1 time. It gives them to the access control and names the necessary access level. The feature reads no role: the access control gets the roles as authorities (decision 22). The method security applies a permission rule for a role to an endpoint (decision 22).
    - **A refused request.** Without an access level, the feature gives the error of an unknown ID, with the status code 404 (decision 40). With an access level that is too low, the access control refuses the request. The access-denied handler then writes the status code 403 (decision 23). For a list of resources, the response `access-denied` has the field `keys` with the ID of each such resource.
    - **The writes.** The feature of a resource writes its ACL entries, and the access control writes nothing. Each write to a resource has the access condition in its conditional update (decision 40).
    - **A change of an ACL entry.** A change of an ACL entry does not change the content of the resource. Thus it keeps the revision number, and its request has no header `If-Match` (decision 40). A change of the content keeps the owner and the ACL entries.

    *(The role `MEMBER` and the RBAC layer are in decision 55. The OpenCelium user who passes the rule "tenant admin" in the cloud mode and the access levels of a workflow stay on the [open decisions](#open-decisions) list. An ACL entry for a group is also on that list. The icon write, which has no access condition, is in decision 42. The items of the invoker of a connector, which the read of that connector gets without an access level, are in decision 44. The rule for a change of the values of a connector by an OpenCelium user who is not the owner is in decision 46. The response to the delete of an invoker that a connector uses is in decision 47. The access levels of a connector and the access level Execute are in decision 48. The rule "tenant admin" for the tenant settings is in decision 51. The move of the resources of a deleted OpenCelium user to a new owner, and the removal of its ACL entries, are in decision 60.)*

42. **Core keeps each icon as 1 tenant document of the `icons` collection. 1 icon endpoint gives the icons of each kind of subject, and the feature of each kind gives the access rule.** *(Extends decisions 15, 16, 22, 36, 40 and 41. Changes the clause of decision 41 on the writes, for an icon write only.)*

    *Why:* An icon in the document of its subject adds the image to each read of that document. A file on a disk is not in the database of its tenant, and another core instance cannot read it (decision 11). An uploaded image can hold personal data, for example a GPS position, and content that attacks a decoder. Thus 1 building block decodes each upload, and core keeps only a new PNG. The access rule of a subject is in the feature of that subject, and a call from the icon feature to each such feature makes a dependency cycle (decision 36).

    - **The tenant document.** Each icon is 1 tenant document of the `icons` collection, on the tenant-document access (decisions 15, 16). The document ID holds the kind and the ID of the subject, so the collection needs no new index. Core keeps no icon on a disk, in the document of its subject, or in the data of the installation (decision 20).
    - **The clean copy.** The icon feature decodes each upload in memory and keeps only a new PNG without the metadata of the upload. The limits of an upload are fixed values of the code, not bootstrap values and not runtime settings (decision 13).
    - **The 1 endpoint.** The path of the icon endpoint names the kind and the ID of the subject. The icon endpoint is a protected endpoint, and no URL gives an icon without a session JWT (decision 18). A response with the data of a subject gives the fingerprint of its icon and no URL.
    - **The access rule of a kind.** The icon feature declares 1 access contract, and the feature of each kind implements it. Thus the icon feature uses no feature of a subject (decision 36). Core does not start when a kind has no implementation or 2 implementations. Core examines the access before it reads the upload.
    - **The OpenCelium user.** An OpenCelium user is not a resource with an ACL. The access control has the rule of the icon of an OpenCelium user (decision 22). Only that OpenCelium user sets and removes the icon, and the rule "tenant admin" does not apply (decision 41). Each OpenCelium user of the tenant reads it.
    - **The revision number.** An icon write is not a change of its subject. It keeps the revision number of the subject, and its request has no header `If-Match` (decision 40). The icon write has no access condition, because it is not a write to the document of the subject (decision 41).
    - **The fingerprint.** Core calculates the fingerprint from the kept PNG with a hash without a key. Thus the fingerprint is outside the cryptography rule (decision 21).

    *(The icons of a connector and of a workflow are not part of this decision. The icon of a deleted OpenCelium user, and the set of an icon by a deleted sender, are in decision 60. The icon endpoint has no permission rule for a role (decision 55).)*

43. **Core makes its OpenAPI document from the code of its endpoints. A bootstrap property turns the API documentation on, and the API documentation is then open.** *(Extends decisions 13, 18, 19, 22 and 23. Changes the clause of decision 19 on the list of error codes in the plan. Closes the open decision on the REST API contract style, for the OpenAPI document only.)*

    *Why:* The frontend and other HTTP clients must know the paths, the bodies, the status codes and the error codes of each endpoint. A file that a person writes next to the code becomes incorrect when an endpoint changes. The OpenAPI document shows the structure of the REST API without a login, so an operator decides if an installation shows it.

    - **1 source.** The code of each endpoint gives its endpoint group, its summary and its description. It also gives each parameter, each body field and each status code with its error codes. Core makes the OpenAPI document from this code. The repository and the build output have no OpenAPI file.
    - **The error codes.** The code of an endpoint names its error codes for each status code. Thus the plan of a feature does not keep a second list of them (decision 19).
    - **The tokens and the permission rules.** Core names the token of each endpoint from the rules of the security filter chains (decision 18). It names the permission rule of each endpoint from its annotation (decision 22). Thus a new endpoint gets its token and its permission rule in the OpenAPI document without more code.
    - **The error body.** Each error response has 1 form in the OpenAPI document: the problem-details form with the error code (decisions 19, 23). An error with more fields declares them.
    - **The bootstrap property.** The property `springdoc.api-docs.enabled` turns the API documentation on. Its library owns the name, so the name does not change (decision 13). Its default is `false`. A value other than `true` or `false` stops the start. The paths and the options of the Swagger UI are fixed values of the code.
    - **The access.** When the API documentation is on, its paths are open endpoints without a token. Each other endpoint keeps its token and its permission rule. The Swagger UI loads no file from another host, and a URL parameter cannot select another OpenAPI document.
    - **The build check.** A test reads the OpenAPI document. A missing description and an endpoint that is not in the OpenAPI document stop the build ([6.9](#69-build-checks)).

    *(The API documentation of the worker is not part of this decision, because the worker has no REST API (decision 4). The error response that no feature writes stays on the [open decisions](#open-decisions) list.)*

44. **The connector feature reads the items of an invoker through the published types of 1 sub-package of the invoker feature. The read of a connector gets the items of its invoker also without an access level on that invoker.** *(Extends decisions 36, 38 and 41. Changes the clause of decision 41 on a resource without an access level, for the invoker of a connector only.)*

    *Why:* The make and the read of a connector use the items of the config of its invoker. A copy of the items in the connector document is incorrect after a change of the invoker. An OpenCelium user can have an access level on a connector and no access level on its invoker. The read of that connector must mask the value of each protected item and name each required item without a value. The name, the access and the required flag of an item give no value of a connector and no credential. A type that each feature can use gives each feature these items without an access level, so a build rule limits it.

    - **The published types.** A sub-package of `core.invoker` holds 1 service and the 2 values of its operations, and they are published types (decision 36). The service gives the items of the config of 1 invoker. The build limits their name to the connector feature. The invoker feature does not use the connector feature.
    - **No copy of the items.** The connector document holds each value with its item name, and no other part of an item. Thus each read of a connector uses the items that the invoker has at that time.
    - **The operation with View.** 1 operation gives the items to a sender with View on the invoker. It gives the name, the access and the required flag of each item, and the default value of a public item. The invoker feature examines the access through the access control, and the connector feature reads no ACL entry of an invoker (decision 41). Without that access level, the invoker does not exist for the sender.
    - **The default value.** This operation gives the default value of a public item as a text without its escapes. The reader of a placeholder of `common.invoker` gives that text (decision 38). Thus the connector feature has no second reader of an escape.
    - **The operation without an access level.** A second operation gives the name, the access and the required flag of each item, and it names no access level. Only the read of a connector uses it. That read masks the value of each protected item and names each required item without a value. The sender of that read has an access level on the connector (decision 41). This operation gives no default value and no other part of the invoker.
    - **The clause of decision 41.** Without an access level on the invoker, the sender of that read gets the invoker key and the item names. This is the 1 exception to the rule that such an invoker does not exist for the OpenCelium user (decision 41). Each endpoint of the invokers keeps that rule.

    *(The access levels of a connector are in decision 48. The secrets of a connector are in decision 45. A stored text of an item that the invoker marks as protected after the make is in decision 46. The delete of an invoker that a connector uses is in decision 47. The invoker read of a connector test is in decision 49.)*

45. **Each value of a protected item of a connector is 1 secret of the tenant. A make keeps the secrets before it writes the connector document, and core deletes them when that write is not successful.** *(Extends decisions 13, 15, 16, 24, 33 and 40.)*

    *Why:* A later change of a connector replaces 1 credential and keeps the others. With 1 secret for all credentials, core must decrypt the other credentials to write them again, but a plaintext is only for its use (decision 13). A list setting and the recovery codes already use 1 secret for each value (decisions 30, 34). A make writes documents of 2 collections, so 1 update of 1 document cannot keep all of them or none (decision 24). With the document first, a second write adds the secret IDs, and each write that changes a resource adds 1 to its revision number (decision 40). A read between these 2 writes also shows a connector without its credentials.

    - **1 secret for each value.** Each value of a protected item of a connector is 1 secret of the tenant (decision 33). The connector feature keeps it through the secret provider SPI, with the current tenant as the owner (decision 24).
    - **The connector document.** Each connector is 1 tenant document of the `connectors` collection, on the tenant-document access (decisions 15, 16). It holds the secret ID in place of each such value, and no plaintext (decisions 13, 25). The tenant of the document is the owner of each such secret. Thus the tenant ID of the document and the secret ID give the secret reference (decision 24).
    - **The order of the writes.** A make examines its body and the access to its invoker before the first secret write. It keeps each secret, then 1 write adds the connector document with the secret IDs and the revision number 1 (decision 40). Thus no read shows a connector without its secrets.
    - **A make that stops.** When a secret write is not successful, core deletes each secret of that make and writes no connector document. When the write of the connector document is not successful, core deletes each secret of that make. A connector name in use that the unique index refuses is such a case, also for 2 makes at the same time.
    - **The accepted risk.** If core stops between a secret write and the write of the connector document, a ciphertext without a connector stays in the secret storage. No document names its secret ID, and no API reads it (decision 13). After the delete of the DEK of the tenant, core cannot decrypt it (decision 14). The design accepts this risk.

    *(The secrets of a changed connector and of a deleted connector are in decision 46. The items of an invoker for the connector feature are in decision 44.)*

46. **A change of the values of a connector keeps each new secret, then writes the connector document, then deletes each replaced secret. A change of a value by an OpenCelium user who is not the owner must give each kept credential again.** *(Extends decisions 13, 24, 30, 40, 41, 44 and 45. Changes the clause of decision 45 on 1 secret for each value, for a text that the invoker marks as protected after the write only.)*

    *Why:* The secret provider SPI keeps, reads and deletes a secret, and it has no operation that changes one (decision 24). A change writes documents of 2 collections, so 1 update cannot keep all of them or none (decision 45). With the new secrets first and the deletes last, a refused update changes no stored secret, and no connector document names a deleted secret. The tenant admin, and an OpenCelium user with an ACL entry, can change a connector of another owner (decision 41). With a new host name in a public or a protected item, core sends the stored credentials to an address of that OpenCelium user. A list setting already asks for its secret again when the address of that secret changes (decision 30).

    - **The order of the writes of a change.** A change of the values examines its body, the access and the revision number before the first secret write. It keeps each new value of a protected item as 1 new secret (decision 45). Then 1 conditional update writes the connector document with the new secret IDs (decision 40). After that update, core deletes each replaced secret and each removed secret (decision 30). It also deletes the secret of each item that the invoker does not accept now. The secret provider SPI does not change.
    - **A refused update.** When the conditional update keeps nothing, core deletes each new secret of that change. Thus an old revision number or a lower access level changes no stored secret (decisions 40, 41).
    - **The order of the writes of a delete.** A delete reads and deletes the connector document in 1 operation of the tenant-document access, with the access condition (decisions 15, 41). Then core deletes each secret that the deleted document names. Thus no connector document names a deleted secret, also with a change at the same time.
    - **The accepted risk.** When a secret delete is not successful, or core stops between 2 writes, a ciphertext without a connector stays in the secret storage. No document names its secret ID, and no API reads it (decision 13). The change or the delete of the connector stays successful, and core writes a warning to the application log. The design accepts this risk, the same as for a make (decision 45).
    - **The kept credential.** A kept credential is a value of a connector in the secret storage. A stored text of an item that the invoker marks as protected is also a kept credential.
    - **The rule.** The owner of a connector controls its credentials, so a change by the owner gives no kept credential again. A change by another OpenCelium user that changes a value must give each kept credential again. It gives a new value for the kept credential, or it removes the kept credential. A default value that the change takes from the invoker also counts. A change that turns off the TLS certificate check also counts. Without a kept credential, core refuses the change and keeps nothing.
    - **Each other OpenCelium user.** The rule applies to the tenant admin and to each OpenCelium user with an ACL entry (decision 41). No access level gives an exception. Thus a change of a connector by another OpenCelium user gives a kept credential no new address and no connection without the TLS certificate check.
    - **The comparison.** Core compares the texts of the public items before and after the change, exactly. The rule reads only these texts and the item names, so it decrypts no secret (decision 13). Each text or `null` of the body for another item counts as a change, without a comparison.
    - **The order of the checks.** Core examines the rule against the stored connector with the revision number of the request, before the first write. The conditional update keeps the change only at that revision number (decision 40). Thus a change at the same time gives no kept credential a new address.
    - **The place of a value.** A new value follows the access of its item at the time of the change. A value in the secret storage stays in the secret storage, also when the invoker later marks its item as public. A change of the values moves each stored text of a protected item into the secret storage.
    - **A change of the invoker.** A change of the invoker changes no connector document (decision 44). Thus a text of an item that the invoker then marks as protected stays in the document until the next change of the values. The read masks that text (decision 44). This is the 1 exception to the rule of 1 secret for each such value (decision 45).

    *(The accepted addresses of a connector are in decision 50, and the proxy of a connector is in decision 52. The effect of a change of the invoker on the address of a kept credential is also not part of it. The delete of an invoker that a connector uses is in decision 47. A kept value of a connector session is in decision 54. The kept-credential rule for the owner of a connector with the move mark is in decision 60.)*

47. **Core does not delete an invoker that a connector uses. The invoker feature declares the contract for this check, and the connector feature implements it.** *(Extends decisions 36 and 44. Changes the clause of decision 41 on a resource without an access level, for the fact that a connector uses an invoker only.)*

    *Why:* A connector holds only the key of its invoker, and each read uses the items of that invoker (decision 44). After a delete of the invoker, the connector has no items and no operation. The connector feature uses the invoker feature, so the invoker feature cannot use a type of the connector feature (decision 36). A connector of the invoker can belong to an OpenCelium user who is not the sender of the delete. The check and the delete are 2 operations on 2 collections, and core uses no transaction for them.

    - **An invoker that a connector uses.** Core does not delete an invoker that a connector of the current tenant uses. The connectors of each owner count. A delete of a list with 1 such invoker deletes no invoker.
    - **The contract.** The invoker feature declares 1 contract. For a list of invoker keys, the contract gives the keys that a connector of the current tenant uses. It gives no other field of a connector. The connector feature implements it on the tenant-document access (decisions 15, 16). The contract is a published type, and the build limits its name to the connector feature (decision 36). The invoker feature uses no type of the connector feature (decision 44).
    - **The index.** The `connectors` collection has an index on the tenant ID and the invoker key for this check. The index is not unique.
    - **The order of the checks.** Core examines the access to each invoker before this check (decision 41). Thus an unknown invoker key and an access level that is too low get their responses first.
    - **The response.** A refused delete gets the status code 409 and the error code `invoker-in-use`. The field `keys` names each such invoker key (decision 23). The response names no connector and no owner.
    - **The clause of decision 41.** The response shows the sender that a connector uses the invoker, also without an access level on that connector. This is an exception to the rule that such a connector does not exist for the sender (decision 41). Each endpoint of the connectors keeps that rule.
    - **The accepted risk.** A make at the same time as the delete of its invoker can keep a connector without an invoker. The read of that connector shows no value, and its owner can delete it. The design accepts this risk.

    *(The delete of a connector that a workflow uses is not part of this decision. A connector name of the owner in a response with the status code 409 is in decision 48.)*

48. **A connector accepts the 5 access levels of decision 41. Execute permits the use of a connector without a change.** *(Extends decisions 41, 44 and 46. Closes a part of the open decision "ACL detailed design". Changes the clause of decisions 41 and 47 on a connector without an access level, for a connector name in a response with the status code 409 only.)*

    *Why:* A team must use 1 connector in its workflows, but no member of the team must see or change its credentials. The engine also examines an access level when a workflow runs (decision 7). Thus Execute must have 1 meaning for each feature.

    - **The access levels.** View permits a read and the list. Execute permits a use: the connector test and a node of a workflow. Edit permits a change, and Delete permits a delete. Admin permits a read and a change of the ACL entries. An ACL entry for all OpenCelium users of the tenant accepts Delete or a lower access level.
    - **The credentials.** An access level gives no credential. A read shows each kept credential as `****`. Each OpenCelium user who is not the owner must give each kept credential again for a change of a value (decision 46).
    - **The invoker.** An access level on a connector gives no access level on its invoker (decision 44).
    - **The clauses of decisions 41 and 47.** For a change by another OpenCelium user, the connector names of the owner count. Thus a response with the status code 409 can show that the owner has a connector with that connector name, also when the sender cannot read that connector. This is an exception to the rule that such a connector does not exist for the sender. The design accepts this risk.

    *(The access levels of a workflow stay on the [open decisions](#open-decisions) list.)*

49. **Core sends a connector test itself, with the Request Builder and the request client of `execution`. Core keeps the result in the connector document, and that write keeps the revision number.** *(Extends decisions 3, 4, 13, 41, 48 and 50. Changes the clause of decision 40 on a write that changes the resource, for the result of a connector test only. Changes the clause of decisions 41 and 44 on an invoker without an access level, for the invoker of a connector test only.)*

    *Why:* An OpenCelium user must know if a connector reaches its external system before a workflow uses it. A test is 1 short request of 1 OpenCelium user, so a job message and a worker give no benefit. The engine must send the same request as the test, so the test uses the building blocks of the engine. A result is not a change of the connector, so another HTTP client can use its revision number for its next change. An OpenCelium user with Execute can have no access level on the invoker (decision 48), but the test needs the test operation of that invoker.

    - **The place.** Core sends the request of a connector test in each deployment shape, without a transport and without a job message (decision 4).
    - **The 2 building blocks.** The Request Builder of `execution.request` makes the prepared request of 1 operation from the invoker and the values of a connector. The request client of `execution.request` sends 1 prepared request with the limits of the connector. It gives the reason and the status code. The engine uses the same 2 building blocks (decision 3).
    - **The HTTP client.** The request client uses Spring RestClient on the HTTP client of the JDK, with 1 client for each request. It follows no redirect. It changes each failure of the connection into a reason. Another failure gives the status code 500. No log line and no response holds the text of the exception.
    - **The secrets.** The Request Builder compares the address of the request with the accepted addresses first, with the public values only (decision 50). Core decrypts a secret only after this comparison. When a value changes the address of the final URL, the request has no address.
    - **The stored result.** The connector document holds the status, the time, the reason and the status code of the last test. It also holds the revision number of the invoker at the start of that test. It holds no value, no header and no body (decision 13).
    - **The write of the result.** Core writes the result with 1 conditional update on the connector key, the access condition and the revision number at the start of the test (decisions 40, 41). The update keeps the revision number, and the request has no header `If-Match`.
    - **A change during a test.** A change of the connector adds 1 to its revision number, so the update of the result matches nothing. Core then keeps no result of that test, and the response still gives the result.
    - **The reset.** A change of the values, of the time limit, of the TLS certificate check or of the proxy removes the result in its conditional update. When the invoker has a revision number that is not the stored one, the read and the list show `not-tested`. A change of the invoker writes no connector document.
    - **The invoker read of a test.** The published types of the invoker feature have an operation without an access level for the connector test. It gives the test operation, the authentication steps, the items and the revision number of 1 invoker, and no other operation. Only the connector test uses it (decision 44).
    - **The clause of decisions 41 and 44.** A sender with Execute and without an access level on the invoker gets more facts about that invoker. A response to a test shows if the invoker has a test operation, the names of the missing items and the address of a request. The status `not-tested` shows a change of the invoker. This is a third exception to the rule that such an invoker does not exist for the sender (decisions 44, 50). Each endpoint of the invokers keeps that rule.

    *(The limit of the size of a response body at an execution of a workflow stays on the [open decisions](#open-decisions) list. The HTTP client of the request client and the proxy of a request are in decision 52. The authentication steps of a connector test and the 2 more fields of its result are in decision 53.)*

50. **A connector keeps its accepted addresses. The Request Builder gives the address of each request, and a new accepted address is a change of a value.** *(Extends decisions 3, 38, 44 and 46. Changes the clause of decision 44 on the operation with View, for the request URLs of an invoker only. Changes the clause of decisions 41 and 44 on an invoker without an access level, for the accepted addresses in the read of a connector only. Closes a part of the open decision on the relation of the placeholder and OCEL.)*

    *Why:* A change of the invoker changes no connector document (decision 44). An OpenCelium user with Edit on an invoker can change the URL of an operation to a host of that user. The next request of a connector of another owner then sends the kept credentials to that host. Decision 46 examines only a change of the values. When core calculates an address from the URL text and the request uses another URL, the 2 can disagree. Thus 1 building block must make both.

    - **The address.** An address is the scheme, the host and the port of a request URL. Without a port, the default port of the scheme applies. Only `http` and `https` give an address. The host is the host that the HTTP client connects to, so a user part before `@` is not part of the address.
    - **No secret in an address.** A protected or a private item in the scheme, the host or the port gives no address. Thus core calculates each address without a secret, and an address is not a secret.
    - **The place of the rule.** The Request Builder of `execution` replaces the placeholders and gives the address of a request (decision 3). The connector feature and the engine use the same rule. The reader of a placeholder stays in `common.invoker` (decision 38).
    - **The accepted addresses.** The connector document holds the addresses of each operation and each authentication step of its invoker. The make sets them. A change of the values sets them again only when its body has `acceptAddresses` as `true`. A change of the invoker and a change of a public value keep them.
    - **The kept credential.** For an OpenCelium user who is not the owner, a new accepted address is a change of a value (decision 46). Thus that OpenCelium user must give each kept credential again. The owner controls the credentials, so the owner gives no kept credential again.
    - **The clause of decision 44 on the operation with View.** The published types of the invoker feature have a third value. The operation with View gives the items and the request URLs of the invoker, for the addresses of a make and of a change of the values. The operation without an access level does not change.
    - **The clause of decisions 41 and 44 on an invoker without an access level.** The read of a connector shows its accepted addresses, also to a sender without an access level on the invoker. An address holds no secret, and the connector document holds it, so the read does not read the invoker for it. This is a second exception to the rule that such an invoker does not exist for the sender (decision 44). Each endpoint of the invokers keeps that rule.

    *(No decision limits the addresses that an OpenCelium user can accept. That stays on the [open decisions](#open-decisions) list. The address of a request through a proxy is in decision 52. A new accepted address by the owner of a connector with the move mark is in decision 60.)*

51. **Core keeps the tenant settings of a tenant in 1 tenant document of the `tenant_settings` collection. 1 settings service keeps the settings of the 2 owners, and a change gives the settings of 1 owner only.** *(Extends decisions 13, 15, 16, 20, 23, 24, 25, 33, 41 and 43. Changes the clauses of decision 22 on the 1 place and on the rule "installation admin", for the settings API only. Changes the clause of decision 30 on a kept secret, for a secret that must have another field only. Changes the clause of decision 31 on the default of a field, for an optional field only. Closes the open decision on the collection of the tenant settings in the self-host mode.)*

    *Why:* Decision 20 gives the tenant settings a database, but no collection and no access rule. The installation settings are outside the rule for the tenant documents, so their permit also passes a tenant setting in the `settings` collection (decision 25). With 1 settings service, the rules for a kept secret apply in 1 place, and the settings API stays the 1 path (decision 30). The settings of the 2 owners are in 2 documents, so 1 update cannot change all of them or none (decision 24). The method security does not see the setting keys of a body, so it cannot select the rule of 1 owner. The global proxy has a proxy username that an item can omit, and a proxy password that has no use without it.

    - **The owner of a setting.** Each setting definition names the owner of its setting: the installation or a tenant (decision 20). 1 setting registry collects the setting definitions of the 2 owners, and 1 settings service reads and changes their values (decision 24).
    - **The tenant document.** Core keeps the tenant settings of a tenant in 1 tenant document of the `tenant_settings` collection, on the tenant-document access (decisions 15, 16). The document has 1 field for each value that is different from its default. 1 update of the document applies all the changes of a request, or none (decision 24). Its document ID is the tenant ID, so the collection has no index.
    - **The 2 collections.** The `tenant_settings` collection holds only tenant documents, and the `settings` collection holds no tenant setting. In the self-host mode, the 1 database holds the 2 collections. In the cloud mode, the `tenant_settings` collection is in the database of each tenant (decision 20). Only the settings service reads and writes the 2 collections ([6.9](#69-build-checks), rule 4). The repository of the tenant settings is in the rule for the tenant documents, so [6.9](#69-build-checks) gets no new exception (decision 25).
    - **The secrets.** A secret of a tenant setting is a secret of the current tenant, also the secret of a list item (decisions 20, 30). Its secret reference names that tenant as the owner, and the secret storage keeps the ciphertext in the `tenant_secrets` collection (decisions 24, 33).
    - **A change of 1 owner.** A change gives installation settings only, or tenant settings only. A change with settings of the 2 owners gets the status code 400 with the error code `mixed-owners`. Core then changes no setting and keeps no secret.
    - **The access rule.** The rule "installation admin" permits a read and a change of the installation settings (decision 22). The rule "tenant admin" permits a read and a change of the tenant settings of the current tenant. It gives no installation setting (decision 41).
    - **The settings API.** The method security accepts a sender who passes 1 of the 2 rules. Then the settings feature asks the access control for each of the 2 rules. Thus it gets the owners whose settings the sender can read and change. The settings feature refuses a change of a setting of another owner before core reads a setting or keeps a secret. The access-denied handler writes the response (decision 23). The access control knows no setting, so it cannot select the rule of an owner. A read gives the settings of each owner whose rule the sender passes. The settings feature reads no role (decision 22). The OpenAPI document names the 2 rules from the annotation of the endpoint (decision 43).
    - **The read of a feature.** A feature reads a tenant setting only through the settings service (decisions 13, 30). The settings service gives the value of the current tenant, and a read without a current tenant stops (decision 15).
    - **An optional field.** A field of a list item can be optional and without a default. An item without that field has no value for it. The ID field and the secret field are not optional fields. This is the second exception to the rule that an item gives each field without a default (decision 31).
    - **A secret that must have another field.** A setting definition can name 1 field that the secret of an item must have. An item with a secret and without that field is not valid. An item without that field keeps no secret, and core deletes the stored secret of that item. An item without a secret, with that field and without a stored secret has no secret. This is the 1 exception to the kept secret of decision 30.

    *(The first tenant setting, `proxy.servers`, and the proxy levels are in decision 52. An optional field with a list of sub-items is in decision 58. Who changes an installation setting in the cloud mode stays on the [open decisions](#open-decisions) list. The OpenCelium user who passes the rule "tenant admin" in the cloud mode also stays on that list. The change notifications of the settings service also stay on that list.)*

52. **A tenant has 1 global proxy, and each connector uses it, its own proxy or no proxy. The request client selects the proxy for the host of each request, and it uses Apache HttpClient.** *(Extends decisions 3, 13, 30, 33, 45, 46, 49, 50 and 51. Changes the clause of decision 49 on the HTTP client. Changes the clause of decision 50 on the address, for a request through a proxy only.)*

    *Why:* Many company networks permit a connection to the internet only through an HTTP proxy, but core reaches some external systems directly. An OCEL expression of a workflow node gives the host of a request only in the engine, so core cannot select the proxy. The HTTP client of the JDK refuses the basic authentication of HTTP in a tunnel by default. The system property that permits it applies to each HTTP client of the JVM, also in an installation without a proxy. Apache HttpClient applies the proxy authentication to 1 client only. The tenant admin changes the global proxy without a kept credential, so the owner of a connector can select no proxy or an own proxy.

    - **The 2 proxy levels.** A proxy is an HTTP proxy. The global proxy is the proxy of a tenant, and the connector proxy is the proxy of 1 connector. The 2 proxy levels have the same proxy fields: the proxy URL, the proxy username and the proxy password.
    - **The global proxy.** The tenant setting `proxy.servers` holds the global proxy, as a list setting with at most 1 item (decisions 30, 51). The item also holds the no-proxy hosts. The proxy URL is the address of the proxy password, so a change with a new proxy URL must give the proxy password again (decision 30). The rule of its feature examines the form of the item and sends no request (decision 32). Core reads the setting at each use and keeps no copy, so a change applies to the next request.
    - **The connector proxy.** The connector document holds the connector proxy: `inherit`, `own` or `none`. A new connector has `inherit`. With `own`, the document holds the proxy URL, the proxy username and the secret ID of the proxy password. The proxy password is 1 secret of the tenant (decision 33). Its writes and its delete follow the order of decisions 45 and 46.
    - **The effective proxy.** The connector proxy applies before the global proxy. With `none`, a request goes without a proxy, and with `own` it goes through the proxy of the connector. With `inherit`, it goes through the global proxy. Without a global proxy, or for a no-proxy host, it goes without a proxy.
    - **The place of the selection.** Core gives the request client of `execution.request` the proxy of the connector and the no-proxy hosts. The request client selects the proxy for the host of each request. Thus the connector test and the engine use 1 rule (decision 3). The form of a proxy URL and of a no-proxy host has 1 reader in `execution.request`, and core uses it.
    - **The HTTP client.** The request client uses Spring RestClient on Apache HttpClient, with 1 client for each request. The limits of the request client do not change (decision 49). It gives the proxy username and the proxy password to the proxy only, with the basic authentication of HTTP. For an `https` request, the proxy opens a tunnel, and the TLS connection goes to the host of the request. A failure of the proxy gives its own reason (decision 49).
    - **The proxy password.** Core reads the proxy password at the moment of use, after the comparison with the accepted addresses (decisions 13, 49). The request client zeroes its bytes after use. No response and no log line shows it. The connection to the proxy has no TLS.
    - **The address of a request.** With a proxy, the HTTP client connects to the proxy. The address of a request stays the scheme, the host and the port of its request URL. The accepted addresses do not apply to the proxy URL (decision 50).
    - **The kept credentials.** The proxy password is not a kept credential. A change that sends the requests of a connector through another proxy is a change of a value (decision 46). Thus an OpenCelium user who is not the owner of the connector must give each kept credential again.
    - **The accepted risk.** The tenant admin changes the global proxy without a kept credential. Thus the tenant admin selects the proxy of each connector with `inherit`. That proxy can read the kept credentials of an `http` request, and of a request without the TLS certificate check. The owner of a connector who does not accept this sets `none` or an own proxy. The design accepts this risk.

    *(The proxy of a workflow node and of a raw request node is not part of this decision. The proxy of a request of a worker is also not part of it. The connection to a proxy without TLS stays on the [open decisions](#open-decisions) list, with the encryption of a connection that carries a secret. A limit for the proxy URL stays on that list, with the addresses that a request of a connector can reach.)*

53. **1 building block of `execution` sends the authentication steps of a request. It asks 1 contract for the kept values, and core implements that contract.** *(Extends decisions 3, 9, 13, 37, 38, 49, 50 and 52. Changes the clause of decision 49 on the stored result. Changes the clause of decisions 41, 44 and 49 on an invoker without an access level, for the messages and the list `steps` of a connector test only. Closes a part of the open decision on the relation of the placeholder and OCEL.)*

    *Why:* Many external systems give a token only in the response to a first request (decision 38). The connector test and the engine must send the same authentication steps, so their rules are in `execution` (decision 3). A worker has no database, so the building block cannot read a kept value itself (decision 9). A contract gives it the kept values, and it knows no MongoDB and no secret storage. A value of an authentication step comes from an external system, so the address of each request must stay the examined address. An OpenCelium user must also see which authentication step fails, and a reason alone does not name it.

    - **The place.** 1 building block of `execution.authentication` sends the authentication steps of 1 request. The connector test and the engine use it (decision 3).
    - **The steps of 1 request.** The block sends only the authentication steps whose step items the request uses, also through a computed item. The step references give the order (decision 38).
    - **The values.** The request client gives the text that the path of each step reference finds in the response of its step (decision 37). The Request Builder replaces the placeholder of a step item with that text, and it makes the value of each computed item. No body leaves the request client.
    - **The addresses.** Before the first request, the Request Builder compares the address of each request with the accepted addresses, with the public values only (decision 50). When 1 address is not an accepted address, the block sends no request. Before each request, the Request Builder also examines the address of the final URL (decision 49).
    - **The secrets.** The block asks for a kept value only after the first comparison. Core decrypts a secret only then (decisions 13, 49).
    - **The limits.** Each authentication step has the limits and the proxy of its connector (decisions 49, 52).
    - **The contract.** The package `common.connector` holds the contract of the kept values, with 2 operations. The first operation gives the valid kept values of 1 connector. For a missing kept value, it sends the authentication steps through the block and keeps the new values. The second operation ends the connector session.
    - **The implementation.** The connector feature of core implements the contract (decision 54). The block gets the implementation with each call, so a worker starts without one.
    - **1 core instance.** In 1 core instance, 2 requests of a connector do not send the same authentication step at the same time. The second request waits and uses the new kept value. 2 core instances can each send the authentication steps.
    - **The status code 401.** A request with a kept value can get the status code 401. Then the block ends the connector session, sends the authentication steps again, and sends the request again 1 time.
    - **The worker.** A worker gets no kept value through this decision, and it keeps none (decision 9).
    - **The messages.** The block gives the reason, the status code and the time of each request, in their order. Each reason of a connector test has 1 fixed message in the code of the connector feature. The stored result holds the message and the step ID of the failed authentication step. It holds no value, no header and no body (decisions 13, 49).
    - **The clause of decisions 41, 44 and 49.** A message and the list `steps` name the requests, the items and the paths of the invoker. A sender without an access level on the invoker also gets these facts, in the test response and in the read. This is a fourth exception to the rule that such an invoker does not exist for the sender. Each endpoint of the invokers keeps that rule.

    *(The stored form of the connector session is in decision 54. The way a worker gets a kept value stays on the open decisions list. The addresses that a request of a connector can reach also stay on that list.)*

54. **Core keeps the connector session in the connector document, and each kept value is 1 secret of the tenant. A write of the connector session keeps the revision number.** *(Extends decisions 13, 24, 25, 33, 38, 41, 44, 45, 48, 49 and 53. Changes the clause of decision 40 on a write that changes the resource, for the connector session only. Changes the clause of decision 46 on the kept credential, for a kept value only. Closes a part of the open decision on the place of the value of a step item, for a request of core only.)*

    *Why:* A kept value is a token of an external system, so it is a secret (decision 13). The changes that remove the result of a test must also end the connector session. The same conditional update removes a field of the connector document, and a second collection needs a second write without a transaction. Each kept value has its own lifetime, and a later request replaces 1 kept value and keeps the others (decision 45). A connector session is not a change of the connector, so another HTTP client can use the revision number for its next change (decision 49). Each change that gives a credential a new address removes the connector session, so a kept value needs no kept-credential rule.

    - **The connector session.** The connector session holds the kept values of 1 connector. Each OpenCelium user with Execute on the connector uses the same connector session (decision 48).
    - **The stored form.** The connector document holds the connector session in the field `session`. For each kept value, the field holds the item name, the secret ID and the end of the lifetime. It also holds the revision number of the invoker at the write. It holds no plaintext (decisions 13, 25).
    - **1 secret for each kept value.** Each kept value is 1 secret of the tenant (decisions 33, 45). Core keeps no value of a computed item, and no value of a step item without `lifetime`.
    - **The plaintext.** Core reads a kept value through the secret provider SPI at the moment of a request. It zeroes the bytes after use and keeps no copy (decisions 13, 24).
    - **The order of the writes.** Core keeps each new kept value as 1 new secret. Then 1 conditional update writes the field `session`, on the connector key, the access condition and the revision number at the start of the test (decisions 40, 41). The update also matches only the connector session that core read just before the write. After that update, core deletes each replaced secret (decision 46). When the update matches nothing, core deletes each new secret.
    - **The revision number.** A write of the connector session is not a change of the connector. It keeps the revision number, and its request has no header `If-Match` (decision 49). Thus the field `session` of a read can change without a new `ETag`.
    - **The end of a connector session.** Each change that removes the result of a test also removes the connector session, in the same conditional update (decision 49). That update gives the document before the change, and core then deletes the secrets of its connector session. A delete of the connector also deletes them (decision 46). A kept value also ends at the end of its lifetime.
    - **A change of the invoker.** A change of the invoker writes no connector document (decision 44). A connector session with another revision number of the invoker counts as no connector session. No request uses its kept values. The next write of the connector session, a change that removes the test result, or a delete removes it.
    - **The read.** The read of a connector shows the status of the connector session and the first end of a lifetime. It shows no kept value and no secret ID (decision 13).
    - **Not a kept credential.** A kept value is not a kept credential. Thus a change by another OpenCelium user gives no kept value again (decision 46). Each change of a value removes the connector session, so a kept value gets no new address.
    - **A test without a result.** When a test keeps no result, it keeps no value. When a step value moves the address of a later request, core writes no connector session. Then the test request can have no address or fail. In that case, core removes the connector session that this test wrote, when it is still stored.
    - **2 core instances.** 2 core instances can each send the authentication steps of 1 connector at the same time. When another write changed the connector session after the read, the second write matches nothing, and core deletes its new secrets.
    - **The accepted risk.** When core stops between 2 writes, a ciphertext without a connector stays in the secret storage. No document names its secret ID, and no API reads it (decision 13). The design accepts this risk, the same as for a make (decision 45).

    *(The building block that sends the authentication steps and the contract of the kept values are in decision 53. The way a worker gets a kept value stays on the open decisions list. The connector session after a change of the global proxy is not part of this decision.)*

55. **Core has 2 fixed roles, `ADMIN` and `MEMBER`. The rule "member" permits the make of a resource, and a role gives no access level.** *(Extends decisions 10, 18, 22 and 41. Changes the clause of decision 7 on the defaults that a role gives. Closes a part of the open decision "ACL detailed design".)*

    *Why:* With only the role `ADMIN`, each OpenCelium user with a session JWT can make a resource, or only an admin can (decision 22). An admin must be able to let a person log in and use shared resources without that permission. 2 fixed roles give this with no role editor and no table that an admin must keep correct. The session JWT already holds the roles, so a rule for a role reads no database (decision 18). An LDAP login or an OIDC login makes an OpenCelium user without an admin. Such an OpenCelium user must get a role by default (decision 10).

    - **The 2 roles.** Core has the roles `ADMIN` and `MEMBER`, as a fixed list. An OpenCelium user has 0, 1 or 2 roles. No API adds a role or changes the permissions of a role.
    - **The rule "member".** The rule "member" is a third permission rule of the access control for a role (decisions 22, 41). An OpenCelium user with `ADMIN` or `MEMBER` passes it, in the 2 deployment modes. The rule permits the make of an invoker, of a connector and of a workflow.
    - **The role `ADMIN`.** In the self-host mode, `ADMIN` passes the rules "installation admin" and "tenant admin" (decisions 22, 41). The management of the OpenCelium users of a tenant needs the rule "tenant admin".
    - **An OpenCelium user without a role.** An OpenCelium user without a role logs in and changes its own account. It uses the resources that it owns and the resources that an ACL entry gives to it. It makes no resource.
    - **A role and an access level.** A role is not an access level, and `MEMBER` gives no access level on a resource. Only the rule "tenant admin" gives an access level from a role (decision 41). The 3 permission rules for a role are the RBAC layer of decision 7. Core keeps no other table of components and actions.
    - **The default role.** An OpenCelium user that an admin makes gets `MEMBER` by default. An OpenCelium user that an LDAP login or an OIDC login makes gets `MEMBER` (decision 10). A later login does not change the roles. A change of the roles applies at the next refresh (decision 18).
    - **The place.** The access control of `core.authz` holds the 2 roles and the rule "member" (decision 22). The access-control model of `common.acl` holds no role (decision 41).
    - **The cloud mode.** In the cloud mode, the Service Portal makes the OpenCelium users and gives their roles (decision 10). Core has no management of the OpenCelium users there, because no OpenCelium user passes the rule "tenant admin" (decision 41).

    *(The end of the sessions of an OpenCelium user and the stored sender are in decision 56. The response that shows a generated password is in decision 57. The roles that a login with role mapping gives, and the roles of a mapped OpenCelium user, are in decision 59. A role that an admin defines and a third role are not part of this decision. The access levels of a workflow and an ACL entry for a group stay on the [open decisions](#open-decisions) list. The roles that the Service Portal gives in the cloud mode also stay on that list. The rule "member" for a deleted sender is in decision 60.)*

56. **A lock and a new password end the sessions of an OpenCelium user. A permission rule with the stored sender reads the sender from the database.** *(Extends decisions 10, 15, 16, 36, 41, 42 and 47. Changes the clause of decision 18 on the claims, for a request with the stored sender only. Changes the clause of decision 22 on the authorities, for a permission rule with the stored sender only. Changes the clause of decision 23 on the refused permission, for a deleted sender only.)*

    *Why:* Core accepts a session JWT without a database read, so a lock or a new password does not stop a session before its next refresh (decision 18). A refresh already stops for a locked OpenCelium user, but a session with an old password continues to its end. The session record is the 1 state of a session, so a delete of the session records adds no second rule to the refresh. The user feature cannot use the authentication, which uses it, so the lower side declares the contract (decision 36). The management of the OpenCelium users gives roles and passwords, so a locked admin must not use it until a session JWT expires. A read of the sender in the access control keeps each permission rule in 1 place and adds no database read to another request (decision 22).

    - **The end of the sessions.** A lock ends each session of the locked OpenCelium user. A password reset by an admin ends each session of that OpenCelium user. A change of the own password ends each other session and keeps the session of the request.
    - **The session records.** Core ends a session with a delete of its session record, through the tenant-document access (decisions 15, 18). The `sessions` collection has an index on the tenant ID and the user ID for this delete. Core accepts a session JWT of an ended session until it expires, the same as after a logout (decision 18).
    - **The contract of the end of the sessions.** The user feature declares 1 contract for the end of the sessions of 1 OpenCelium user. The session service of the authentication implements it. Thus the user feature uses no type of the authentication (decisions 36, 47).
    - **The order of the writes.** Core writes the user document first, then it ends the sessions. After the first write, the old password starts no session. Core uses no transaction for the 2 writes.
    - **The stored sender.** The stored sender is the lock state and the roles of the sender of a request, in the user document of the current tenant. The access control declares 1 contract for it, and the user feature implements it (decision 36).
    - **The rule with the stored sender.** A permission rule of the access control can name the stored sender. In the self-host mode, the access control then reads the stored sender for each request of that rule. It uses the stored roles and the roles of the session JWT: a removed role applies at once, and an added role applies at the next refresh. In the cloud mode, no OpenCelium user passes the rule "tenant admin", so the access control reads no stored sender (decision 41). The first such rule is the rule "tenant admin" with the stored sender, for the management of the OpenCelium users.
    - **The responses.** A deleted sender gets the status code 401, the header `WWW-Authenticate` and no body (decision 19), also with a session JWT without the role. A locked sender and a sender without the role get the response `access-denied` (decision 23).
    - **The clause of decision 18.** For a request of such a rule, a lock and a removed role apply before the next refresh. Each other request accepts the session JWT and its roles until the session JWT expires. The security filter chains do not change, and they read no user document (decision 10).
    - **The accepted risks.** When the delete of the session records is not successful, the user document keeps its change. A refresh still stops for a locked OpenCelium user (decision 18). After a new password, core writes a warning to the application log, and a second change ends the sessions. A locked admin with a valid session JWT passes each rule without the stored sender, for example the 2 rules of the settings API (decision 51). The design accepts these risks.

    *(The roles are in decision 55. The stored sender for the delete of an OpenCelium user, and for a request that keeps data for the sender, is in decision 60. The database of the indexes of a tenant collection in the cloud mode stays on the [open decisions](#open-decisions) list.)*

57. **The response to the make of an OpenCelium user and to a password reset shows the generated password 1 time. Core keeps only the password hash.** *(Extends decisions 21 and 34. Changes the clause of decision 13 that no API reads a credential back, for a generated password only.)*

    *Why:* An admin makes a local OpenCelium user and resets a password, and core sends no email. Thus the admin must get the new password and give it to the person. Core keeps only the password hash, so a second endpoint cannot give the password later without a stored password (decision 13). No API returns a secret value, and a response shows a masked value (decision 13). Thus this response is a second exception, after the 2 responses of TOTP (decision 34). An HTTP client or a proxy can keep a copy of a response, so the response has the header `Cache-Control: no-store`.

    - **The 2 responses.** The response to the make of a local OpenCelium user shows the generated password 1 time. The response to a password reset by an admin also shows it 1 time. No other response and no log line shows a password.
    - **The form.** The generated password is 1 field of the body of the response. The response has the header `Cache-Control: no-store`.
    - **No stored password.** Core keeps only the password hash (decision 21). Core does not give a generated password a second time. For a lost generated password, an admin resets the password again.
    - **A random value.** A generated password is a random value and not key material, so it is outside the cryptography rule (decision 21). Its length and its characters are fixed values of the code (decision 13).
    - **The clause of decision 13.** This is the second exception to the rule that no API returns a secret value. The 2 responses of TOTP are the first exception (decision 34).
    - **The accepted risk.** The admin knows the generated password until the OpenCelium user changes it. Core does not force that change. The design accepts this risk.

    *(An email with a link to set a password and a forced change of a generated password are not part of this decision. The first admin of a self-host installation gets the fixed admin password of decision 27.)*

58. **A field of an item of a list setting can hold a list of sub-items. Each sub-item has text fields with fixed names.** *(Extends decisions 24 and 32. Changes the clauses of decisions 30, 31 and 51 on the value that a field of an item holds, for a list of sub-items only.)*

    *Why:* The role map of an LDAP configuration or of an OIDC provider holds many groups, each with 1 role. Decisions 30, 31 and 51 give a field of an item 1 value, 1 secret or a list of texts. An LDAP group is a DN with `=` and `,`, so a text "group=role" needs an escape rule that each admin must know. In a JSON object with the groups as field names, 2 DNs of 1 group can differ in their letters and give 2 fields. A group can also contain `.` or start with `$`, and MongoDB limits the use of such a field name. A list of sub-items is a form of field, so the settings package still knows no feature (decision 24).

    - **The list of sub-items.** A field of an item of a list setting can hold a list of sub-items. A sub-item has text fields only, and the setting definition gives the name of each text field. Thus no text of a sub-item is a field name in the settings document.
    - **The number of sub-items.** The setting definition gives the smallest and the largest number of sub-items of the list.
    - **An optional field.** The field can be an optional field (decision 51). An item without that field has no list.
    - **A sub-item.** A sub-item has no ID, no secret, no default and no list. The ID field and the secret field of an item are not lists of sub-items (decision 31). A change gives the full list of sub-items of each item (decision 30).
    - **The 2 checks.** The settings service examines the form of the list before it applies the rule of the feature (decision 32). The rule of the feature examines the values of the sub-items (decision 30). The settings package knows no feature (decision 24).
    - **The first field.** The first field with a list of sub-items is the role map of `ldap.directories` and of `oidc.providers` (decision 59).

    *(The role map and the role mapping are in decision 59.)*

59. **With role mapping, the login strategy calculates the roles of a login from the groups, and the user feature writes them. An admin cannot change the roles of a mapped OpenCelium user, and the user feature declares the contract for this check.** *(Extends decisions 10, 18, 19, 27, 29, 30, 31, 36, 51, 56 and 58. Changes the clauses of decision 55 on the default role and on a later login, for a login with role mapping only.)*

    *Why:* A company often keeps the permissions of its staff in the groups of its LDAP directory or of its IdP. Decision 55 gives `MEMBER` to a new external OpenCelium user, and then only an admin changes the roles. When the login strategy calculates the roles, the user feature holds no group and reads no setting of the authentication. The write of the roles and the last admin rule need the user document, which only the user feature changes. A mark in the user document stays after the removal of the role mapping, and then it stops a change that core must permit. The user feature cannot use the authentication, so it declares the contract, and the login strategies implement it (decision 36).

    - **Role mapping.** An LDAP configuration or an OIDC provider has role mapping when it has a role map and a source of the groups. The source is the group search of an LDAP configuration or the group claim of an OIDC provider. These fields are optional fields of the items of `ldap.directories` and `oidc.providers` (decisions 30, 31, 51).
    - **The role map.** The role map is a list of sub-items, and each sub-item names 1 group and 1 role (decision 58). The rule of the feature accepts only a role of the fixed list (decision 55).
    - **The login strategy.** The LDAP login strategy gets the groups of a person from the group search. The OIDC login strategy gets them from the group claim of the examined ID token (decision 29). The login strategy calculates the roles from the groups and the role map, and it gives only the roles to the user feature.
    - **No group past the login strategy.** No group of a person goes past the login strategy. The principal and the session JWT hold the roles and no group (decisions 10, 18). For role mapping, core keeps no group of a person, and no response and no log line shows one.
    - **The user feature.** The user feature writes the roles of a login for an external OpenCelium user only. An OpenCelium user with a password keeps its roles, so role mapping does not change the first admin (decision 27). The user feature writes the roles before the session starts, so the session of the login has them (decision 18). It also writes the log line of a changed role, with the user ID.
    - **The last admin rule.** Each tenant keeps 1 unlocked OpenCelium user with `ADMIN`. When a login with role mapping removes `ADMIN` from the last such OpenCelium user, that OpenCelium user keeps `ADMIN`. The user feature then writes a warning with the user ID to the application log.
    - **The clauses of decision 55.** With role mapping, a new external OpenCelium user gets the roles of its mapped groups. Each later login sets the roles again and removes each other role. A person without a mapped group gets only `MEMBER`. For a login without role mapping, the 2 clauses of decision 55 do not change.
    - **The contract of role mapping.** The user feature declares 1 contract: it tells if a link of an OpenCelium user has role mapping. The LDAP login and the OIDC login implement it from their settings, each for the links of its kind. Thus the user feature uses no type and no setting of the authentication (decisions 36, 56). Without an implementation, no link has role mapping. Core keeps no mark of role mapping in the user document. Thus, after an installation admin removes the role mapping, an admin can change the roles at once.
    - **The refused change.** The management of the OpenCelium users asks the contract at each change of the roles by an admin. For a mapped OpenCelium user, it refuses the change with the status code 409 and the error code `mapped-roles` (decision 19). A change of the email or of the lock state stays possible.
    - **The cloud mode.** The cloud mode has no LDAP login strategy and no OIDC login strategy, so it has no role mapping (decision 10). The Service Portal gives the roles there (decision 55).
    - **The accepted risks.** A person who controls the LDAP server or the IdP gives the groups, and thus can give `ADMIN`. With the plain-LDAP option, a person who acts as the LDAP server can do the same. When the bind DN cannot read the groups, or the IdP sends no group claim, a login gets 0 groups. Each such login gives only `MEMBER` and a warning in the application log, and the last admin rule keeps 1 admin. Another session of the OpenCelium user keeps the roles of its session JWT until its next refresh (decision 18). Only a rule with the stored sender applies a removed role at once (decision 56). The design accepts these risks.

    *(The form of the role map in a setting is in decision 58. An ACL entry for a group stays on the [open decisions](#open-decisions) list. The roles that the Service Portal gives in the cloud mode also stay on that list. The encryption of a connection to an LDAP server also stays on that list. The removal of the roles after the removal of a role mapping, and a request to the LDAP directory or to the IdP at a refresh, are not part of this decision.)*

60. **The delete of an OpenCelium user moves its resources to a new owner through 1 contract of the user feature. The first write of a delete puts a delete mark on the user document.** *(Extends decisions 10, 15, 16, 18, 27, 34, 36, 42, 47, 48, 49, 52, 54, 55 and 59. Changes the clause of decision 22 on the 1 place, for the second read of the sender of a delete only. Changes the clause of decision 40 on a write that changes the resource, for the move to a new owner only. Changes the clause of decision 41 on the writes, for the move to a new owner only. Changes the clause of decisions 46 and 50 on the owner, for a connector with the move mark only. Changes the clauses of decision 56 on the rule with the stored sender and on the responses, for the rule "member" and the rule of the icon of an OpenCelium user only.)*

    *Why:* A resource with an ACL must have an owner, and only the feature of that resource writes the owner (decisions 16, 41). The features with resources use the user feature, so the user feature declares the contract of the move (decision 36). 2 admins can delete or lock each other at the same time, and then the tenant has no unlocked admin. A write before a second read of the sender lets at most 1 of the 2 requests continue, without a transaction. Without the move mark, the new owner of a moved connector can send its kept credentials to a new address (decision 46). Core accepts a session JWT without a database read (decision 18), so a deleted OpenCelium user can make a resource after the move.

    - **The delete.** The delete of an OpenCelium user is a part of the management of the OpenCelium users. Thus it needs the rule "tenant admin" with the stored sender (decision 56). Each delete has 1 new owner, an OpenCelium user of the current tenant (decision 15). Core refuses a delete of the sender. In the cloud mode, no OpenCelium user passes that rule, so core deletes no OpenCelium user there (decision 41).
    - **The delete mark.** The first write of a delete puts a delete mark on the user document, with 1 conditional update. The delete mark names the sender of that delete. For the stored sender, a user document with the delete mark counts as a deleted OpenCelium user. The same applies to the TOTP setup, to the set of an icon and to the new owner of a delete. For each login, each refresh and the last admin rule, it counts as a locked OpenCelium user (decisions 18, 59).
    - **The second read of the sender.** After that write, the delete asks the access control for the rule "tenant admin" with the stored sender a second time. When the access control refuses the sender, the delete removes its own delete mark, and the response is that of decision 56. Thus, of 2 admins who delete or lock each other at the same time, the request of at most 1 continues. In a rare case, the 2 requests stop, and an admin sends the request again. The user feature reads no role (decision 22).
    - **The order of the writes.** After the second read, core ends the sessions of the OpenCelium user through the contract of decision 56. Core removes the TOTP data from the user document before it deletes the secrets of that data (decision 34). The user feature deletes the icon of the OpenCelium user (decision 42), and each feature with resources moves them. Core deletes the user document last. Core uses no transaction for these writes.
    - **A delete that stops.** Each write of a delete can occur again. A delete that stops before its end leaves the user document with the delete mark, and a second delete completes it. Until then, that OpenCelium user counts as locked. Thus its password alone starts no session after the removal of the TOTP data. When a secret delete is not successful, the delete continues, and core writes a warning to the application log (decision 46).
    - **The contract of the move.** The user feature declares 1 contract for the resources of 1 OpenCelium user, and the contract is a published type (decision 36). The feature of each resource with an owner implements it on its own collection, on the tenant-document access (decisions 15, 16). The delete calls each implementation. The contract gives no field of a resource to the user feature. Thus the user feature uses no type of a feature with resources (decisions 47, 56).
    - **An implementation.** An implementation moves each resource of the OpenCelium user to the new owner. It removes the ACL entry for the new owner from each moved resource, because the owner has Admin (decision 41). It also removes each ACL entry for the OpenCelium user from each resource of the tenant. A second call completes a call that stopped. The invoker feature and the connector feature have the first 2 implementations. The workflow feature implements the contract when a workflow has an owner (decision 41).
    - **The access of the move.** Only the delete of an OpenCelium user changes the owner of a resource, and no access level permits it. The sender of a delete passes the rule "tenant admin", which gives Admin on each resource of the current tenant (decision 41). Thus a write of the move has the tenant limit of the tenant-document access and no access condition (decision 15).
    - **The name and the revision number.** A unique index keeps each name unique for its owner. When the new owner has the name of a moved resource, the move gives that resource a new name. The move changes the owner and the ACL entries, and not the content, so it keeps the revision number (decisions 40, 41). A new name is a change of the content, and it adds 1 to the revision number.
    - **A moved connector.** The move puts a move mark on the document of each moved connector. With the move mark, the kept-credential rule applies to the owner as to each other OpenCelium user (decisions 46, 50, 52). A change of the values that gives each kept credential again removes the move mark. A connector without the move mark keeps the clause of decisions 46 and 50. The move is not a change of the values, so it keeps the test result and the connector session (decisions 49, 54). The move gives the new owner no access level on the invoker of a moved connector (decision 48).
    - **The deleted sender.** In the self-host mode, the rule "member" reads the stored sender through the contract of decision 56. The rule of the icon of an OpenCelium user does the same for the set of an icon (decision 42). A deleted sender gets the status code 401, the header `WWW-Authenticate` and no body (decision 56). Thus a deleted OpenCelium user with a valid session JWT makes no resource and sets no icon.
    - **The clauses of decision 56.** The 2 rules read the stored sender only to find a deleted sender. For the rule "member", the roles of the session JWT apply. The stored lock state and the stored roles do not apply to the 2 rules. Thus a lock and a removed role apply to these requests at the next refresh (decision 18). In the cloud mode, core deletes no OpenCelium user, so the 2 rules read no stored sender.
    - **A later login.** The delete removes the LDAP link and the OIDC links with the user document. Thus a later LDAP login or OIDC login of that account makes a new OpenCelium user without resources (decision 10). That OpenCelium user gets the roles of decision 55, or of decision 59 with role mapping.
    - **The accepted risks.** Each other request accepts the session JWT of a deleted OpenCelium user until it expires (decision 18). Thus a deleted tenant admin can change each resource of the tenant during that time. When core stops after 2 admins put a delete mark on each other, the 2 delete marks stay. Without a third admin, no admin passes the rule or logs in, and the start makes no default admin (decision 27). An operator then removes a delete mark in the database. The design accepts these risks.
    - **Requests at the same time.** A make by the deleted OpenCelium user at the same time as the move can keep a resource with a deleted owner. A delete of the new owner at that time can do the same. The tenant admin has Admin on such a resource (decision 41). A set of the icon just before the delete mark can keep an icon of a deleted OpenCelium user. 2 deletes of 1 OpenCelium user with 2 new owners can give its resources to the 2 new owners. Each delete that continues after the second read puts its own delete mark again. But when 1 admin sends 2 deletes of 1 OpenCelium user and loses the rule between them, the refused delete can remove the delete mark of the other delete. The design accepts these risks.

    *(The contract of the end of the sessions and the stored sender are in decision 56. The kept-credential rule is in decision 46, and the last admin rule is in decision 59. The delete of an OpenCelium user in the cloud mode and the move of 1 resource by its owner are not part of this decision. The return of a deleted OpenCelium user is also not part of it. The OpenCelium user who passes the rule "tenant admin" in the cloud mode stays on the [open decisions](#open-decisions) list. The access levels of a workflow also stay on that list.)*

### Open decisions

These decisions are open on purpose. The first feature that needs one closes it:

- **Where the transport implementations go.** `local` goes to `execution`. `amqp` goes to `execution` or to its own package, but not to `core`. If it is in `core`, the workers cannot use it.
- **ACL detailed design:** the access levels of a workflow and an ACL entry for a group. The ACL of a data-store entry, secret encryption, and masked logs are also open. No decision says which OpenCelium user passes the rule "tenant admin" in the cloud mode (decision 41). No decision says which roles the Service Portal gives to an OpenCelium user of the cloud mode (decision 55).
- **Job message contract:** the codec interface. JSON first. Protobuf is a possible transport codec, but not the domain model.
- **Payload encryption and key distribution:** the worker-side key material for encrypted job payloads (preferred option: a separate transport key, see decision 14).
- **Idempotent job consumption** under at-least-once delivery.
- **Credential safety of the raw request node:** refer to the secret storage through OCEL instead of plaintext tokens in headers. A raw node has no connector, so it has no connector ACL to use.
- **Default parallelism for each LOOP.**
- **Database-user model for tenants:** one scoped user for each tenant, or one core login for each cluster. The decision changes the pool sizes and the catalog schema (decision 11).
- **The error response that no feature writes.** Examples: a request to an unknown path, and an error that no feature handles (decision 19). The OpenAPI document does not show such a response (decision 43).
- **The change notifications of the settings service:** how a component gets a changed setting, and how a change reaches another core instance (decision 24).
- **Who changes an installation setting in the cloud mode.** No OpenCelium user passes the rule "installation admin" in the cloud mode (decision 22), so the operator of a cloud installation must have another path.
- **The database of the indexes of a tenant collection in the cloud mode.** At the start, core makes the indexes of a tenant collection, for example `sessions` and `invokers`, in the database that the yml file names. In the cloud mode the tenant documents are in the database of each tenant (decision 11).
- **The login record of a Service Portal login.** A login record is a tenant document (decision 29). A Service Portal login has no tenant before the Service Portal answers, so its login record must have another place.
- **The encryption of a connection that carries a secret.** Core sends a secret to another system, for example the bind password to an LDAP server and the broker password to the broker. No decision says if core permits such a connection without TLS (decision 13). Core also sends the proxy password to a proxy without TLS (decision 52).
- **The addresses that a request of a connector can reach.** Core sends the test request and the authentication steps of a connector to addresses that an OpenCelium user gives. The response to a connector test gives the status code and the time of each request. No decision limits these addresses, for example an address of the network of core in the cloud mode. With a proxy, core connects only to the proxy, so a limit must also examine the proxy URL (decision 52).
- **The relation of the placeholder of an invoker and OCEL.** An invoker file names an item of its config with the placeholder `{name}`. It names a value in the response of an authentication step with the step reference `{#stepId.path}` (decision 38). The Request Builder evaluates OCEL expressions ([3.3](#33-level-2-execution), decision 8). The Request Builder replaces a placeholder with the value of its item (decision 50). The building block of the authentication steps gets the value of a step reference, and the Request Builder puts it into a request (decision 53). No decision says if these 2 forms are OCEL expressions. Until a decision, an invoker file has only these 2 forms, and an item name does not start with `#`.
- **The place of the value of a step item.** For a request of core, the connector session keeps the value of a step item with a `lifetime` (decisions 53, 54). A worker has no state (decision 9). No decision says how a worker gets a kept value, or which building block keeps a value that a worker gets from an authentication step.
- **The size limit of a response body at an execution.** A connector test reads 10 MB or less of a response body, a fixed value (decision 49). No decision gives the limit for a request of an execution. No decision says if that limit is a fixed value, a value of the workflow or a runtime setting (decision 13).
- **The limit of paging.** The engine sends the page requests of 1 operation until the last page (decision 39). The 1 response holds the array elements of all pages. No decision limits the number of pages or the size of the result. No decision says if a limit is a value of the workflow, a runtime setting or a fixed value (decision 13). No decision says if a tenant can remove a limit on a worker that executes the workflows of many tenants.

## 8. Glossary

| Term | Meaning |
|---|---|
| **Invoker** | The description of an external API: the operations that the API offers. It is the node-type descriptor. |
| **Connector** | An invoker that is connected to one installation of that API: an endpoint and credentials. Users configure connectors. |
| **Workflow** | The executable graph of nodes with the IF and LOOP operators. It replaces the OC 5.x term *Connection*. The old integration of 2 connectors is one special case of a workflow. |
| **Node** | One step in a workflow. See [6.1 Domain model](#61-domain-model). |
| **Edge** | A line between 2 nodes in the graph. An edge is not a *Connection* in the legacy sense. |
| **Deployment shape** | **Monolith**: `oc-app.jar` alone, with the `local` transport. **Distributed**: `oc-app.jar` and N × `oc-worker.jar`, with a broker. Core finds the shape at runtime (decision 4). No configuration value sets it. |
| **Deployment mode** | `self-host`: one tenant, the default. `cloud`: many tenants behind the Service Portal (decision 11). The mode is a bootstrap value in the yml file. Each shape can operate in each mode. |
| **Tenant** | One customer whose data is kept apart from the data of all other customers. A self-hosted installation has exactly one tenant. |
| **Current tenant** | The tenant for which a request or a background task runs. Only the tenant runner binds it (decision 15). |
| **Tenant document** | A database document that belongs to exactly 1 tenant, with its ID in the field `tenantId`. The data of the installation is not a tenant document. |
| **Data of the installation** | The data that belongs to the whole installation and to no tenant (decision 20). Examples are the tenant catalog, the system DEK, the signing key, the installation settings, and the secrets of the installation. It is in the database that the yml file names. |
| **Service Portal** | The external system that owns the cloud business: tenants, subscriptions, and user accounts. It is not part of the backend. |
| **OCEL** | The OpenCelium Expression Language. Users write OCEL expressions in node parameters, for example to map data from one node to another node. |
| **Global Params** | Variables that a workflow can read and write during an execution. Core keeps them between executions. |
| **Secret** | A value that gives access to something, for example a password, an API token, or a private key. |
| **Key material** | A key that core finds or generates for its own cryptography: the root key, a DEK, or the signing key. The secret rules of decision 13 do not apply to it (decisions 14, 17). A TOTP secret is a secret and not key material (decision 34). |
| **Runtime setting** | A configuration value in the database. An administrator can change it through the API, without a restart. |
| **Job message** | The self-contained message that core sends to a worker: a workflow snapshot, the credentials, and the parameters. |
| **Event** | A message that a worker sends back to core. Examples: a result, a log line, a state change, a variable update, a heartbeat, an audit record. |
