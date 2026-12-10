# Invokers: the plan

## Approach
Core keeps each invoker as a tenant document of the collection `invokers`. The upload reads the multipart request in memory and examines the limits of INV-04 before it keeps an invoker. Then each invoker file goes through the check of the invoker-format spec, and core keeps each valid invoker in turn. A storage mapping writes the invoker model as fields and reads it back. The download builds each XML file from the model with an invoker writer, the reverse of the parser of the check. A unique index on the owner and the name keeps each invoker name unique for its owner, also for 2 uploads at the same time. 1 method of the repository gives an invoker only to its owner, and the invokers-access spec widens this condition.

## Modules and packages
- **`core.invoker`** gets each building block of "Interfaces and contracts".
  - The repository and the indexes use MongoDB, and only core has a database (decision 9).
  - The invoker writer is the reverse of the parser and holds the XML names itself. A worker never writes an invoker file, so `common` gets nothing.
- **`core.user`** publishes 1 lookup: the usernames of a set of user IDs.
- **`core.config`** gets the multipart configuration of the servlet (plan decision 6), because it applies to each endpoint of core.
- **`core.tenant`** gets 1 read with a projection and a sort, for the download of all invokers.
- The feature declaration of `core.invoker` adds `auth` (the user of a request), `tenant` (the tenant-document access) and `user`. None of the 3 uses `invoker`, so the features make no cycle (decision 36).
- Only core serves these endpoints, so the 2 deployment shapes do not differ.

## Decisions
Plan decisions 1, 2, 3 and 5 give the identity, the owner and the storage of an invoker. They are a candidate for section 7.

1. **The storage form of the parts.** How does the document hold the invoker model? Option (a): the object mapping of Spring Data writes the records of `common.invoker`. Option (b): a storage mapping writes fields with the names of the JSON form and keeps each typed value as text. Recommended: (b). The model holds a default value as a decimal of up to 1,000 digits. BSON Decimal128 holds 34 digits, and a text loses the type. Option (a) also writes Java class names into each document, so a rename in `common` breaks the stored invokers. The parts are in the 1 field `invoker`, so a later optional element (decision 37) never meets a field of the document.

2. **The invoker key.** Which value is the invoker key? Options: (a) a random value of 128 bits in base64url, as the document ID; (b) the ObjectId of MongoDB. Recommended: (a). The document ID is unique in the collection, so the key needs no second index. An ObjectId holds the time of the upload, so a key shows when other OpenCelium users uploaded.

3. **1 invoker name for each owner.** How does core keep the invoker name unique for each owner? Option (a): a unique index on the tenant ID, the owner and the name key, and a new number after a duplicate-key error. Option (b): a read of the names before the write. Option (c): a lock document for each owner. Recommended: (a). The database refuses the second name in 1 place, also for 2 core instances. Option (b) leaves a gap between the read and the write. Option (c) keeps a lock after a crash of core. The name key is the invoker name in lower case without a locale. After 10 duplicate-key errors for 1 file, the upload stops with `invoker-name-conflict`.

4. **The place of the owner condition.** Where does core apply "only the owner"? Options: (a) 1 method of the invoker repository adds the condition to each query; (b) the access control of `core.authz` gives the condition. Recommended: (a). Decision 7 applies an ACL in the MongoDB queries. In this feature the condition compares the field `owner` with the user ID of the request. Decision 22 gives each permission rule to the access control. This plan keeps this 1 condition outside it, because no decision says how the access control gives a condition to a query. The invokers-access feature decides the place of the ACL rules of an invoker.

5. **The reference to the owner.** What does the document hold for the owner? Options: (a) the ID of the OpenCelium user; (b) the username. Recommended: (a). The user ID does not change. The list reads the usernames of the owners with 1 query, so each username is current.

6. **The read of the multipart request.** Candidate for section 7. How does core read a multipart request? Options: (a) the multipart support of the servlet container, in memory; (b) a multipart parser in the feature that reads the stream. Recommended: (a). Option (b) adds a dependency or a parser of our own for a complex format. The limits are fixed values of core, equal to INV-04, not properties:
   - 20 MB for the request and for 1 part;
   - a memory threshold above 20 MB, so that no part goes to a disk;
   - 102 parts for Tomcat, so that 101 files get the 400 of the feature.

   The resolution is lazy, so the error handler of the feature writes the 413 and the 400 responses.

7. **The order with the invokers-legacy-format feature.** What does this feature do with an old invoker file? Option (a): the item is `invalid`, and the legacy-format feature adds the conversion later. Option (b): the legacy-format feature comes first. Recommended: (a). The criteria INV-01 to INV-09 have no old invoker file. The hand test of the converter needs this upload.

## Interfaces and contracts
**The building blocks of `core.invoker`.**
- The invoker repository: the `invokers` collection on the tenant-document access (decision 16), with the owner condition of plan decision 4.
- The invoker indexes: `tenantId_owner_nameKey_unique` (plan decision 3).
- The storage mapping between the invoker model and the document (plan decision 1).
- The invoker writer: the XML form of an invoker model.
- The upload reader: it gives the invoker service the files of the parts and of the ZIP entries, and it holds the limits of INV-04. It has no rule of the check.
- The invoker service: the check, the name, the storage and the upload result.

