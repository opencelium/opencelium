# Invokers

## User story
As an OpenCelium user, I want to upload, list, read and download my invokers, so that my connectors can use them.

## Context
A connector needs an invoker that core keeps for its tenant. Sections 3.4, 6.3, 6.6 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the invokers of the current tenant (decision 15).

- Each invoker is a tenant document of the collection `invokers`. Core keeps no invoker on a disk or in the data of the installation.
- The document holds the parts of the invoker as fields, the invoker key, the owner, the ACL entries and the revision number. It holds no XML text and no other data.
- The **invoker key** is a text that core makes. It is unique in the tenant, does not change and gives no access. The REST API and the connectors use it.
- The **invoker name** is unique for each owner, not case-sensitive. Thus an upload shows no invoker name of another OpenCelium user.
- The **owner** is the OpenCelium user who uploaded the invoker. The invokers-access spec gives the access of the other OpenCelium users.

**The upload.** `POST /api/invokers` takes a multipart request with 1 or more XML files or 1 ZIP file (by its extension `.zip`). An extension is not case-sensitive. From a ZIP file:

1. Core reads each entry with the extension `.xml`, in each folder.
2. Core skips the entries in `__MACOSX` folders, the hidden entries (a name in the path starts with `.`) and each other entry, also ZIP files.
3. Core writes no file to a disk.

Each invoker file gets the check of the invoker-format spec. Core converts an old invoker file before the check, by the rules of the invokers-legacy-format spec. The **upload result** has 1 item for each invoker file, in the order of the upload. An item has the file name, the result, and the invoker name and the invoker key when core knows them. In a ZIP file, the file name is the path, for example `jira/jira.xml`. The results:

1. `created`: core keeps a new invoker.
2. `replaced`: core replaces the invoker of the owner with the same invoker name. Only the query parameter `replace=true` permits it. A locked OpenCelium user gets the status code 403 for an upload with `replace=true`, and core keeps no invoker. When the lock comes during the upload, core keeps the invokers of the files before it.
3. `invalid`: the item lists the errors in the form of the check result. A file larger than the limit `invokers.max-size-mb` (invokers-edit spec) gives 1 error without a line number or an element path.

**A name in use.** When an invoker of the owner has the same name, core adds `_` and the lowest available number: `GitHub_2`, then `GitHub_3`. The result is `created`, with the **warning** `name-in-use` and a fixed message. A later file of the upload with the same invoker name always gets a number. Core cuts a long invoker name to 100 characters with the number.

The status code of the upload result is 200. The invoker names stay unique for 2 uploads of 1 owner at the same time. An example:

```json
[
  { "file": "github.xml", "key": "6f1c2a", "name": "GitHub", "result": "created" },
  { "file": "github-copy.xml", "key": "9b3e07", "name": "GitHub_2", "result": "created",
    "warnings": [ { "code": "name-in-use", "message": "..." } ] },
  { "file": "otrs.xml", "result": "invalid",
    "errors": [ { "line": 12, "path": "/invoker/operations/operation[2]", "code": "...", "message": "..." } ] }
]
```

Core refuses the full upload when it breaks a limit:

| Limit | Value | Status code |
|---|---|---|
| The size of the request | 20 MB or less | 413 |
| The unpacked size of all entries of a ZIP file | 50 MB or less | 413 |
| The number of invoker files | 1 to 100 | 400 |
| The files of the request | XML files or 1 ZIP file, not the 2 | 400 |
| The ZIP file | Readable and not encrypted | 400 |

Core takes a multipart request only for the upload. A multipart request to another endpoint gets 415 with the code `unsupported-media-type`, before core examines the token and the access. Core does not read its body, because a large body must not fill the memory.

**Equal content.** The download makes the XML file from the fields. 2 invoker files have **equal content** when they differ only in these points:

1. The comments, the XML declaration and the character encoding.
2. The whitespace between elements, and the form of an empty element.
3. The order of the attributes, and the order of child elements with different names.
4. CDATA sections, entity references and character references that give the same text.
5. The form of a value of the type `integer`, `number` or `boolean`, for example `+5` and `5`.

An attribute with its default value stays, for example `required="false"`. Equal content applies to each part of the invoker format, also to these parts:

1. Indexed fields and `items`.
2. The attributes and the namespaces of an XML body.
3. A GraphQL body.
4. The characters `\{` and `\:`.
5. The items of `config` with each access, `encode` and `lifetime`.
6. The authentication steps.
7. The `pagination` element with each target.
8. Default values with spaces, new lines, CDATA sections, entity references and characters outside ASCII.

**The other endpoints.**

