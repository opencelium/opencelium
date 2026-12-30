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

OpenCelium is a platform for API integration and workflow automation, similar to n8n. Users add **invokers**, configure **connectors**, and make **workflows**. A workflow gets data from one API, changes the data, and sends the data to another API. A workflow has 3 flow operators. **IF** is for decisions, and **LOOP** does the same steps for each item of a collection. **Parallel** is for branches that execute at the same time. The terms are in the [glossary](#8-glossary).

## 2. Solution strategy

The platform has 2 different workloads:

1. **Management.** Users make connectors, design workflows, and schedule them. This workload is interactive and has a low volume.
2. **Execution.** Workflows execute: they call APIs, evaluate IF nodes, and go through LOOP nodes. This workload is like a batch job and grows with the data volume.

The architecture keeps these 2 workloads apart. All other structure comes from this separation. The strategy in short, with the decision that records each line:

- A modular monolith. The compiler enforces the module boundaries (decision 1).
- One build and 2 deployment shapes. Core finds the shape at runtime (decisions 2, 4).
- The engine is a library. The applications are thin hosts (decision 3).
- The engine walks through the order of a workflow, on virtual threads. A run continues after a restart from its working files (decisions 72, 74).
- A worker has no database. Each job message is self-contained, and the engine asks core for nothing during a run (decisions 9, 73).
- The tenant context is in each tenant document, each job message, and each event (decisions 11, 15).
- Configuration in 2 places, and envelope encryption for the secrets (decisions 13, 14, 17).
- Authentication is a plug-in, separate from authorization (decisions 7, 10, 18).

## 3. Building block view

### 3.1 Level 1: the 4 modules

```mermaid
flowchart TB
    core["core<br/>Spring Boot application<br/>oc-app.jar, port 9090"]
    worker["worker<br/>Spring Boot application<br/>oc-worker.jar, port 9091"]
    execution["execution<br/>library: engine, nodes, IF, LOOP, Parallel"]
    common["common<br/>library: workflow model, contracts, DTOs"]
    core --> execution
    worker --> execution
    execution --> common
```

Dependencies point only down. No module depends on `core` or on `worker`. A block that fits 2 modules goes to the lower module, because the lower position keeps more options open. The placement rules for new code are in [CONTRIBUTING.md, section 8](../CONTRIBUTING.md#8-backend-code-standards).

| Module | Type | Function |
|---|---|---|
| `common` | Library (plain jar) | The shared vocabulary: the workflow model (the nodes of a workflow and their order) and the invoker and connector descriptors. Also the access-control model (access levels, ACL entries) and the DTOs that core and the workers exchange (execution requests and results). The module has almost no framework dependencies, on purpose. See [3.2](#32-level-2-common). |
| `execution` | Library (plain jar) | The workflow execution engine. Its flow walks through the order of a workflow on virtual threads (decision 72). The module is not an application. Its beans are under `io.opencelium.execution`. The application that embeds the engine scans this package. See [3.3](#33-level-2-execution). |
| `core` | Spring Boot application, `oc-app.jar`, port 9090 | The management application. Only core uses MongoDB: with one static connection in `self-host` mode, and through the tenant catalog in `cloud` mode (decision 11). See [3.4](#34-level-2-core). |
| `worker` | Spring Boot application, `oc-worker.jar`, port 9091 | An engine host, fully isolated. The worker has no MongoDB access. Its data directory holds only the working files and the buffer files of its open runs (decision 74). The only purpose of the worker is to add execution capacity. See [3.5](#35-level-2-worker). |

Level 2 shows the blocks of each module and the package of each block. The 4 modules are fixed. A new feature becomes a package in one of them. It does not make a new module and does not change the dependency direction.

### 3.2 Level 2: common

The module `common` holds contracts only, with almost no framework dependencies.

| Block | Responsibility | Package |
|---|---|---|
| **Workflow model** | The nodes of a workflow by alias, their order as nested lists, and the node types. The model holds no edge (decision 61). | `common.workflow` |
| **Descriptors** | The invoker and connector descriptors. The invoker descriptor is the invoker model, with 1 type for each term of the invoker format (decision 37). | `common.invoker`, `common.connector` |
| **Invoker format** | The description of the invoker format gives each element, each attribute, each type, and each fixed list. The XSD file and the JSON schema of the format come from it (decision 37). | `common.invoker` |
| **Access-control model** | The access levels View, Execute, Edit, Delete and Admin, with their order. The subject of an ACL entry, and the ACL entry. The access level that the owner and the ACL entries of a resource give to 1 OpenCelium user (decisions 7, 41). | `common.acl` |
| **Tenant context** | The tenant identifier, with the reserved values `self-host-tenant` and `system`, and the check of a tenant ID from outside core (decisions 11, 15). | `common.tenant` |
| **Kept values** | The contract of the kept values of a connector, with 2 operations. The first operation gives the valid kept values of 1 connector, and it sends the authentication steps for a missing kept value. The second operation ends the connector session. The building block of the authentication steps gets the implementation with each call (decision 53). | `common.connector` |
| **Secret contract** | The secret provider SPI and the secret reference. A secret reference does not show the value. | `common.secret` |
| **Transport contract** | The transport SPI for the job message and the stop of a run, the job message with its JSON form and the layout of its bytes, and the event vocabulary: the reports of a run, variable updates, heartbeat, audit (decisions 73, 75, 78). It uses no key material. | `common.transport` |

### 3.3 Level 2: execution

The module `execution` is the engine library. It is identical in the 2 applications. The document [The architecture of the execution engine](execution-engine-arch.md) follows 1 run through these blocks.

| Block | Responsibility | Package |
|---|---|---|
| **Run intake** | It accepts the job message of a run, examines it and keeps it in the folder of the run. It prepares the workflow: the parts of each field, the tree of each expression and the list of the readers. Then it starts the run (decisions 72, 73). It knows the open runs of its process, and it gives a stop to its run. | `execution.engine` |
| **Local transport** | The transport of the monolith. It gives the bytes of a job message, and the stop of a run, to the run intake in the same process (decisions 4, 73). | `execution.transport` |
| **Flow** | It walks through the order of a workflow on virtual threads (decision 72). The branches of a Parallel node execute at the same time, and the rounds of a LOOP can execute at the same time. It gets the result of a condition and the items of a LOOP from the calculation of an expression or from the script runner (decisions 68, 71, 80). A limit applies for each connector and for each run. A node that waits before a next try gives its place to another node. 1 stop procedure applies to each reason. It ends an open calculation, a wait before a next try and a wait for a connector, and it interrupts no open request and no open script. | `execution.engine` |
| **Actions of the nodes** | The action of a connector-operation node and of a raw request node. It prepares each node 1 time for a run. Then it fills the values, examines the address, and sends the request through the building blocks of the request. It sends the request of each page. A node with `retry` can send a failed request again after a wait, and each page has its own tries. The flow makes this wait through a contract of the action. The action puts a secret into the request directly before each try, and it keeps no plaintext of the secret during a wait (decision 13). Only the start number of a list stays, for the next page numbers. Before each request, it looks at the stop of the run. It gives 1 of 4 results: done, failed request, incorrect node or stopped. It examines the place and the address of each secret global variable (decision 76). It also fills the inputs of a script, and it gives the result of a script node. The IF, LOOP and Parallel nodes are parts of the flow. | `execution.node` |
| **Working files** | The states of a run, the folder of each open run with its journal, and the continuation of a run after a restart (decision 74). | `execution.state` |
| **Secrets of a run** | It opens a job message and examines its signature. It decrypts a secret for a request and encrypts the working files of a run. No other building block of `execution` uses key material (decision 73). It declares the contract for the private key of the engine and the public key of core, and the host application implements it. | `execution.secrets` |
| **Script runner** | It runs the code of a script node or of a script in a field, a condition or a list. The code runs in a sandbox with a time limit and a memory limit. It calls the script engine through the contract of the run: QuickJS, or the script service of the cloud mode (decision 80). It also finds the scripts of a node. Core examines the code of a script at a save through the contract of the check, without a run. | `execution.script`. The script engine with QuickJS in `execution.script.quickjs`. |
| **Request Builder** | It builds the request of a node from the values that the action of the node gives. HTTP(S) through Spring RestClient is the first protocol. The design permits other protocols. It gives the address of a request URL, without a secret (decision 50). It makes the prepared request of 1 operation or of 1 node from the values of a connector (decisions 49, 62). It puts the value of each step item into the request (decision 53). It also gives the address of the URL of a raw request node. A reference or a path parameter in the scheme, the host or the port gives no address (decision 64). It gives the names of the path parameters of a URL to the workflow check of core. | `execution.request` |
| **Request client** | It sends 1 prepared request with the limits of 1 request, and it follows no redirect. It gives the reason and the status code (decision 49). It selects the proxy for the host of each request, from the proxy that the caller gives and the no-proxy hosts. It uses Spring RestClient on Apache HttpClient (decision 52). It gives the text that each path of a caller finds in a response, for example the path of a step reference (decision 53). It gives the time of the header `Retry-After` for each request of a run, and the full response only for the last request of a node (decision 76). | `execution.request` |
| **Authentication steps** | It sends the authentication steps that 1 request needs, in the order of the step references, and then that request. Before the first request, it compares the address of each request with the accepted addresses. Before each request, it looks at the stop of the run. A connector test has no stop. It gives the values of the step items to the Request Builder (decision 53). The caller gives the last request: the test operation or the request of a node. All pages of a node, and all tries of a page, use the values of the same authentication steps. After the status code 401 for such a value, the block sends the authentication steps again and repeats the request. A page has this repeat 1 time for all its tries (decision 76). For the nodes of 1 run, the block keeps the value of a step item with a `lifetime` in the memory, only for that run (decision 73). The block also has the fixed message of each reason of a failed request (decision 76). | `execution.authentication` |
| **Paging** | It finds the next value and the last page of a list, and it makes 1 response from the pages (decision 39). It sends nothing. | `execution.paging` |
| **Path dialect** | It parses a path of an invoker: `body.$` or `header.$`, then a JSONPath of the Jayway dialect without the filter `=~`. It uses Jayway JsonPath and refuses a path outside the dialect (decision 37). It also tells if a path is a definite path, a path that names 1 place (decision 39). For a definite path, it also tells if a JSON value has nothing at that place. The invoker check of core and the engine read each path through it. It also gives the JSON value that a path finds, for the execution data and for the paging. It gives the JSON value of a text and the JSON text of a value, for the calculation of an expression. All evaluations of a path at the same time have 1 part of the memory budget (decision 69). The calculations of expressions have another part (decision 71). It also reads a step reference: the step ID and the path (decision 38). | `execution.path` |
| **Reader of a reference** | It reads the references in a text of a node, for example `{#createCI_1.rs.body.$.id}`, and refuses a reference with a wrong form. It gives the rule for the node with the reference: from the order, which nodes and which rounds of a LOOP the node can read (decision 61). The path of a reference follows the path dialect, but a bracket can also hold the number of a round. The workflow check of core and the engine read each reference through it. It also gives the places of the references in a text, without a look at their form. It also gives the end of the reference that starts at an index of a text, for the reader of an expression (decision 68). A second operation reads a value of a connector. There, only `{#global.<name>}` without a path is a reference. It refuses each other text with `{#global.`, and the rest of the value stays as it is. | `execution.reference` |
| **Reader of an expression** | It reads an OCEL expression and gives its tree, or 1 error with its position. It is a Pratt parser, and it prepares each pattern with RE2/J. It finds the end of a reference through the reader of a reference, and the end of a placeholder through `common.invoker`. The workflow check of core and the engine read each expression through it (decision 68). | `execution.ocel` |
| **Calculation of an expression** | It calculates the value of an OCEL expression from its tree, or gives 1 error with its position. It asks 1 contract for the value of each reference and of each placeholder, only when necessary (decision 68). 2 limits come with each calculation. It runs on the thread of the node, and it gets much memory only from the memory budget. It accepts a value with the secret mark only in an operation that copies it (decision 71). It also gives the text of a value for the action of a node, and it reads the result of a script in the same limits. | `execution.ocel` |
| **Execution data** | It keeps the values of 1 run in memory: the start data, the global variables, the public items of the connectors, the list of each LOOP, and the values that later nodes read from the request and the response of a node or from the result of a script node. For a node with a request, it also keeps 1 truth value for a later node: the request failed or not. It deletes such a value when no node can read it again. It gives the value of each reference for a node and its current rounds, and it implements the contract of OCEL. An answer is a value, a missing value with a reason, or an error. The value of a secret global variable has the secret mark, and the execution data keeps no plaintext of it. The engine writes each result 1 time (decision 69). | `execution.data` |
| **Reports** | It makes 1 report for each step of a run and masks it. It writes the reports to the buffer file of the run (the spool) and gives them to the transport in blocks (decision 75). | `execution.logging` |

### 3.4 Level 2: core

The module `core` has one package for each feature (modular monolith, decision 1).

| Block | Responsibility | Package |
|---|---|---|
| **Security filter chain** | 3 security filter chains authenticate the tokens that core issues (decisions 18, 28). The refresh chain applies to the refresh and the logout, and it accepts only a refresh token. The login-code chain applies to the exchange of a login code, and it accepts only a login code. The main chain applies to each other request, and it accepts only a session JWT. In the self-host mode, it also asks the access control for a locked or deleted sender (decision 85). The session service starts, refreshes, and ends the sessions. The login strategies are plug-ins and depend on the deployment mode: local (with 2FA/TOTP), LDAP, OIDC, and Service Portal (decision 10). | The 3 security filter chains, the session service and the endpoints of the session in `core.auth.session`. The endpoint of the login, the selection of the login strategy and the local login strategy in `core.auth.login`. The types that the sub-packages share in `core.auth`. |
| **OIDC login** | The OIDC login strategy keeps 1 login record for each OIDC login (decision 29). The OIDC client reads the discovery document of an IdP, sends the authorization request with PKCE and the token request, and examines the ID token. The OIDC client has no endpoint, no database access, and no setting. With role mapping, the OIDC login strategy reads the groups of the person from the group claim of the examined ID token (decision 59). It gets the roles from the role mapping and gives only the roles to the user feature. The items of `oidc.providers` hold the group claim and the role map as optional fields (decisions 51, 58). | `core.auth.oidc` |
| **LDAP login** | The LDAP login strategy reads the LDAP configuration at each LDAP login. The LDAP client binds to an LDAP server and searches the LDAP directory, with a time limit for each request. The LDAP client has no endpoint, no database access, and no setting. With role mapping, the LDAP client also does the group search for an LDAP account, with the bind DN (decision 59). The block compares each group DN with the DNs of the role map. 2 DNs that name the same entry are the same group. The LDAP login strategy gets the roles from the role mapping and gives only the roles to the user feature. The items of `ldap.directories` hold the group search base, the group search filter and the role map as optional fields (decisions 51, 58). The rule of the setting examines these fields and sends no request for the group search (decision 32). | `core.auth.ldap` |
| **Role mapping** | The part of role mapping that the LDAP login and the OIDC login share (decision 59). It holds the fields of the role map for the settings of the 2 logins. The role map is a list of sub-items, each with 1 group and 1 role (decision 58). Its rule refuses a role map that is not valid, for example with a role other than `ADMIN` or `MEMBER`. It calculates the roles of a login from the groups of the person and the role map. A person without a mapped group gets only `MEMBER`. It has no endpoint, no database access and no setting of its own. It uses no login strategy, and the 2 login strategies use it. | `core.auth.rolemap` |
| **TOTP of the local login** | The TOTP layer of the local login strategy (decision 10). After a correct password, it gives a TOTP challenge to a local OpenCelium user with TOTP on. It keeps 1 challenge record for each TOTP challenge (decision 35), and it deletes the challenge records of 1 OpenCelium user when the user feature ends the sessions of that OpenCelium user. Its endpoints start and confirm the TOTP setup, complete the local login, and turn off TOTP. It generates the recovery codes and declares the setting `totp.max-wrong-codes`. The TOTP building block makes a TOTP secret, gives its otpauth URI 1 time, and compares a TOTP code with a TOTP secret (decision 34). The start of a TOTP setup finds no OpenCelium user for a user document with the delete mark (decision 60). | The TOTP layer in `core.auth.totp`. The TOTP building block in `core.secrets`. |
| **Own account** | A local OpenCelium user changes its own password and its own email with its current password. The change needs a session JWT and no role. The user feature compares the current password with the password hash, and it writes the change with 1 conditional update. A new password follows the password rules. It ends each TOTP challenge and each session of the OpenCelium user, but not the session of the request, through the contract of the end of the sessions (decision 56). In the cloud mode, the Service Portal keeps the password and the email, so core refuses each change. | The endpoints of the own account in `core.auth.account`. The password rules and the form of an email in `core.user`. |
| **Access control** | RBAC and ACL enforcement, with one authorization manager (decision 7). The method security of Spring Security applies a permission rule to an endpoint, for example the rules "installation admin" and "tenant admin" (decisions 22, 41). For the settings API, the method security accepts a sender who passes 1 of these 2 rules. The settings feature then asks the access control for each rule. It refuses a change of an owner whose rule the sender does not pass (decision 51). For a resource with an ACL, the access control adds the rule "tenant admin" to the access level of the access-control model. It gives the access level of the sender and the access condition of a query (decision 41). It holds the stored form of the ACL entries: the names of the stored fields, and the 1 mapping between the stored list and the access rule. The service of a feature gives it the owner and the ACL entries of the resource, and names the necessary access level. The access control refuses an access level that is too low, and the access-denied handler writes the response (decision 23). It also has the rule of the icon of an OpenCelium user: only that OpenCelium user changes it (decision 42). For each request with a session JWT, it refuses a locked sender and a deleted sender (decision 85). It holds the 2 roles `ADMIN` and `MEMBER`. The rule "member" permits the make of a resource to an OpenCelium user with 1 of the 2 roles (decision 55). The rule "tenant admin" with the stored sender reads the lock state and the roles of the sender from the database through a contract that the user feature implements (decision 56). The delete of an OpenCelium user asks this rule a second time, after its first write (decision 60). For the access level Admin on a resource with an ACL, the rule "tenant admin" reads the stored sender. The make and the change of an OpenCelium user ask this rule a second time, directly before the write (decision 67). A change and a delete of a resource with an ACL, a connector test and a change of the icon of an invoker also need the stored sender. They refuse a deleted sender and a locked sender, also the owner. A start of a workflow by an OpenCelium user who is not the owner also needs the stored sender. For the owner, this rule only refuses a deleted sender. At the turn of a run, the access control gives the lock state of the sender from its user ID. For a change, the feature of the resource asks at the first check and again directly before the write (decisions 67, 70). In the self-host mode, the rule "member" reads the stored sender only to refuse a deleted sender. The rule of the icon of an OpenCelium user also refuses a locked sender (decision 60). For the stored sender, a user document with the delete mark counts as a deleted OpenCelium user. | `core.authz` |
| **Share** | The rules of a share of 1 resource with an ACL, for each feature with an ACL. The share reads the body of an access endpoint and finds its OpenCelium user in the current tenant. It applies the owner rule, makes the changed ACL list, and writes the log line. It declares 1 contract for the ACL list, and the feature of each resource with an ACL implements it on its own collection (decision 16). This contract gives the owner and the stored ACL list only for a sender with Admin. It replaces the list with 1 conditional write that keeps the revision number (decision 41). The share also holds the steps of the move to a new owner, for each feature whose resource names are unique for their owner (decision 60). In these steps, the resources whose name is available move first and keep their names. The share declares a second contract for these steps, and each of these features implements it on its own collection. The features with an ACL use the share, and the share uses no feature with a resource (decision 36). | `core.share`. The steps of the move in `core.share.move`. |
| **Users** | The OpenCelium users of a tenant, with the password hash and never the password. Password changes and the first-admin command. The OIDC links of an OpenCelium user, and the rules that find or make the OpenCelium user of an OIDC login. The LDAP link of an OpenCelium user, and the rules that find or make the OpenCelium user of an LDAP account. A new OpenCelium user of an LDAP login or an OIDC login gets the role `MEMBER` (decision 55). With role mapping, the login strategy gives the roles of each login (decision 59). The user feature writes them for an external OpenCelium user only. When that write removes `ADMIN` from the last unlocked admin, the OpenCelium user keeps `ADMIN`, and core writes a warning to the application log. The TOTP field of the user document (decisions 34, 35). It holds the state of TOTP, the secret references, and the last accepted time step. It also holds the wrong-code count and the end of the TOTP block. The user repository is on the tenant-document access (decision 16). The access rule of the icon of an OpenCelium user, through the access contract of the icons (decision 42). The short user list gives the user ID, the username and the icon fingerprint of each OpenCelium user of the tenant to each OpenCelium user with a session JWT. The user feature implements the contract of the stored sender (decision 56). An admin lists the OpenCelium users and makes a local OpenCelium user, and the response to the make shows the generated password 1 time (decision 57). An admin changes the email, the roles and the lock state of an OpenCelium user. Core refuses a change of the roles of a mapped OpenCelium user with the status code 409 (decision 59). For this check, the user feature declares a contract that tells if a link of an OpenCelium user has role mapping. The LDAP login and the OIDC login implement it. Each tenant keeps 1 unlocked OpenCelium user with the role `ADMIN`: core writes a change, counts the unlocked admins, and undoes the change at 0. A lock ends each session of the OpenCelium user through a contract of the user feature. The TOTP layer of the authentication implements the contract: it ends each open TOTP login and each session of the OpenCelium user (decision 56). An admin resets the password of a local OpenCelium user. The response shows the generated password 1 time (decision 57), and the reset ends each open TOTP login and each session of the OpenCelium user through the same contract (decision 56). An admin resets the TOTP data of an OpenCelium user. Core removes the TOTP data with 1 conditional update, and then deletes the TOTP secret and the recovery codes through the secret provider (decision 34). An admin deletes an OpenCelium user and names a new owner for its resources (decision 60). The first write puts a delete mark on the user document. Then the delete asks the access control for the rule "tenant admin" with the stored sender a second time. A user document with the delete mark counts as a locked OpenCelium user for each login, each refresh, the last admin rule and the check before a run. The delete ends the sessions through the same contract, removes the TOTP data, deletes the icon, and deletes the user document last. The user feature declares the contract of the move, and the feature of each resource with an owner implements it. | `core.user`. The short user list in `core.user.directory`. The management by an admin in `core.user.admin`. |
| **Current tenant** | The tenant runner binds the current tenant of a request or a background task (decision 15). The request filter, the task decorator and each background task call it. The principal contract gives the tenant of a principal. The tenant-document access is the 1 path from a repository to its tenant documents. It also makes the indexes of a collection in the database of each tenant (decision 83). The block also holds the stored form of a JSON value in a tenant document, with the name `tenant::json`. | `core.tenant`. The stored form of a JSON value in `core.tenant.json`. |
| **Tenant catalog** | The system database and the per-tenant Mongo connections (decision 11). | `core.tenant` |
| **Management** | CRUD of workflows, connectors, and invokers. The invoker importer. | `core.workflow`, `core.connector`, `core.invoker` |
| **Invoker check** | The check endpoint `POST /api/invokers/check` examines 1 invoker file, keeps nothing, and sends no request (decision 37). The XML parser reads the file in 1 pass, refuses a document type definition, and limits the depth. The rules of the invoker format examine the invoker model. The check result gives the JSON form of a valid file, or the errors with their codes. The block declares the installation setting `invokers.max-size-mb`. An old invoker file of OpenCelium 5 has no attribute `formatVersion`. At the check and at the upload, the converter makes an invoker of `formatVersion` 1 from it, in memory. The check examines the converted invoker, and core keeps no old XML text. The XML form of the converted invoker must not be larger than `invokers.max-size-mb`. The result gives the first 100 conversion warnings or less. A change of an invoker gets the same check, without a file. Core reads the JSON form of the changed invoker into the element tree of the invoker format. Each error gives the JSONPath of its part in place of a line number. | `core.invoker` |
| **Invoker storage** | The invoker repository keeps each invoker as a tenant document of the `invokers` collection, on the tenant-document access (decision 16). The invoker key is the document ID. A unique index keeps each invoker name unique for its owner. Each invoker document holds a revision number (decision 40). It also holds its owner and its ACL entries (decision 41). An upload and a make need the rule "member" (decision 55). Each operation of the invoker storage names its access level. A read and a download need View, a change needs Edit, a delete needs Delete, and the 2 access endpoints need Admin. Without an access level, the invoker does not exist for the OpenCelium user. An OpenCelium user with Edit changes the full invoker, 1 operation, or some parts of an invoker. Core keeps a change only when the stored invoker has the revision number of the header `If-Match`. An OpenCelium user with Delete deletes 1 invoker or a list of invokers. Core examines each invoker key of a list before the delete. With an unknown invoker key or an access level that is too low, core deletes no invoker. Core keeps no copy of a deleted invoker. The access endpoints `GET` and `PUT /api/invokers/{key}/access` show and set the ACL entries. A change of an ACL entry keeps the revision number. The list gives the invokers that the sender owns and the invokers that an ACL entry gives to the sender. With `all=true`, the list gives each invoker of the tenant to the tenant admin. The list and the read give the fingerprint of the icon of each invoker. View permits the read of the icon, and Edit permits the set and the removal of the icon, through the access contract of the icons (decision 42). A delete of an invoker also deletes its icon, after the invoker. Core does not delete an invoker that a connector uses. The access to each invoker comes first, and then a contract of the invoker feature gives the invoker keys that the connectors use (decision 47). The invoker feature gives the items of the config of an invoker to the connector feature through the published types of 1 sub-package (decision 44). For the read of a connector, 1 operation of these types names no access level. For a run, 1 operation gives the items of the config, the authentication steps, and the pagination and the error conditions of the operations that a workflow names, also without an access level. 1 more operation gives the items of a list of invokers without an access level. The connector feature uses it for a placeholder in an expression of a workflow (decision 68). The invoker feature implements the contract of the move of the user feature (decision 60). The delete of an OpenCelium user gives each invoker of that OpenCelium user to the new owner. When the new owner has the name of a moved invoker, the moved invoker gets the name with `_` and the lowest available number. The move also removes each ACL entry for the deleted OpenCelium user from each invoker of the tenant. | `core.invoker` |
| **Connector storage** | The connector repository keeps each connector as a tenant document of the `connectors` collection, on the tenant-document access (decision 16). The connector key is the document ID. A unique index on the tenant, the owner and the connector name in lower case keeps each connector name unique for its owner. Each connector document holds its owner and its ACL entries, in the stored form of the access control (decision 41). It also holds a revision number, and a make gives the revision number 1 (decision 40). It holds the value of each public item as text, and a secret ID in place of the value of each protected item. The secret storage keeps the value of each protected item as 1 secret of the tenant (decision 45). The value of a public item can hold references to global variables that are not secret. The value of a protected item can be 1 reference to a secret global variable (decision 64). The document keeps each reference as text, and it also holds the names of these global variables. An index on the tenant and these names finds the connectors with a global variable. A make and a change of the values examine each reference of the connector for the sender, before the first write. They also examine the TLS certificate check, the proxy and the accepted addresses of a connector with a secret global variable. They put the values of the global variables only into the accepted addresses. A make needs the rule "member" (decision 55) and View on the invoker. It reads the items of that invoker through the published types of the invoker feature (decision 44). Each operation of the connector storage names its access level (decision 48). A read and the list need View, a change needs Edit, a delete needs Delete, and the 2 access endpoints need Admin. Without an access level, the connector does not exist for the OpenCelium user. The access endpoints `GET` and `PUT /api/connectors/{key}/access` show and set the ACL entries through the share. A change of an ACL entry keeps the revision number. The list gives the connectors that the sender owns and the connectors that an ACL entry gives to the sender, each with the access level of the sender. With `all=true`, the list gives each connector of the tenant to the tenant admin. A change of the fields or of the values is 1 conditional update with the revision number of the header `If-Match` (decision 40). A change of the values keeps each new secret, then writes the connector document, then deletes each replaced secret. A change of a value by an OpenCelium user who is not the owner must give each kept credential again (decision 46). A delete reads and deletes 1 connector document in 1 operation, then deletes its secrets. A delete of a list examines each connector key first, and with an unknown connector key core deletes no connector. The connector feature implements the contract of the invoker feature that gives the invoker keys that the connectors use (decision 47). An index on the tenant and the invoker key is for this contract. It also implements the contract of the variables feature that gives the connectors with a global variable (decision 65). The connector feature gives the workflow feature 2 published operations, with the name `connector::workflows`. From a list of connector keys, the first operation gives the keys of the connectors on which the sender has Execute, with 1 query (decision 62). From the item names in the expressions of the nodes, the second operation gives the names that are public items. It gives them only for a connector with Execute for the sender (decision 68). The connector feature gives the dispatcher the connectors and the global proxy of a run, with the name `connector::runs`. From the owner of a workflow and a list of connector keys, the operation gives the data of each connector that a run can use, with a secret reference for each secret. Only a value that core kept as text before its item became `protected` is there as text. The owner must have Execute on the connector, and each required item must have a value. The connector owner must have Execute on each global variable of the connector. If not, the result gives the reason. A connector test and a run put the values of the global variables into the public items. A protected item gets the secret reference of its global variable, and no plaintext. The test and the run use only the accepted addresses that each secret global variable of the connector also has (decision 64). For this, the access level of the connector owner counts, not the one of the sender. The connector document keeps the references. The connector document also holds the accepted addresses of the connector (decision 50). It also holds the result of the last connector test, and the test endpoint `POST /api/connectors/{key}/test` writes it (decision 49). It also holds the connector session: the kept values of the connector, each as 1 secret of the tenant. The connector feature implements the contract of the kept values, and each change that removes the test result also removes the connector session (decision 54). The test result and the connector session hold the value ID of each global variable that they used. A read and a connector test compare these value IDs with those of the global variables. Thus a new value of a global variable writes no connector document (decisions 49, 54). The connector feature implements the contract of the move of the user feature (decision 60). The delete of an OpenCelium user gives each connector of that OpenCelium user to the new owner. When the new owner has the name of a moved connector, the moved connector gets the name with `_` and the lowest available number. The move puts a move mark on the connector document. With the move mark, a change of a value by the owner must also give each kept credential again. The move also removes each ACL entry for the deleted OpenCelium user from each connector of the tenant. The body of each endpoint of the feature has a fixed limit, a value of the code (decision 13). | `core.connector` |
| **Workflow storage** | The workflow repository keeps each workflow as a tenant document of the `workflows` collection, on the tenant-document access (decision 16). The workflow key is the document ID. A unique index on the tenant, the owner and the workflow name in lower case keeps each workflow name unique for its owner. Each document holds its owner and its ACL entries, in the stored form of the access control (decision 41), and a revision number (decision 40). It holds the nodes, the order and the layout of the draft in the stored form of a JSON value (`tenant::json`), so a read gives each key and each value again. A make needs the rule "member" (decision 55). Before the write, core examines the workflow with the same rules as the check endpoint, and measures its size in the form of the database. A workflow with an error is not kept. The examination gets the connectors that the sender can use from `connector::workflows`. A new or changed node with another connector gives an error, and a node without a change gives a warning (decision 62). The examination gets the facts of the global variables that the nodes name from `variables::workflows`, with the same rule for a node without a change (decision 65). A reference that reads the header part of a node with a secret global variable in a header gives an error, also at a node without a change (decision 64). It reads each expression through the reader of an expression of `execution`. For a placeholder in an expression, it gets the public items from `connector::workflows`, with the same rule for a node without a change (decision 68). Thus a change compares the nodes with the stored workflow. The check endpoint does the same when its body has a workflow key. For a sender who is not the owner, a change also compares the order. When the order or a node has a change, the sender must have Execute on each connector and each global variable of the workflow. If not, a node without a change also gives an error (decision 70). A read gives a warning for such a node. A change is 1 conditional update with the access condition, the revision number and the owner of the examination (decisions 40, 70). A read and the list need View. A change and the check endpoint with a workflow key need Edit. A delete needs Delete, and the 2 access endpoints need Admin. Without an access level, the workflow does not exist for the OpenCelium user. The access endpoints `GET` and `PUT /api/workflows/{key}/access` show and set the ACL entries through the share. A change of an ACL entry keeps the revision number. The size check of a draft keeps 1 MB of the document free for the other fields, so the ACL entries of later shares have space. Core keeps no warning: a read examines the stored workflow again. The list gives the workflows that the sender owns and the workflows that an ACL entry gives to the sender, each with the access level of the sender. An index on the tenant, and on the kind and the user ID of the ACL entries, is for the list. With `all=true`, the list gives each workflow of the tenant to the tenant admin. The list and the delete read no part of the draft. The workflow feature implements the contract of the move of the user feature (decision 60), with the steps of the move of the share. Before these steps, it switches the triggers of the workflows off, through its contract for the triggers of a workflow. After the delete of a workflow, it deletes the triggers of the workflow through the same contract. The features of the schedules and of the webhooks implement this contract. The delete of an OpenCelium user gives each workflow of that OpenCelium user to the new owner. When the new owner has the name of a moved workflow, the moved workflow gets the name with `_` and the lowest available number. The move also removes each ACL entry for the deleted OpenCelium user from each workflow of the tenant. The body of each endpoint has a fixed limit, a value of the code (decision 13). For a run, the workflow feature gives the workflow name and the revision number of a workflow, after the examination of the access level. For the start and the stop of a run, it examines the access level and the stored sender. For the turn of a run, 1 operation gives the workflow, its owner, the connector of each node and the references to global variables. A second operation tells which workflows permit only 1 open run. For the start, a third operation tells if a workflow has the choice `skip`. For the start by a schedule, a fourth operation gives the workflow name and the revision number. The 4 operations examine no access level: the start by an OpenCelium user examined the sender, and a schedule has no sender. Only the Execution Dispatcher uses them. | `core.workflow` |
| **Workflow settings** | The settings of a workflow are outside its draft, and the workflow document holds only the choices ([workflows-settings spec](specs/workflows-settings/spec.md)). The block declares the tenant setting `workflows.time-zone` and the 3 installation settings of the admin limits (decisions 24, 51). It calculates the applied settings of a workflow: the choice, the admin limit or the default. The read of 1 workflow shows them, and the list does not. A choice above an admin limit gives an error when it is new or changed, and a warning in each other case. The block has no endpoint and no collection. | `core.workflow.settings` |
| **Proxy** | The global proxy of a tenant and the rules of the 2 proxy levels (decision 52). The block declares the tenant setting `proxy.servers` with the rule of its feature (decisions 30, 51). It holds the rules of the proxy fields for the global proxy and for the connector proxy. It gives the effective proxy of a connector. A run gets this proxy with the secret reference of the proxy password, not with the password. The block has no endpoint and no collection. The connector feature uses it. The dispatcher uses only the form of the proxy for a run, with the name `proxy::runs`. The block uses the settings feature and no type of the connector feature (decision 36). | `core.proxy` |
| **Icons** | The icon endpoint `/api/icons/{kind}/{id}` sets, reads and removes the icon of 1 subject: 1 invoker or 1 OpenCelium user (decision 42). The access contract gives the access rule of each kind, and the feature of the kind implements it. The icon feature examines the upload, makes a clean PNG that fits in 256 × 256 pixels, and calculates its fingerprint. It keeps 1 tenant document of the `icons` collection for each icon, on the tenant-document access. The features of the subjects read the fingerprint of an icon and delete the icon of a deleted subject. A delete of an OpenCelium user deletes its icon before the user document (decision 60). | `core.icon` |
| **Script engine of the installation** | It makes the script engine from the deployment mode: QuickJS in the self-host mode, and no QuickJS in the cloud mode (decision 80). | `core.config.script` |
| **Execution quota** | The quota check for each execution. See the note below the table. | `core.subscription` |
| **Triggers** | Schedule, webhook, manual, and test. The manual start is the endpoint `POST /api/workflows/{key}/runs`. The stop of a run is the endpoint `POST /api/runs/{run}/stop`. | `core.trigger` |
| **Schedules** | The block makes, reads, lists, previews, changes, switches and deletes the schedules of the workflows ([workflows-schedules spec](specs/workflows-schedules/spec.md)). The repository keeps each schedule as a tenant document of the `schedules` collection, on the tenant-document access (decision 16). The schedule key is the document ID. Each document holds the workflow key, the cron rule, the next time and the count of the skipped starts of the schedule. An index on the tenant and the workflow finds the schedules of a workflow. An index on the tenant, the switch and the next time finds the due schedules. A schedule has no ACL and no revision number (decision 40), because it has the access of its workflow. The workflow feature examines this access and gives the time zone, through published operations with the name `workflow::triggers`. For a list, it gives each workflow that the OpenCelium user can see. For a write, it also refuses a deleted and a locked sender. Each core instance has 1 **timer** that looks for the due schedules each second. The `schedule_times` collection holds the earliest next time of each tenant. It is data of the installation, so a core instance finds the tenants with a due schedule with 1 query. The timer looks only at these tenants, and it looks at each tenant apart: a database that does not answer holds only the schedules of its tenant. The block writes the earliest next time before and after each write that can give a schedule an earlier next time. For a due schedule, the timer asks the Execution Dispatcher for a run, and then it writes the next time. After a refused start, the same write counts the skipped start. After a crash between these 2 steps, the next look tries the start again. The block declares the tenant setting `workflows.schedules-paused` (decision 51, [workflows-schedules-pause spec](specs/workflows-schedules-pause/spec.md)). During a pause, the timer starts no run and writes only the next times. The block implements the contract of the workflow feature for the schedules of a workflow: the switch-off before a move, and the delete after the delete of the workflow. The rules of the cron rule and the calculation of the times have no database. | `core.trigger.schedule`. The cron rule in `core.trigger.cron`. The timer in `core.trigger.due`. |
| **Webhooks** | The block makes, reads, changes and deletes the webhooks of the workflows, and it starts a run for a call ([workflows-webhooks spec](specs/workflows-webhooks/spec.md)). The repository keeps each webhook as a tenant document of the `webhooks` collection, on the tenant-document access (decision 16). The webhook key is the document ID. Each document holds the workflow key, the name, the switch, the call form, the expected parameters and the hash of the access key. An index on the tenant and the workflow finds the webhooks of a workflow. A webhook has no ACL and no revision number (decision 40), because it has the access of its workflow. The workflow feature examines this access, through the published operations with the name `workflow::triggers`. The block makes the access key from random bytes, and keeps only its SHA-256 hash (decision 21). The response to a make or to a request for a new access key shows this access key 1 time, with the header `Cache-Control: no-store`. No other response and no log line shows it. A change writes only the fields of its body, so it keeps the access key and the changes of another request. The `webhook_tenants` collection holds the tenant ID of each webhook key. It is data of the installation, because a call has no session JWT that gives its tenant (decision 84). A make writes this record first, and then the webhook in the database of the tenant. The unique ID of the record refuses a webhook key that is in use, also in another tenant, and the block makes a new one. A crash, a lost access or a failed write after the first write leaves a record without a webhook. Such a record has no effect. The 2 paths of a call are open without a session JWT (decision 18). For a call, the block finds the tenant of the webhook key and compares the access key. Then it reads the query, the headers and the body, up to the limit of the installation setting that it declares. After this read, it examines the webhook and the access key again, because a caller can send its body slowly. It removes the headers with a credential. It examines the expected parameters, and it reads the body in the same way and with the same limits as a node. Then it asks the Execution Dispatcher for a run without a sender, and gives it the start data. Before Spring looks for the endpoint of a call, the block hides the parameters of the request, because an error of their read shows the path. Each call that has no correct webhook, call form and access key gets the same response. No error on these 2 paths shows the path, because it can hold the access key. Each delete deletes the webhook first, and then the record of its tenant. A call of a webhook without its workflow also deletes it. The block implements the contract of the workflow feature for the webhooks of a workflow: the switch-off before a move, and the delete after the delete of the workflow. | `core.trigger.webhook`. The call in `core.trigger.call`. The rules that a schedule and a webhook have together in `core.trigger.shared`. |
| **Execution Dispatcher** | It asks the access control for the access levels of the owner of the workflow (decisions 22, 70). It gets the data of the run from the feature of each resource, and the seal of the job message makes the bytes (decision 73). It sends jobs through the transport SPI (decision 4). It gives the triggers the start of a run without a sender, with the name `dispatch::triggers`. This start examines no access level. The same name gives them the 3 limits of the execution data, for the check of the expected parameters of a webhook. For a start by a webhook, it keeps the start data in a tenant document of the `run_start_data` collection until the turn of the run. The start data is compressed and encrypted, and the run ID is the document ID. A turn, a stop before the turn and a start without a run record delete it. An index with an end time deletes it 1 minute after the latest start time of the run. For a stop, it asks the run records to keep the stop first, and then it gives the stop to the transport. Each core instance has 1 **watch**. At a short fixed interval, the watch asks the run records to write the node states of the open runs of its core instance. It also gives the transport each stop that the run records of these runs hold, so a stop also works through another core instance. The watch works for each tenant apart: a database that does not answer holds only the work of its tenant. It stops each run whose run record core cannot write for some minutes. A planned stop of core ends the open runs of its core instance, and then the run records get the last states. It gives each run in the run queue its turn, and it declares the installation settings with the limits of the runs ([workflows-run-limits spec](specs/workflows-run-limits/spec.md)). The `run_queues` collection names each tenant with waiting runs. It is data of the installation, so a core instance finds the next tenant with 1 query. It also declares the installation settings with the longest wait and the size of 1 job message ([workflows-run-start spec](specs/workflows-run-start/spec.md)). It enforces the quota. It declares the 3 installation settings with the limits of the execution data, and the 2 with the limits of the calculation of an expression. It also declares the 2 installation settings with the limits of 1 script ([workflows-scripts-run spec](specs/workflows-scripts-run/spec.md)), and the installation setting with the limit of the pages of 1 node. It gives the values of these settings with each run (decisions 69, 71, 76, 78). | `core.dispatch` |
| **Global variables** | The repository keeps each global variable as a tenant document of the `global_variables` collection, on the tenant-document access (decision 16). A unique index on the tenant and the name in lower case keeps each name unique in the tenant (decision 63). An index on the tenant and the owner gives the number of global variables of an owner. Each document holds its owner and its ACL entries, in the stored form of the access control (decision 41), and a revision number (decision 40). It holds the value, or the secret ID of a secret global variable. It also holds a value ID. This is a random ID, and each write of a value gives a new one. The secret storage keeps the value of a secret global variable as 1 secret of the tenant (decision 64). A secret global variable also holds the addresses of its secret, and a change with a new address must give the value again. A make needs the rule "member" (decision 55). A read and the list need View, a change needs Edit, a delete needs Delete, and the 2 access endpoints need Admin. Execute permits the use in a node of a workflow and in a value of a connector. The access endpoints `GET` and `PUT /api/global-variables/{key}/access` show and set the ACL entries through the share. A global variable can hold a workflow limit. The feature gives the facts of a global variable to the check of a workflow through 1 published operation, with the name `variables::workflows`. It gives the dispatcher the global variables of a run through 1 published operation, with the name `variables::runs`. The 2 published operations with the name `variables::connectors` give the connector feature 1 of 3 answers for each name: a text, a secret reference with its addresses, or not usable. The last answer has no reason. The first operation answers for the sender of a make or a change. The second one answers for the connector owners at a use, with 1 query and the stored roles of each owner. For a run, it also has an answer for a text above the limit of the data. Each usable answer has the value ID. A third operation with the same name gives the value IDs of a list of names, without an access level. Only the read and the list of the connectors use it. It declares 2 contracts for the facts of the workflows, with the name `variables::in-use`, and the workflow feature implements them (decision 65). It declares 1 contract for the connectors that use a global variable, with the name `variables::connectors`, and the connector feature implements it (decision 65). Core does not delete a global variable that a workflow or a connector uses. The feature implements the contract of the move of the user feature (decision 60). A moved global variable keeps its name, and a moved secret global variable gets no move mark. The feature has no setting, and each limit is a fixed value of the code (decision 13). | `core.variables` |
| **REST API and WebSocket gateway** | The REST API of each feature, under the path `/api`, with the error form of decision 19. A read of 1 resource gives the header `ETag`. A change of a resource with an ACL must have the header `If-Match` (decision 40). A change of an ACL entry has no header `If-Match` (decision 41). The read of an icon gives its fingerprint in the header `ETag`, and a set and a removal of an icon have no header `If-Match` (decision 42). The read API of the runs gives the state and the reports of a run (decision 75). The live view and the debugger of the frontend use it. The WebSocket gateway (STOMP, JWT handshake) can send the signal of the live view, and it sends no data of a run. | The REST API in each feature package. The read API of the runs and the gateway in `core.monitoring`. |
| **Run records** | The repository keeps each run record as a tenant document of the `runs` collection, on the tenant-document access (decision 16). A run that waits is failed after its latest start time: the block calculates this state from the time. The run record of an open run has a **sign of life**, the time of its last write. The block writes it again at a fixed interval. A run with an old sign of life is failed, because its process ended: the block also calculates this state. Before the Execution Dispatcher examines the open runs, the block writes their calculated ends into the run records. The run record also holds the reservations of a run: its workflow, and in the cloud mode a place of its tenant. Unique indexes refuse a second run with the same reservation, so the limits stay exact with more than 1 core instance. The run record names the OpenCelium user, the schedule or the webhook that started the run. For a schedule, it also holds the time of the cron rule, and a unique index refuses a second run of the schedule for this time. The block calculates the last run and the failed runs in sequence of a schedule from its newest run records. The run record keeps the first stop, with the username of the sender and the time. The read endpoint `GET /api/runs/{run}` needs View on the workflow of the run. The block implements the contract for the reports of a run: a refused job message, the start and the end of the run, and the start and the end of each node. For a LOOP, the reports also give the number of its rounds and the end of each round. For a node in a LOOP, the run record holds the number of its executions in each state, and no entry for each round. The block calculates the state of such a node from these numbers, also after the loss of the process. The block collects these reports in memory. It writes the start and the end of a run immediately, and the changes of the nodes together when the watch asks for them. If the database refuses a write, the block keeps the changes, and the watch asks again. No thread of a run waits for the write of a run record (decisions 73, 75). | `core.monitoring` |
| **Log collector** | It takes the reports of each run, from the engine in core and from the workers. It writes the run record and the blocks of the run log as tenant documents (decision 75). | `core.monitoring` |
| **Notifications** | The notification channel SPI: email, Slack, and others. | `core.notification` |
| **Admin status** | Service and worker status, and the queued jobs. | `core.admin` |
| **Audit** | Append-only storage and a query API. | `core.audit` |
| **Settings** | The setting registry collects the setting definitions of the features. Each setting definition names the owner of its setting: the installation or a tenant (decisions 20, 51). The settings service reads and changes the installation settings in the `settings` collection. It reads and changes the tenant settings of the current tenant in 1 tenant document of the `tenant_settings` collection, on the tenant-document access (decision 51). The settings API `GET/PATCH /api/settings` gives the settings of the 2 owners (decisions 13, 19, 24). The rule "installation admin" permits the installation settings, and the rule "tenant admin" permits the tenant settings (decisions 22, 41, 51). A change gives the settings of 1 owner only. A setting can hold a list of items, and each item can hold 1 secret (decisions 30, 31). A field of an item can be optional, and a setting definition can name a field that the secret of an item must have (decision 51). A field of an item can also hold a list of sub-items with text fields, for example the role map of the role mapping (decisions 58, 59). The rule of a feature can examine a change at another system with the secret of the change (decision 32). | `core.settings` |
| **Keys** | The root key, the DEK wrap and unwrap, the generation guard, and the start canary (decision 14). The system DEK of the first start and the signing key of the installation (decision 17). The DEK of a tenant from its first secret (decision 14). The DEK access reads and writes it through the tenant-document access (decision 33). The token signature: it signs each token that core issues and examines each signature. The key pair of the engine of the monolith and the key pair of the signature of the job messages (decisions 73, 77, 79). Core makes them at the first start and holds them in memory. The block gives the private key of the engine and the public key of core to `execution.secrets` through the contract of that package. | `core.secrets.keys` |
| **Start data** | It encrypts and decrypts the start data of 1 run with the DEK of the tenant (decisions 14, 33). The encryption authenticates the tenant ID and the run ID. Only the Execution Dispatcher uses it. | `core.secrets.run` |
| **Seal of a job message** | It makes the key of each run. From the secret reference, it encrypts each secret of the run with that key. It compresses, encrypts and signs the job message (decisions 73, 77). Only the Execution Dispatcher uses it. | `core.secrets.run` |
| **Secret storage** | The secret provider implementation (decision 14). It keeps each secret of the installation as a ciphertext in the `secrets` collection (decision 24). It keeps each secret of a tenant as a ciphertext in the `tenant_secrets` collection, as a tenant document on the tenant-document access (decision 33). | `core.secrets` |
| **Bootstrap configuration** | The `opencelium.*` bootstrap properties, the defaults, the env file reader (decision 26), and the failure analyzer. | `core.config` |
| **Multipart configuration** | The fixed limits of a multipart request for each upload of core. Tomcat keeps each part in memory and writes no part to a disk. The limits are values of the code, not bootstrap properties. | `core.config` |
| **MongoDB connection** | The connection resolver (decision 11), the client factory, and the start ping. | `core.config.mongo` |
| **Setup** | The launcher selects the wizard or the normal start, and it finds the configuration file. The wizard asks the bootstrap values in the terminal, before Spring, and writes the yml file and the env file (decision 26). The admin marker and the completion runner make the first admin (decision 27). | `core.setup` |

**Execution quota.** The total quota comes from the Service Portal in cloud mode, or from a license file in self-hosted mode. Core keeps the current usage encoded in MongoDB. To browse and to build is free at all times. The Execution Dispatcher enforces the quota for each execution. Test runs also count.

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
10. The **key-pair loader** reads the 2 key pairs of the job messages from the same database. It decrypts the 2 private keys into memory. Without a stored key pair, it generates and stores one. A stored private key that does not decrypt stops the start (decision 77).

When Spring makes the beans, the **setting registry** collects the setting definitions of the features (decision 24). A setting key with 2 setting definitions stops the start, and the error names the setting key.

As the last step of the start, the **completion runner** makes the first admin of a self-host installation (decision 27).

Steps 1 to 3 and the env file reader are in `core.config`. Steps 4 to 6 are in `core.config.mongo`. Steps 7 to 10 are in `core.secrets.keys`. The setting registry is in `core.settings`. The launcher and the completion runner are in `core.setup`.

## 5. Deployment view

### 5.1 The deployment shapes

The 2 deployment shapes, monolith and distributed, are equal. Each shape must operate at all times. Core finds the shape at runtime. The shape is not a build variant and not a configuration property. One `./gradlew build` of one commit makes the monolith jar alone or the 2 jars, with the same version.

| Shape | Artifacts | Transport |
|---|---|---|
| **Monolith**, small installations | `oc-app.jar` (`:core:bootJar`) | `local`. Core selects it automatically when no broker is set. The Execution Dispatcher gives the job message to the engine in the same process, as the bytes that a broker gets (decision 73). No infrastructure other than MongoDB is necessary. |
| **Distributed**, large installations | `oc-app.jar` and N × `oc-worker.jar` | `amqp`. Core selects it automatically when a broker connection is set. The broker connection is a runtime setting in the database. An administrator sets it through the UI or the API. Core applies it without a restart. The Execution Dispatcher publishes **self-contained jobs** to the broker (RabbitMQ or another AMQP broker). A job has the workflow snapshot, the credentials, and the global variables. It is encrypted on the broker. Workers get the jobs with at-least-once delivery, and a job that the broker delivers a second time does not start (decision 73). They publish the reports of a run as events. |
| **Custom**, special environments | the same as distributed | `custom`. A transport SPI implementation from the user on the classpath replaces the automatic detection (Kafka, SQS, and others). |

There is **no HTTP dispatch path**, on purpose (decision 4). Workers read from the broker. They are not servers. The worker has an HTTP port (9091), but core does not dispatch through it. The reports of a run go to the frontend on this path: broker events, then the log collector in core, then the read API of the runs (decision 75). A browser connects only to core.

This is why the engine is a library. The same execution code compiles into the 2 applications. Thus local and brokered execution cannot become different. One rule keeps this true: execution features go to `execution`, and transport contracts go to `common`. They do not go directly to `core` or to `worker`.

### 5.2 Deployment modes

The deployment mode is the second axis. It is a bootstrap value in the yml file, `opencelium.deployment-mode`:

- `self-host`: one tenant, the default. A self-hosted installation has exactly one tenant.
- `cloud`: many tenants behind the Service Portal (decision 11). The scripts run in a separate script service (decision 80).

**Tenancy and deployment shape are independent.** Each shape can operate with one tenant (self-hosted) or with many tenants (cloud, decision 11). The tenant ID travels in the job messages and in the events. Thus the transports and the workers do not have to know about tenants.

### 5.3 Transport detection rules

The rules (decision 4):

- A broker that is set but not reachable causes a **visible dispatch error**. Core does not change to `local` without a message. The admin status API shows the broker health.
- A change to `amqp` at runtime applies to new dispatches only. Local executions that are in progress complete in the same process.
- A test run uses the transport of each other run. Thus it tests the network of the real run (decision 75).
- Workers read the broker address from the environment or from the yml file. They have no database and no UI. A move to a different broker thus also means a new deployment of the workers.

## 6. Cross-cutting concepts

### 6.1 Domain model

The terms are in the [glossary](#8-glossary). The project keeps the OpenCelium vocabulary on purpose. The domain terms carry team knowledge. Only the legacy code is not permitted (decision 6).

**Node types.** A workflow has 6 types of nodes (decision 61):

- **Connector-operation node**: one request with a configured connector. The node holds the full request, and the invoker only helps the workflow editor to fill it (decision 62). A placeholder in an expression of the node is the 1 comparison with the invoker: it must name a public item (decision 68).
- **Raw request node**: a request without an invoker and without a connector. The user specifies the target, the headers, and the body directly. HTTP(S) is the first protocol. The design permits other protocols as plug-ins.
- **Script node**: JavaScript code with a list of its inputs. It runs in a sandbox and gives its result to later nodes (decision 80).
- **IF node**: a decision. The data goes to one branch or to the other branch.
- **LOOP node**: the same steps for each item of a collection. The rounds can execute at the same time.
- **Parallel node**: 2 or more branches that execute at the same time.

**Expressions.** An OCEL expression is the condition of an IF node, the items of a LOOP node, or a value in a request (decision 61). 1 building block of `execution` reads each expression, and the calculation asks 1 contract for each value (decision 68).

**Settings of a workflow.** A workflow has settings outside its draft, for example its time zone and its longest run time. Installation settings limit them ([workflows-settings spec](specs/workflows-settings/spec.md)).

**Workflow graph rules.** An OpenCelium user builds a workflow as an order of nodes with nested lists, without edges (decision 61). The order gives a true DAG, not a chain, and the flow of the engine walks through it (decision 72):

- **One or more start nodes.** A workflow starts at the first entry of its order. A Parallel node as the first entry gives more than one start node. All start nodes become active when the workflow starts.
- **Fan-out and parallel paths.** The branches of a Parallel node execute at the same time. Example: data from one API goes to 4 different APIs at the same time. The entry after the Parallel node is the AND-join: it waits for all branches. A Parallel node without an entry after it has no join, and each branch goes to its own end.
- **More than one connector.** The nodes of one workflow can belong to different connectors. Each engine process obeys the limits of each connector for its own requests. Thus a connector with limits does not overload its target API through the parallel execution of that process.
- **Parallel LOOP.** The rounds of a LOOP can execute at the same time. The number of rounds at the same time is a field of each LOOP node. When a round ends, the next round starts. The limits of each connector also apply.
- **Raw request node.** The node has its own target, headers, and body, with OCEL templates. It does not depend on an invoker or on a connector. HTTP(S) is the first protocol. The Request Builder permits other protocols. The credential of the node is a secret global variable in a header, and a save accepts it only with an address of that secret (decision 64).

### 6.2 Transport SPI and events

The dispatch goes through a **transport SPI** with plug-in implementations: `local`, `amqp`, and `custom` (decision 4). The shapes and the detection rules are in [5. Deployment view](#5-deployment-view).

**Events from the worker to core.** One pipe carries all event families:

- the **reports** of a run, in blocks: the steps, the states and the results (decision 75)
- **variable updates**: global variables that a workflow writes during the execution. Workers do not write to MongoDB. The update travels as an event, and core writes it to the database.
- worker **heartbeat and registration**: dynamic membership, shown in the admin status view
- **audit events**

A new requirement extends this vocabulary. It does not open a second channel next to the transport.

**Messages from core to the engine.** Core sends 3 kinds of messages: the job message of a run, the stop of a run, and the heartbeat of core (decisions 73, 74). During a run, the engine asks core for nothing.

### 6.3 Tenancy

The tenant context is a basic part of the design (decision 11). The tenant ID is in 4 places: the principal, each tenant document, each self-contained job message, and each event that a worker publishes. The persistence and API layers enforce the isolation. The transports do not know about tenants. The engine uses the tenant ID of a job message only for its folders, its reports and the limits of its connectors (decision 74).

In `self-host` mode there is exactly one tenant, with one static MongoDB connection at the start. In `cloud` mode core keeps a **system database** with the **tenant catalog**: tenant ID, cluster, database name, status, and the connection credential. Scheduled and triggered executions find the tenant purely from the catalog. Thus they execute with nobody logged in, and they survive restarts. The details are in decision 11.

**The current tenant** is the tenant for which a request or a background task runs (decision 15). Only the tenant runner binds it, for 1 task, in a scoped value. The request filter gives the tenant runner the tenant ID of the authenticated principal, from the principal contract. A background task gives the tenant runner the tenant ID of the record that starts the task. The task decorator carries the bound tenant to a task on another thread. In the self-host mode the same path binds `self-host-tenant`.

A **tenant document** belongs to exactly 1 tenant and holds its ID in the field `tenantId`. The tenant-document access of `core.tenant` is the 1 path from a repository to its tenant documents. It applies the tenant limit to each operation, and an operation without a current tenant stops. The **data of the installation** belongs to no tenant (decision 20). Examples are the tenant catalog, the system DEK, the signing key, the installation settings, the secrets of the installation, the list of the tenants with waiting runs, the earliest next time of each tenant (`schedule_times`), and the tenant of each webhook key (decision 84).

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

**The 5 exceptions.** The setup response of TOTP shows a new TOTP secret 1 time, and the confirm response shows the new recovery codes 1 time. No other response shows them (decision 34). The response to the make of an OpenCelium user and to a password reset shows a generated password 1 time (decision 57). An accepted address of a connector can show a text that became a secret after the acceptance (decision 50). The response that gives a webhook a new access key shows it 1 time, and core keeps only a hash of it ([workflows-webhooks spec](specs/workflows-webhooks/spec.md)). The response that gives a webhook a signature key that core made shows it 1 time ([workflows-webhooks-signed spec](specs/workflows-webhooks-signed/spec.md)).

**3. Not 1 and not 2?** Then: **runtime setting (database).**

A runtime setting is declared in the code. A feature declares a setting definition in its own package: the setting key, the type, the default value, and the rule for a valid value. The setting registry collects the setting definitions at the start (decision 24).

The `settings` collection holds **only the values that are different from the defaults**, in 1 document for the installation settings. A setting without a field in the document has the default of the code. Thus a new installation has no document and a complete configuration. A reset removes the field of the setting, and the default applies again. 1 change of more than 1 setting is 1 update of the document, so it changes all the settings or none.

The `tenant_settings` collection has the same form for the tenant settings (decision 51). It holds 1 tenant document for each tenant, with only the values that are different from the defaults. A tenant without a document has the defaults of the code. 1 change gives the settings of 1 owner only, so it is 1 update of 1 document.

Code reads a setting only through the settings service. The API changes a setting through `GET/PATCH /api/settings`. Unknown keys and invalid values are not accepted. A component subscribes to the change notifications of the settings service. It does not read a value one time at the start. This is what makes a change effective without a restart.

**The 2 owners.** A setting and a secret belong to the installation or to 1 tenant (decision 20). An installation setting applies to the whole installation. It is data of the installation, in the `settings` collection of the database that the yml file names. A tenant setting applies to 1 tenant, and it is in 1 tenant document of the `tenant_settings` collection, in the database of that tenant (decision 51). Each setting definition names the owner of its setting, and the setting registry tells it. A secret of a tenant setting is a secret of that tenant.

The settings API gives the settings of the 2 owners. The rule "installation admin" permits a read and a change of the installation settings (decision 22). The rule "tenant admin" permits a read and a change of the tenant settings of the current tenant (decisions 41, 51). The 2 rules read the stored sender (decision 66). A change gives the settings of 1 owner only.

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
| Time zone of the workflows of a tenant | 3 | Runtime setting (tenant setting `workflows.time-zone`, [workflows-settings spec](specs/workflows-settings/spec.md)) |
| Pause of all schedules of a tenant | 3 | Runtime setting (tenant setting `workflows.schedules-paused`, [workflows-schedules-pause spec](specs/workflows-schedules-pause/spec.md)) |
| Admin limits of a workflow: the longest run time, the permitted full log and the number of full logs | 3 | Runtime setting (installation setting, [workflows-settings spec](specs/workflows-settings/spec.md)) |
| Connector credentials | 2 | Secret |
| Value of a secret global variable | 2 | Secret of the tenant (decision 64) |
| Limits of the start of a run: the longest wait and the size of 1 job message | 3 | Runtime setting (installation setting, [workflows-run-start spec](specs/workflows-run-start/spec.md)) |
| Limits of the runs: the open runs of 1 core process and of 1 tenant, and the waiting runs of 1 tenant and of 1 workflow | 3 | Runtime setting (installation setting, [workflows-run-limits spec](specs/workflows-run-limits/spec.md)) |
| Limits of the execution data: the size of a body, and the time and the memory of the evaluation of a path | 3 | Runtime setting (installation setting, decision 69) |
| Limits of the calculation of an expression: the memory of the values and the time of 1 calculation | 3 | Runtime setting (installation setting, decision 71) |
| Limits of 1 script in a run: its time and its memory | 3 | Runtime setting (installation setting, [workflows-scripts-run spec](specs/workflows-scripts-run/spec.md)) |
| Limit of the pages of 1 node | 3 | Runtime setting (installation setting, decision 76) |
| Limit of the body of a call of a webhook | 3 | Runtime setting (installation setting `webhooks.max-body-size-mb`, [workflows-webhooks spec](specs/workflows-webhooks/spec.md)) |

The broker connection is the most important example of a value with 2 parts. Its plain parts are a runtime setting (question 3). Its password is a secret (question 2) that the setting refers to. This is what makes the transport (decision 4) settable from the UI without a restart. There is **no transport property** (decision 4). Core finds the transport from the broker setting. Thus the broker setting and the selected transport always agree. Workers are the one exception to database settings. They have no database and no UI, so they read the broker address from the environment or from the yml file.

The procedure to add a new value is in [CONTRIBUTING.md, section 8.1](../CONTRIBUTING.md#81-how-to-add-a-configuration-value).

### 6.5 Secrets and keys

Secrets use envelope encryption with 2 key layers (decision 14). One **root key** for each installation encrypts only DEKs. Its self-hosted name is the master key. One **DEK** for each tenant encrypts the secrets of that tenant (AES-256-GCM, a new IV for each secret). It also encrypts the start data of each run that waits after a call of a webhook. The root key is outside each database. Core finds it at the start, from the environment, from a key file, or from the data directory. A DEK is kept wrapped in the database of its tenant.

Each installation has 1 **system DEK** from the first start, in the 2 deployment modes. The system DEK is kept wrapped in the database that the yml file names. This is the system database in the cloud mode and the 1 database in the self-host mode. The system DEK encrypts the **signing key** of the tokens of core (decision 17). The rules and the guards are in decisions 14 and 17.

The system DEK also encrypts the **secrets of the installation**, for example the broker password (decision 20). The secret storage keeps the secrets of the installation in the `secrets` collection of the database that the yml file names (decision 24).

Core makes 1 **key of a run** for each run. This key encrypts the secrets of the run for the engine, and the engine encrypts its working files with it (decisions 73, 74). Core signs each job message with the private key of its own key pair, and the engine examines the signature with the public key. The system DEK encrypts this private key and the private key of the engine of the monolith (decision 77). The 2 key pairs are in the `job_message_keys` collection of the database that the yml file names. They use X25519 and Ed25519 (decision 79).

Core makes the DEK of a tenant at the first secret or at the first start data of that tenant (decision 14). The wrapped DEK of a tenant is a tenant document of the `keys` collection. Each secret of a tenant is a tenant document of the `tenant_secrets` collection (decision 33). The start data of a waiting run is a tenant document of the `run_start_data` collection. In the self-host mode, the `keys` collection of the 1 database holds the wrapped DEKs of the 2 owners. For example, the TOTP secret and the recovery codes of a local OpenCelium user are secrets of the tenant (decision 34).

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

- **How to set the server.** Use `spring.mongodb.uri`, or Boot's host-style properties (`spring.mongodb.host`, `port`, `username`, …). Do not use the 2 together. If the 2 are set, core stops with an error that names the properties. Options that the excluded auto-configuration applied are not accepted: `spring.mongodb.ssl.*` and `spring.mongodb.representation.uuid`. The error names the URI option to use instead. Boot 4 does not read the Boot 3 property `spring.data.mongodb.uri`. If it is set, core writes a warning to the log that points to `spring.mongodb.uri`. The URI option `proxyPassword` is not accepted, because the MongoDB Java driver 5.8 writes it to the log in plaintext. A database login in `spring.mongodb.host` or `spring.mongodb.additional-hosts` is not accepted, because Boot does not percent-encode it. Use `spring.mongodb.username` and `spring.mongodb.password` for the database login.
- **Guard 1: no silent default.** In self-hosted mode core uses the documented default `mongodb://localhost:27017/opencelium` when nothing is set. It writes one log line that names the default (the zero-configuration first start). In cloud mode the server is mandatory. If it is not set, core stops and names the property.
- **Guard 2: an immediate ping in the 2 modes.** The driver connects only at the first use. Without the ping, an unreachable server shows as a driver timeout approximately 30 s into the first use. Thus core pings the server at the start, with a 5 s timeout. The check also lists the collections of the database. Thus a wrong login, or no login where one is necessary, also stops the start. If the server is not reachable, core stops with a clear error and a list of options.
- **Log safety.** All connection strings in logs and error messages are masked. The password and the secret option values become `****`.
- **The yml client is for the system scope only.** In cloud mode no tenant document goes through it. Tenant data flows only through the clients that the catalog specifies.

### 6.7 Authentication and authorization

**Authentication** is a plug-in strategy (decision 10). It produces a principal: identity, tenant, and group or claim mappings. The available strategies depend on the deployment mode. Self-hosted: local credentials, LDAP, and OIDC. Cloud: only the Service Portal. In the 2 modes core issues its own 2 tokens after a login (decision 18):

- The **session JWT** expires after a short time. Each request to a protected endpoint carries it. In the self-host mode, core also reads the OpenCelium user for each of these requests (decision 85).
- The **refresh token** gives a new session JWT and a new refresh token. A logout with it ends the session.

Core signs the 2 tokens with the signing key of the installation (decision 17). IdP and portal tokens do not reach the frontend. After a redirect login, the HTTP client exchanges a login code for the 2 tokens (decision 28). The sequence diagrams of the login flows are in [docs/security/README.md](security/README.md). The diagrams of the 2 redirect logins show the exchange of the login code. The diagram of the local login shows the TOTP step.

**Authorization** is RBAC and per-resource ACLs (decision 7). It uses the principal. Security filters have no permission logic. The main chain only asks the access control if the OpenCelium user is locked or deleted (decision 85). Enforcement is in core: for the API access, and before each run for the connectors and the global variables of the workflow (decision 73). At a run, the engine examines the place and the address of each secret. A run uses the access levels of the owner of the workflow on its connectors and on the global variables of its nodes. For a global variable in a value of a connector, the access level of the connector owner counts (decision 70). A run does not start for a locked owner or for a locked sender. The rules for the sender of a start also apply to the sender of a stop. A later change of an access level or a later lock stops no open run ([workflows-run-start spec](specs/workflows-run-start/spec.md)).

### 6.8 Test concept

A test is in the module of the code that it tests. But not each module gets each type of test:

| Module | Unit | Slice | Full application | Why |
|---|---|---|---|---|
| `common` | ✅ only | — | — | A plain data model. There is nothing to slice and nothing to boot. |
| `execution` | ✅ only | — | — | A library without an application to start. The engine, IF, and LOOP are tested with `new` and Mockito. External APIs are mocked at the Spring RestClient interface. The tests of the flow let the branches and the rounds end in controlled orders, also in the worst orders. Examples: the right branch before the left branch, or a failure in the middle of a join. The threads and the clock are always injected. If `@SpringBootTest` seems necessary here, the code is in the wrong module. |
| `core` | ✅ | ✅ | ✅ | The full application. Unit tests for the services. `@WebMvcTest` and `@JsonTest` slices. Each test that touches MongoDB is a full `@SpringBootTest` against a real MongoDB. The 1 exception is the code that runs before Spring, for example the wizard and the start ping: its tests use the real MongoDB without a Spring context. Do not use `@DataMongoTest`: the core application excludes the Mongo auto-configuration of Boot and uses its own Mongo configuration, and slices ignore that exclusion. Such a test passes against the wrong client. |
| `worker` | ✅ | ✅ | ✅ | The same types as core, but much fewer tests. The worker is only a thin shell for the engine. |

**The 1 exception.** The tests of the request client of `execution`, the tests of the run of the authentication steps, the tests of the action of a node, the tests of a stop during the wait before a next try, the full-application tests of the connector test and the full-application tests of a run send real HTTP requests to WireMock on the loopback address. A mock of Spring RestClient gives no real time limit, no real TLS connection and no real redirect (decision 49). The run of the authentication steps sends each request through the request client, so its tests also use WireMock. WireMock is a test dependency with a pinned version.

**The test proxy.** The tests of a request through a proxy also use a test proxy on the loopback address. It forwards an `http` request, opens a tunnel for `CONNECT`, records the header `Proxy-Authorization` and can refuse a request. It is in the test fixtures of `execution`, so the tests of core use the same fake (decision 52).

The mechanics of the MongoDB tests, the test helpers, and the commands are in [CONTRIBUTING.md, section 9](../CONTRIBUTING.md#9-testing).

The intended result: most product logic (the flow, IF, LOOP, data mapping) is in the 2 unit-only modules. Thus most tests take milliseconds. The slow `@SpringBootTest` suite stays small. It answers one question: do the API, MongoDB, and the engine operate together? In the distributed shape the question extends to core, the broker, and the worker.

### 6.9 Build checks

ArchUnit rules make these rules build failures. Decisions 21, 22, 25, 29, 33, 34, 37, 49, 51, 68, 73 and 80 give the limits of the rules.

1. No class uses `@Value`.
2. Only `core.secrets` and `execution.secrets` use key material for cryptography (decisions 21, 73). Only `core.secrets` calculates a TOTP code with a TOTP secret (decision 34).
3. A `@Document` class has no plaintext field with a secret word in its name (decision 25).
4. Only the settings service reads and writes the `settings` collection and the `tenant_settings` collection (decision 51).
5. A class reads and writes a tenant document only through the tenant-document access of `core.tenant` (decisions 15, 25).
6. An endpoint method takes each request header by its name, never all headers or the full request, and never the header `Authorization` or `Cookie`. The full request is an entity with the headers and the body, not the servlet request. Spring writes each argument to the log at the level TRACE, and the header `Authorization` holds the session JWT.
7. Only `core.authz` examines a role of the sender of a request (decision 22). An endpoint names a permission rule of `core.authz`. A security filter chain has no rule for a role. Only `core.auth.session` can also read these roles: it writes them into the session JWT and shows them to their OpenCelium user. The roles of a stored OpenCelium user are outside the rule, because the user management reads and changes them.
8. Only the package `execution.request` makes an HTTP client or opens a URL (decision 49). A different client sends a request without the check of the accepted addresses, the proxy and the limits (decisions 50, 52). The OIDC client of `core.auth.oidc` is outside the rule, because it calls the IdP of a setting.
9. In `execution`, only `execution.path` uses the library Jayway JsonPath. Its filter `=~` runs a regular expression without a time limit, and `execution.path` refuses that filter (decision 37).
10. In `execution`, a static field holds each regular expression of the JDK, and its text is fixed. No method and no function makes one from a text of a workflow or of an invoker, because it can run without an end. The patterns of OCEL use the library RE2/J (decision 68).
11. Only `execution.script.quickjs` uses the libraries QuickJS4J and Endive. A different class can start a sandbox without the limits of a script. Only `core.config.script` makes the script engine with QuickJS, because only the deployment mode tells if QuickJS is permitted (decision 80).

Rules 1 and 2 apply to each module. Rules 3 to 5 apply to `core` only, because only `core` has a database. Rules 6 and 7 apply to `core` only, because only `core` has a REST API. Rules 8 and 11 apply to `core`, `execution` and `worker`. Rules 9 and 10 apply to `execution` only, because the engine reads the paths and calculates the expressions there.

The rule for the tenant documents does not apply to the data of the installation (decision 20). These building blocks are outside the rule:

- the tenant-document access of `core.tenant`
- the MongoDB connection of `core.config.mongo`: the client, the client factory, and the start-up ping. They read no document.
- the data of the installation:
  - the repository of the installation settings of `core.settings`
  - the part of the secret storage of `core.secrets` that keeps the secrets of the installation
  - the part of the DEK access of `core.secrets.keys` that keeps the system DEK
  - the part of `core.secrets.keys` that keeps the 2 key pairs of the job messages
  - the part of `core.dispatch` that keeps the list of the tenants with waiting runs
  - the part of `core.trigger.due` that keeps the earliest next time of each tenant (`schedule_times`)
  - the part of `core.trigger.webhook` that keeps the tenant of each webhook key (`webhook_tenants`)

The parts that keep the secrets and the DEK of a tenant are in the rule (decision 33). The repository of the tenant settings of `core.settings` is also in the rule (decision 51).

The index operations are also outside the rule. The tenant-document access makes the indexes of a tenant collection (decision 83), and a feature makes the indexes of its data of the installation.

The rule for the tenant documents has 3 exceptions. They are operations of the start of core:

- The wizard runs before Spring, with its own MongoDB client. Each read and each write of the wizard is outside the tenant-document access.
- The completion runner of the wizard reads the admin marker by its document ID, which is the tenant ID. It deletes the marker after the admin exists (decision 27).
- The start checks of the root key read the `keys` collection of the database that the yml file names, without a tenant (decision 14). The signing-key loader reads and writes only the system DEK and the signing key there. The key-pair loader reads and writes only the 2 key pairs of the job messages there. They are data of the installation, not tenant documents (decisions 17, 77).

A test of `core` reads the OpenAPI document (decision 43). These are also build failures:

- An endpoint is not in the OpenAPI document.
- An endpoint group, an endpoint, a parameter, a body field or a status code has no description.
- An endpoint has no endpoint group, no summary or no token in the OpenAPI document.

Spring Modulith examines the boundaries of the feature packages of `core` (decision 36). These are also build failures:

- The features make a dependency cycle.
- A feature uses a type of a sub-package of another feature, and the type is not a published type.
- A feature uses a feature that its feature declaration does not name.
- A feature declaration names a group of types of `core.secrets` that is for another feature. The token signature is only for `core.auth`. The root-key operations are only for `core.setup`. The seal of a job message and the encryption of the start data are only for `core.dispatch`.

## 7. Architecture decisions

The decisions are recorded so that they are not discussed again without a reason. Each decision can be changed, on purpose. The numbers do not change and are not used again.

A decision gets a record only when these 3 points are true:

1. It is a choice between 2 or more options, and the record names each rejected option.
2. More than 1 feature must follow it, or each later feature must follow it.
3. The code does not show the reason, and the reason does not belong to the spec of 1 feature.

Each other decision goes into the spec or the plan of its feature. A record has 150 words or less, with its title: the choice, the reason, the rejected options and the accepted risks. It does not describe the behaviour of 1 feature.

When a choice changes, correct its record in place: the old choice becomes a rejected option, and the number stays. Only when another record takes over the whole subject, write the number of that record in it. When a spec changes a sentence of an older record, the same pull request corrects that sentence and adds no record.

Each record has its own file in the folder [`decisions/`](decisions/) and a row in this table. A new record gets the next number.

| No. | Decision |
| --- | --- |
| 1 | [Modular monolith, not microservices](decisions/001-modular-monolith-not-microservices.md) |
| 2 | [The deployment shape is decided at runtime, not a build variant](decisions/002-deployment-shape-decided-runtime-not-build.md) |
| 3 | [The engine is a library. The applications are thin hosts](decisions/003-engine-library.md) |
| 4 | [Dispatch through a transport SPI with plug-ins: `local \| amqp \| custom`](decisions/004-dispatch-through-transport-spi-plug-ins.md) |
| 5 | [Tests are in the package of the code that they test](decisions/005-tests-package-code-they-test.md) |
| 6 | [A rewrite from zero](decisions/006-rewrite-zero.md) |
| 7 | [Platform-wide access control: RBAC and ACLs for each resource](decisions/007-platform-wide-access-control.md) |
| 8 | [Promise-based (dataflow) execution](decisions/008-promise-based-dataflow-execution.md) |
| 9 | [Workers are fully isolated and have no state](decisions/009-workers-fully-isolated-no-state.md) |
| 10 | [Authentication is a plug-in strategy, separate from authorization](decisions/010-authentication-plug-strategy-separate-authorization.md) |
| 11 | [The tenant context is a basic part of the design. In cloud mode, core keeps a system database with a tenant catalog](decisions/011-tenant-context-basic-part-design.md) |
| 12 | [Executions have checkpoints. The promise graph can be rebuilt](decisions/012-executions-checkpoints.md) |
| 13 | [Configuration is in 2 places: the yml file or the database](decisions/013-configuration-2-places.md) |
| 14 | [Envelope encryption: one root key for each installation, one DEK for each tenant](decisions/014-envelope-encryption.md) |
| 15 | [One current tenant for each request and for each background task. Only the tenant runner binds it, in a scoped value](decisions/015-one-current-tenant-request-background-task.md) |
| 16 | [The repositories are in the package of their feature, on the tenant-document access](decisions/016-repositories-package-their-feature-tenant-document.md) |
| 17 | [Core signs its tokens with 1 signing key for each installation. The system DEK encrypts the signing key, and the key has its own collection](decisions/017-core-signs-tokens-1-signing-key.md) |
| 18 | [A session has 2 signed tokens: a session JWT and a refresh token. Core keeps 1 session record for each session, as a tenant document](decisions/018-session-2-signed-tokens.md) |
| 19 | [An error response of the REST API has the problem-details form with an error code. Each path of the REST API starts with `/api`](decisions/019-error-response-rest-api-problem-details.md) |
| 20 | [A setting and a secret belong to the installation or to 1 tenant. The system DEK encrypts the secrets of the installation](decisions/020-setting-secret-belong-installation-1-tenant.md) |
| 21 | [The cryptography rule of the build applies to key material. A password hash and a random value that is not a key are outside the rule](decisions/021-cryptography-rule-build-applies-key-material.md) |
| 22 | [Core examines a permission in 1 place, the access control. The roles of a session JWT are authorities for it](decisions/022-core-examines-permission-1-place-access.md) |
| 23 | [1 handler writes the response to each refused permission. An error response can have more fields than `code`](decisions/023-1-handler-writes-response-refused-permission.md) |
| 24 | [Core keeps the installation settings in 1 document, and each secret of the installation in 1 document of the `secrets` collection. A secret reference names the owner and the secret ID](decisions/024-core-keeps-installation-settings-1-document.md) |
| 25 | [The build rule for the secret fields examines the name and the type of a field. The build rule for the tenant documents examines each read and each write of a collection](decisions/025-build-rule-secret-fields-examines-name.md) |
| 26 | [A bootstrap secret is in an env file next to the yml file. The yml file holds only a placeholder, and the environment of the process has priority over the 2 files](decisions/026-bootstrap-secret-env-file-next-yml.md) |
| 27 | [Core makes the first admin of a self-host installation at the start. The admin marker gives the admin username of the wizard to the first start](decisions/027-core-makes-first-admin-self-host.md) |
| 28 | [A redirect login gives the frontend a login code, a signed token of a third type. The HTTP client exchanges the login code for the 2 tokens of the session](decisions/028-redirect-login-gives-frontend-login-code.md) |
| 29 | [Core keeps 1 login record for each OIDC login, as a tenant document. A public key of an IdP is not key material](decisions/029-core-keeps-1-login-record-oidc.md) |
| 30 | [A setting can hold a list of items, and each item can hold 1 secret. The settings document keeps the list in 1 field, with a secret reference in each item](decisions/030-setting-can-hold-list-items-item.md) |
| 31 | [A field of an item can hold a list of texts, and a field can have a default. The address of a secret can be a list of texts](decisions/031-field-item-can-hold-list-texts.md) |
| 32 | [The rule of a feature can send the secret of a change to the address of that secret, before the change applies. Each request of the rule has a time limit](decisions/032-rule-feature-can-send-secret-change.md) |
| 33 | [Core keeps each secret of a tenant in 1 document of the `tenant_secrets` collection, as a tenant document. The wrapped DEK of a tenant is a tenant document of the `keys` collection](decisions/033-core-keeps-secret-tenant-1-document.md) |
| 34 | [A TOTP secret and each recovery code are secrets of the tenant. Only `core.secrets` calculates a TOTP code, and 1 response shows each of these secrets 1 time](decisions/034-totp-secret-recovery-code-secrets-tenant.md) |
| 35 | [Core keeps 1 challenge record for each TOTP challenge, as a tenant document. The user document holds the wrong-code count for the TOTP block](decisions/035-core-keeps-1-challenge-record-totp.md) |
| 36 | [Each feature package of core names the features that it can use, and Spring Modulith examines these boundaries in the build](decisions/036-feature-package-core-names-features-can.md) |
| 37 | [The invoker format has 1 model in `common`, with an XML form for the invoker files and a JSON form for the REST API. 1 building block of `execution` reads each path of an invoker](decisions/037-invoker-format-1-model-common-xml.md) |
| 38 | [The values of an invoker go through the config, and the step references give the order of the authentication steps. A step reference is a second form next to the placeholder](decisions/038-values-invoker-go-through-config-step.md) |
| 39 | [Paging is a part of the execution of 1 operation in the engine. The engine sends the page requests in sequence and gives 1 response](decisions/039-paging-part-execution-1-operation-engine.md) |
| 40 | [Each resource with an ACL has a revision number. A change must give the revision number that the HTTP client read, and core keeps the change only when the stored revision number is the same](decisions/040-resource-acl-revision-number.md) |
| 41 | [Each resource with an ACL holds its owner and its ACL entries in its document. The access control gives the access rule in 2 forms, and the rule "tenant admin" gives Admin on each resource of a tenant](decisions/041-resource-acl-holds-owner-acl-entries.md) |
| 42 | [Core keeps each icon as 1 tenant document of the `icons` collection. 1 icon endpoint gives the icons of each kind of subject, and the feature of each kind gives the access rule](decisions/042-core-keeps-icon-1-tenant-document.md) |
| 43 | [Core makes its OpenAPI document from the code of its endpoints. A bootstrap property turns the API documentation on, and the API documentation is then open](decisions/043-core-makes-openapi-document-code-endpoints.md) |
| 44 | [The connector feature reads the items of an invoker through the published types of 1 sub-package of the invoker feature. The read of a connector gets the items of its invoker also without an access level on that invoker](decisions/044-connector-feature-reads-items-invoker-through.md) |
| 45 | [Each value of a protected item of a connector is 1 secret of the tenant. A make keeps the secrets before it writes the connector document, and core deletes them when the database refuses that write](decisions/045-value-protected-item-connector-1-secret.md) |
| 46 | [A change of the values of a connector keeps each new secret, then writes the connector document, then deletes each replaced secret. A change of a value by an OpenCelium user who is not the owner must give each kept credential again](decisions/046-change-values-connector-keeps-new-secret.md) |
| 47 | [Core does not delete an invoker that a connector uses. The invoker feature declares the contract for this check, and the connector feature implements it](decisions/047-core-does-not-delete-invoker-connector.md) |
| 48 | [A connector accepts the 5 access levels of decision 41. Execute permits the use of a connector without a change](decisions/048-connector-accepts-5-access-levels-decision.md) |
| 49 | [Core sends a connector test itself, with the Request Builder and the request client of `execution`. Core keeps the result in the connector document, and that write keeps the revision number](decisions/049-core-sends-connector-test-itself-request.md) |
| 50 | [A connector keeps its accepted addresses. The Request Builder gives the address of each request, and a new accepted address is a change of a value](decisions/050-connector-keeps-accepted-addresses.md) |
| 51 | [Core keeps the tenant settings of a tenant in 1 tenant document of the `tenant_settings` collection. 1 settings service keeps the settings of the 2 owners, and a change gives the settings of 1 owner only](decisions/051-core-keeps-tenant-settings-tenant-1.md) |
| 52 | [A tenant has 1 global proxy, and each connector uses it, its own proxy or no proxy. The request client selects the proxy for the host of each request, and it uses Apache HttpClient](decisions/052-tenant-1-global-proxy-connector-uses.md) |
| 53 | [1 building block of `execution` sends the authentication steps of a request. It asks 1 contract for the kept values, and core implements that contract](decisions/053-1-building-block-execution-sends-authentication.md) |
| 54 | [Core keeps the connector session in the connector document, and each kept value is 1 secret of the tenant. A write of the connector session keeps the revision number](decisions/054-core-keeps-connector-session-connector-document.md) |
| 55 | [Core has 2 fixed roles, `ADMIN` and `MEMBER`. The rule "member" permits the make of a resource, and a role gives no access level](decisions/055-core-2-fixed-roles-admin-member.md) |
| 56 | [A lock and a new password end the sessions of an OpenCelium user. A permission rule with the stored sender reads the sender from the database](decisions/056-lock-new-password-end-sessions-opencelium.md) |
| 57 | [The response to the make of an OpenCelium user and to a password reset shows the generated password 1 time. Core keeps only the password hash](decisions/057-response-make-opencelium-user-password-reset.md) |
| 58 | [A field of an item of a list setting can hold a list of sub-items. Each sub-item has text fields with fixed names](decisions/058-field-item-list-setting-can-hold.md) |
| 59 | [With role mapping, the login strategy calculates the roles of a login from the groups, and the user feature writes them. An admin cannot change the roles of a mapped OpenCelium user, and the user feature declares the contract for this check](decisions/059-role-mapping-login-strategy-calculates-roles.md) |
| 60 | [The delete of an OpenCelium user moves its resources to a new owner through 1 contract of the user feature. The first write of a delete puts a delete mark on the user document](decisions/060-delete-opencelium-user-moves-resources-new.md) |
| 61 | [A workflow keeps its nodes by alias and their order as nested lists, without edges. The engine makes the promise graph from the order and the references](decisions/061-workflow-keeps-nodes-alias-order-nested.md) |
| 62 | [A workflow is independent of the invoker. A save examines Execute on the connector of each new node and each changed node](decisions/062-workflow-independent-invoker-save-examines-execute.md) |
| 63 | [A global variable is a resource with an ACL, and its name is unique in its tenant. Core keeps each global variable as 1 tenant document of the `global_variables` collection](decisions/063-global-variable-resource-acl-name-unique.md) |
| 64 | [The value of a secret global variable is 1 secret of the tenant, and the global variable holds the addresses of that secret. A save of a workflow accepts a secret global variable only in a header of a raw request node](decisions/064-value-secret-global-variable-1-secret.md) |
| 65 | [The check of a workflow reads the facts of a global variable through 1 published operation of the variables feature. Core does not delete a global variable that a workflow uses, and the workflow feature implements the contract for this check](decisions/065-check-workflow-reads-facts-global-variable.md) |
| 66 | [The 2 rules of the settings API read the stored sender](decisions/066-2-rules-settings-api-read-stored-sender.md) |
| 67 | [The ACL entries and the write of an OpenCelium user need the stored sender](decisions/067-acl-entries-write-opencelium-user-need.md) |
| 68 | [1 building block of `execution` reads each OCEL expression, and 1 contract gives OCEL each value of a run. A placeholder in an expression names a public item of the connector of its node](decisions/068-1-building-block-execution-reads-ocel-expression.md) |
| 69 | [1 building block of `execution` keeps the execution data of 1 run and implements the contract of the values. The execution data stays in memory only while a process executes the run](decisions/069-1-building-block-execution-keeps-execution-data.md) |
| 70 | [A workflow accepts the 5 access levels of decision 41, and a run uses the access levels of the owner of the workflow. A change of the nodes by another OpenCelium user needs Execute on each connector and each global variable of the workflow](decisions/070-workflow-accepts-5-access-levels-decision.md) |
| 71 | [2 installation settings limit the calculation of 1 OCEL expression. The calculation accepts a value with the secret mark only in an operation that copies it](decisions/071-2-installation-settings-limit-calculation-ocel-expression.md) |
| 72 | [The flow of the engine walks through the order of a workflow, on virtual threads. 1 stop procedure applies to each reason, and it interrupts no open request](decisions/072-flow-walks-through-order-workflow-virtual.md) |
| 73 | [Core gives the engine 1 job message for each run, and the engine asks core for nothing during the run. A job message that the broker delivers a second time does not start](decisions/073-core-gives-engine-1-job-message.md) |
| 74 | [The engine keeps the working files of its open runs, and a run continues in the same process after a restart. A run has no pause](decisions/074-engine-keeps-working-files-open-runs.md) |
| 75 | [The engine masks each report and writes the run log during the run. Core stores the run log in the database of the tenant, and the browser pulls the live data](decisions/075-engine-masks-reports-writes-run-log.md) |
| 76 | [An installation setting limits the pages of 1 node, and all pages use the values of the same authentication steps. The engine reads a secret global variable only after the check of the address of the filled URL](decisions/076-installation-setting-limits-pages-1-node.md) |
| 77 | [Core signs each job message with the private key of its own key pair](decisions/077-core-signs-job-message-private-key.md) |
| 78 | [A job message has 1 JSON form, without a codec interface](decisions/078-job-message-1-json-form.md) |
| 79 | [The 2 key pairs of the job messages use X25519 and Ed25519](decisions/079-2-key-pairs-job-messages-x25519-ed25519.md) |
| 80 | [The script engine is replaceable: QuickJS in the process by default, and a separate script service in the cloud mode](decisions/080-script-engine-replaceable-default-quickjs.md) |
| 81 | [The scripts in QuickJS have their own platform threads and their own part of the memory budget](decisions/081-scripts-quickjs-own-platform-threads-memory.md) |
| 82 | [A run waits as its run record, and core makes the job message at the turn](decisions/082-run-waits-run-record-job-message-turn.md) |
| 83 | [The tenant-document access makes the indexes of a collection in the database of each tenant](decisions/083-tenant-document-access-makes-indexes.md) |
| 84 | [Core finds the tenant of a webhook call from a record of the installation](decisions/084-tenant-webhook-call-record-installation.md) |
| 85 | [Core refuses each request of a locked or deleted OpenCelium user](decisions/085-refuse-request-locked-deleted-user.md) |

### Open decisions

These decisions are open on purpose. The first feature that needs one closes it, and the same pull request removes it from this list. A question of only 1 feature goes into the open questions of its spec, not into this list.

- **Where the `amqp` transport goes.** It goes to `execution` or to its own package, but not to `core`. If it is in `core`, the workers cannot use it.
- **ACL detailed design:** an ACL entry for a group. The ACL of a data-store entry and secret encryption are also open. No decision says which OpenCelium user passes the rule "tenant admin" in the cloud mode (decision 41). No decision says which roles the Service Portal gives to an OpenCelium user of the cloud mode (decision 55). No decision says which access level permits a workflow to write a global variable (decision 63).
- **Payload encryption and key distribution:** core encrypts a job message and the secrets of a run for the engine (decision 73). Core signs each job message with its own key pair (decision 77). The 2 key pairs use X25519 and Ed25519 (decision 79). The generation and the change of the worker key file are open. The encryption of the events of a worker is also open ([section 17](execution-engine-arch.md#17-open-decisions)).
- **Credential safety of the raw request node:** the credential of a raw request node is a secret global variable in a header (decision 64). A save refuses a clear-text credential in the URL and in 3 headers of a node, and it examines no other place (decision 62). A save refuses a script in these 3 headers and a secret global variable in an input of a script. It does not examine the code of a script for a credential (workflows-scripts spec). A global variable that is not secret in these headers gets only a warning. Core examines Execute and the workflow limit before a run, and the engine examines the place and the address before each request (decision 73). A stored node can break these rules, for example after the removal of an address. A save permits a reference in the username or the password before the host of the URL. The value of such a reference can change the host at a run. Thus the engine examines the address of the URL with its values (decision 76). At a run, a reference to a part of a request that got a secret gives an error (decision 69). At a run, a value with the secret mark is an error as a condition and as the items of a LOOP. An operation that does not copy such a value also gives an error (decision 71). No decision says if a query value or an address with a reference can use a secret global variable. A protected item of a connector can hold a secret global variable, and a request of that connector can hold it in each part ([connectors-variables spec](specs/connectors-variables/spec.md)). The read of a workflow shows each value of a node, also to a new owner after a move (decision 60). A share shows them to each OpenCelium user with View (decision 70).
- **Database-user model for tenants:** one scoped user for each tenant, or one core login for each cluster. The decision changes the pool sizes and the catalog schema (decision 11). In each model, the database user must have the right to make an index in the database of a tenant (decision 83).
- **The error response that no feature writes.** Examples: a request to an unknown path, and an error that no feature handles (decision 19). The OpenAPI document does not show such a response (decision 43).
- **The change notifications of the settings service:** how a component gets a changed setting, and how a change reaches another core instance (decision 24).
- **Who changes an installation setting in the cloud mode.** No OpenCelium user passes the rule "installation admin" in the cloud mode (decision 22), so the operator of a cloud installation must have another path.
- **The login record of a Service Portal login.** A login record is a tenant document (decision 29). A Service Portal login has no tenant before the Service Portal answers, so its login record must have another place.
- **The encryption of a connection that carries a secret.** Core sends a secret to another system, for example the bind password to an LDAP server and the broker password to the broker. No decision says if core permits such a connection without TLS (decision 13). Core also sends the proxy password to a proxy without TLS (decision 52). A secret global variable also accepts an address with `http` (decision 64).
- **The addresses that a request of a connector can reach.** Core sends the test request and the authentication steps of a connector to addresses that an OpenCelium user gives. The response to a connector test gives the status code and the time of each request. No decision limits these addresses, for example an address of the network of core in the cloud mode. With a proxy, core connects only to the proxy, so a limit must also examine the proxy URL (decision 52).
- **The place of the value of a step item.** For a request of core, the connector session keeps the value of a step item with a `lifetime` (decisions 53, 54). For a run, the engine keeps the value only for that run (decision 73). No decision gives a place that keeps the value for more than 1 run.
- **The size limit of a response body at an execution.** A connector test reads 10 MB or less of a response body, a fixed value (decision 49). For an execution, an installation setting gives the limit (decision 69). A response above the limit gives a failed request (decision 76). No decision limits all data of 1 run in memory (decision 69).
- **The execution engine.** The document of its architecture lists its open decisions ([section 17](execution-engine-arch.md#17-open-decisions)). An example is the script service of the cloud mode.

## 8. Glossary

| Term | Meaning |
|---|---|
| **Invoker** | The description of an external API: the operations that the API offers. It helps the workflow editor to fill a node, and it is not a rule for a workflow (decisions 37, 62). The 1 exception is a placeholder in an expression, which must name a public item (decision 68). |
| **Connector** | An invoker that is connected to one installation of that API: an endpoint and credentials. Users configure connectors. |
| **Workflow** | The nodes that the engine executes, with their order and the IF, LOOP and Parallel operators. The flow of the engine walks through the order (decisions 61, 72). It replaces the OC 5.x term *Connection*. The old integration of 2 connectors is one special case of a workflow. |
| **Node** | One step in a workflow. See [6.1 Domain model](#61-domain-model). |
| **Edge** | A dependency between 2 nodes. A workflow holds no edge: its order and its references give each dependency (decision 61). An edge is not a *Connection* in the legacy sense. |
| **Deployment shape** | **Monolith**: `oc-app.jar` alone, with the `local` transport. **Distributed**: `oc-app.jar` and N × `oc-worker.jar`, with a broker. Core finds the shape at runtime (decision 4). No configuration value sets it. |
| **Deployment mode** | `self-host`: one tenant, the default. `cloud`: many tenants behind the Service Portal (decision 11). The mode is a bootstrap value in the yml file. Each shape can operate in each mode. |
| **Tenant** | One customer whose data is kept apart from the data of all other customers. A self-hosted installation has exactly one tenant. |
| **Current tenant** | The tenant for which a request or a background task runs. Only the tenant runner binds it (decision 15). |
| **Tenant document** | A database document that belongs to exactly 1 tenant, with its ID in the field `tenantId`. The data of the installation is not a tenant document. |
| **Data of the installation** | The data that belongs to the whole installation and to no tenant (decision 20). Examples are the tenant catalog, the system DEK, the signing key, the installation settings, and the secrets of the installation. It is in the database that the yml file names. |
| **Service Portal** | The external system that owns the cloud business: tenants, subscriptions, and user accounts. It is not part of the backend. |
| **OCEL** | The OpenCelium Expression Language. An OCEL expression is the condition of an IF node, the items of a LOOP node, or a value in a request. It calculates a value from references, public items of a connector, fixed values and functions (decisions 61, 68). |
| **Global variable** | A value with a name that the workflows and the connectors of a tenant use through a reference. A workflow can also write it during an execution, and core keeps it between executions. It is a resource with an ACL (decision 63). It replaces the term *Global Params*. |
| **Secret global variable** | A global variable with a value in the secret storage. It holds the addresses of that secret, and a workflow uses it only in a header of a raw request node (decision 64). A protected item of a connector can also hold a reference to it. |
| **Execution data** | The values of 1 run of a workflow: the data from its start, and the values that later nodes read from the results of its nodes. A reference gets its value from the execution data (decision 69). |
| **Secret** | A value that gives access to something, for example a password, an API token, or a private key. |
| **Key material** | A key that core finds or generates for its own cryptography: the root key, a DEK, or the signing key. The secret rules of decision 13 do not apply to it (decisions 14, 17). A TOTP secret is a secret and not key material (decision 34). The signature key of a webhook is also a secret and not key material. The key of a run, the key pair of an engine and the key pair of the signature of a job message are also key material (decisions 73, 77). |
| **Runtime setting** | A configuration value in the database. An administrator can change it through the API, without a restart. |
| **Job message** | The self-contained data of 1 run that core gives to the engine 1 time: the workflow snapshot, the data of its connectors with their secrets, the global variables, the start data and the limits (decision 73). |
| **Event** | A message that a worker sends back to core. Examples: a block of reports, a variable update, a heartbeat, an audit record. |
| **Schedule** | A cron rule with a name that starts the runs of 1 workflow. It has the access of its workflow. |
| **Webhook** | An endpoint with an access key or a signature key through which another system starts the runs of 1 workflow. It has the access of its workflow. |
| **Trigger** | The reason why a run begins: an OpenCelium user, a schedule or a webhook. |
| **Run queue** | The runs of a tenant that wait for their turn. Core makes the job message of a run only at its turn (decision 82). |
| **Dispatch** | The work of core at the turn of a run. Core examines the workflow, gathers the data and gives the job message to the engine. |
| **Run** | 1 execution of a workflow by the engine. |
| **Report** | What the engine tells about 1 step of a run. The engine masks each report (decision 75). |
| **Run log** | The reports of 1 run. Core stores it in the database of the tenant (decision 75). |
| **Journal** | The working file of an open run in the engine. A restart reads it (decision 74). |