**The document.** The fields are `_id` (the invoker key), `tenantId`, `owner`, `name`, `nameKey`, `revision`, `acl` and the parts of the invoker. `acl` is an empty list in this feature. The first upload gives `revision` the value 1, and a replace adds 1.

**The endpoints.** A session JWT is sufficient for each endpoint (open question 1 of the spec).

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/invokers` | The upload, INV-01 to INV-05 |
| `GET` | `/api/invokers` | The list, INV-06 |
| `GET` | `/api/invokers/{key}` | The read, INV-07 |
| `POST` | `/api/invokers/download` | The download, INV-08 and INV-09 |

**The error codes** (decisions 19, 23):

| Code | Status | Condition |
|---|---|---|
| `upload-too-large` | 413 | The request is larger than 20 MB, or the entries of the ZIP file unpack to more than 50 MB |
| `invoker-file-count` | 400 | No invoker file, or more than 100 |
| `upload-file-mix` | 400 | XML files and a ZIP file, 2 ZIP files, or a part that is not a file |
| `zip-unreadable` | 400 | A damaged, encrypted or non-ZIP `.zip` file |
| `unsupported-media-type` | 415 | The upload is not a multipart request |
| `invalid-download-request` | 400 | A body that is not 1 of the 2 forms, or 0 or more than 100 keys |
| `invoker-not-found` | 404 | An unknown key at a read or a download. At a download, the more field `keys` lists the unknown keys |
| `no-invokers` | 404 | `{"all": true}` and the list has no invoker |
| `invoker-name-conflict` | 409 | Plan decision 3 |
| `upload-failed` | 500 | An unexpected error. The log line holds only the class of the exception |
| `download-failed` | 500 | An unexpected error before the first byte. The log line holds only the class of the exception |

**The settings.** The feature reads the installation setting `invokers.max-size-mb` (decision 37). It adds no setting and no bootstrap property: the multipart limits are values of the code (plan decision 6).

## Test strategy
**Unit tests in `core.invoker`:**
- The invoker writer and the parser, INV-05: the files of `InvokerFiles` and of each part of the scope list go through XML, model and XML.
- XMLUnit of the test starter compares the 2 files with the rules of equal content. A difference evaluator reads the type of a value from the description of the format.
- A test compares the invoker writer and the storage mapping with each element of the description of the format. A new element without them fails the build.
- The storage mapping, INV-05.2: model, document and model are equal, also for a decimal of 1,000 digits and for `false` against an absent attribute.
- The upload reader, INV-01.4 and INV-04: the entries to skip, encrypted and damaged ZIP files, 101 entries, and a header with a false size.
- The name with a number, INV-03, and the file names of the download, INV-08.

**Full-application tests** against the local MongoDB (`MongoIntegrationTest`), with 2 owners from `UserFixture` and `SessionJwtFixture`:
- INV-01 to INV-05 through the upload endpoint, INV-06 and INV-07 through the list and the read, INV-08 and INV-09 through the download.
- 2 uploads of 1 invoker name at the same time, on 2 threads, for plan decision 3.
- INV-01.3 and INV-02.3: a log capture at the level DEBUG, with a marker text in the files.
- The 413 of INV-04 runs on a random port with a real Tomcat. The multipart limits of MockMvc are not the limits of the servlet container.

## Risks
| Risk | How the plan handles it |
|---|---|
| A ZIP file with a header that gives a small size unpacks to gigabytes | The upload reader counts the unpacked bytes and stops at 50 MB and 1 byte. It never uses the size of a header. |
| The limits of INV-04 must hold before core keeps an invoker | The upload reader reads the ZIP file 2 times. The first pass counts the files and the bytes, and core keeps nothing. In the second pass, the invoker service checks and keeps each entry in turn. Thus only 1 entry is in memory at a time. |
| 20 MB in memory for each upload | The security filter chain refuses a request without a session JWT before the multipart read. An open endpoint refuses a multipart request with 415 before a read. Many uploads at the same time can fill the memory. Accepted risk. |
| The JDK ZIP reader refuses some valid ZIP files, for example a stored entry with a data descriptor | The result is `zip-unreadable`. The hand test uses ZIP files of macOS Finder and of Windows Explorer. |
| A database error or `invoker-name-conflict` stops an upload after some files | The kept invokers stay. The response has no upload result, so a second upload gives `_2` names. 1 MongoDB server has no transaction. Accepted risk. |
| In the cloud mode, the index of plan decision 3 is only in the database of the yml file | The open decision on the indexes also applies to the users and the sessions. Accepted risk until it closes. |
| A content of a file goes to a log | The result types show no content in their text form. The error handler writes only the class of an exception. |
| The download sends the status code before the first byte | Core finds each key before the first byte. It writes the ZIP file in the request thread, so the current tenant stays bound. |
| Tomcat closes the connection after a body far above 20 MB | The client can miss the 413. Accepted risk. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The records of plan decisions 1, 2, 3, 5 and 6 are in section 7. Section 3.4 names the storage of the invokers and the multipart configuration of `core.config`.
- The feature declaration of `core.invoker` names `auth`, `tenant` and `user`, and the build of the feature boundaries is green.