- `GET /api/invokers` gives the invokers that the OpenCelium user can see, without pages (invokers-access spec). An item has the invoker key, the invoker name, `description` (or `null`), `tags` (or an empty list) and the number of operations in `operations`. It also has the username of the owner, the access level of the OpenCelium user in `access`, and the field `icon` (icons spec).
- The list shortens long texts. `description` has the first 1,000 characters and then `…`. `tags` has the first 50 tags, with the first 100 characters of each tag. `GET /api/invokers/{key}` gives the full texts.
- `GET /api/invokers/{key}` gives the JSON form of the invoker-format spec, the field `icon` (icons spec) and nothing more.
- `POST /api/invokers/download` takes the body `{"keys": ["6f1c2a"]}` with 1 to 100 invoker keys, or `{"all": true}`, not the 2. Another body gets the status code 400. Core has no GET endpoint for the download.
- 1 invoker gives the XML file `<name>.xml`. 2 or more invokers give the ZIP file `invokers.zip`, with 1 file `<name>.xml` for each invoker.
- In a file name, each character of `\ / : * ? " < > |` and a `.` at the start become `_`.
- Core makes the ZIP file during the response and keeps no copy.
- The files have the order of the invoker keys or of the list `GET /api/invokers`. A later file of 1 ZIP file with the same file name, not case-sensitive, gets the lowest available number: `a_b.xml`, `a_b-2.xml`.

**The requests of 1 user.** Core handles 1 invoker request at a time for each OpenCelium user, until it sent the full response. This applies to the list, the read, the check, the upload, the make, each change and the download. Another such request of the same user waits. After 5 seconds it gets 503 with the code `invokers-busy`, and core keeps nothing. When 10 requests of the user wait, the next one gets this response immediately.

## Acceptance criteria

### The upload

- **INV-01** Given a valid invoker file, when an OpenCelium user uploads it, then its result must be `created`.
  1. The item gives the new invoker key.
  2. The OpenCelium user is the owner.
  3. No application log line holds the content.
  4. Core skips each other entry of a ZIP file.
- **INV-02** Given incorrect files, when core reads them, then core must keep the valid files.
  1. A check error gives `invalid`.
  2. A file larger than the limit `invokers.max-size-mb` gives `invalid`.
  3. No application log line holds the content.
- **INV-03** Given an invoker, when its owner uploads a file with that invoker name, then core must add a number.
  1. The result is `created`, with the warning `name-in-use`.
  2. `replace=true` gives `replaced`, with the same invoker key. After a lock of the owner, it gets 403.
  3. The invokers of other OpenCelium users do not count.
- **INV-04** Given an upload that breaks a limit, when core reads it, then core must refuse the full upload.
  1. Core keeps no invoker.
  2. The response has the status code of the limit.

### The storage

- **INV-05** Given a valid invoker file, when an OpenCelium user uploads and downloads it, then the download must have equal content.
  1. Only an invoker name in use can be different.
  2. Its upload with `replace=true` gives the same JSON form.
  3. This applies to each part of the scope list.

### The list and the read

- **INV-06** Given 2 owners without ACL entries, when 1 owner lists the invokers, then each item must belong to that owner.
  1. Each item has the fields of the scope.
  2. The order is by name, not case-sensitive.
- **INV-07** Given an invoker, when its owner reads it by its invoker key, then the response must hold its JSON form.
  1. An unknown invoker key gives the status code 404.
  2. An invoker without access gives the same response.

### The download

- **INV-08** Given an invoker, when its owner downloads it by its invoker key, then the response must be the file `<name>.xml`.
  1. 2 or more invokers give the ZIP file `invokers.zip`.
  2. `{"all": true}` gives each invoker of the list `GET /api/invokers`.
- **INV-09** Given an unknown invoker key, when an OpenCelium user downloads it, then the response must have the status code 404.
  1. The response names the invoker key.
  2. An invoker without access gives the same response.
  3. `{"all": true}` without an invoker also gives the status code 404.

### The requests of 1 user

- **INV-10** Given an invoker request in progress, when the same OpenCelium user sends another one, then it must get 503.
  1. The other request waits 5 seconds or less. When the first one ends before that, core handles the other one.
  2. A request of another OpenCelium user does not wait.
  3. A delete and a request to the access do not wait.

## Out of scope
- The endpoints that change or delete an invoker.
- The ACL entries of an invoker and the tenant admin (invokers-access spec).
- The invokers that OpenCelium supplies, for example from the Service Portal.
- The effect of a replace on the connectors of the invoker. The connectors-edit spec gives it.
- The screens of the frontend.

## Decisions that apply
Decisions 6, 7, 11, 13, 15, 16, 18, 19, 20, 22, 23 and 25 of the architecture document.

The invoker key and the invoker name depend on the open decision on the indexes in the cloud mode.

## Open questions
1. Which RBAC role do the endpoints of this feature need? The upload needs the role `MEMBER` or `ADMIN`. Assumption until the answer comes: each other endpoint needs none, and a session JWT is sufficient (assumption).
2. Must an owner or a tenant have a limit for the number of invokers? Assumption until the answer comes: no limit (assumption).
