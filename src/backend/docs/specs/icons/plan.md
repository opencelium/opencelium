# Icons: the plan

## Approach
A new feature package of core holds the 1 icon endpoint, the image rules and the `icons` collection. It knows no invoker and no OpenCelium user. It declares 1 access contract, and the feature of each kind gives 1 implementation (plan decision 2). The icons service selects the implementation by the kind and asks it for the access. Only then does it read the body (ICO-08), make the clean PNG and its fingerprint, and keep 1 icon document. The image I/O of the JDK reads PNG and JPEG, without a new library. Core reads each upload in memory, decodes it at a reduced size (plan decision 5), and writes no byte to a disk. The invoker list, the invoker read and `GET /api/auth/me` add the fingerprint, and the delete of an invoker deletes its icon after the invoker.

## Modules and packages
All parts are in `core`. Only core takes an upload and has MongoDB. `common` holds contracts only, and the engine never reads an icon. The worker gets nothing, so the 2 deployment shapes have the same behaviour.

| Package | What it gets |
|---|---|
| `core.icon` | The new feature package, with 1 part and no sub-package (design guide rule 12): the endpoint, the icons service, the repository, the access contract and the fixed list of kinds. It uses `config` and `tenant` only. |
| `core.config` | The limited body gets a form for a plain stream. |
| `core.authz` | The access control gets the rule "the sender is the subject" for the change of a user icon. |
| `core.invoker.icon` | A new part of the invokers feature: the access implementation of the kind `invokers`, through the entry of `store`. |
| `core.invoker.store` | Access-checked reads for View and Edit that take the user ID. The list and the read add the fingerprint. The delete of 1 invoker and of a list also deletes the icons. |
| `core.user` | The access implementation of the kind `users`, which asks the access control. The users feature keeps 1 part. |
| `core.auth.session` | `GET /api/auth/me` adds the fingerprint. |

- The feature declarations of `invoker`, `user` and `auth` add `icon`, and no cycle occurs (decision 36).
- `core.icon` cannot use `core.auth`, because `core.auth` uses `core.icon`. Thus the endpoint gives the icons service the user ID, which is the name of the principal.
- The access control reads the rule "tenant admin" from the security context itself (decision 41), so the user ID is sufficient.

**The icons rule.** The 4 rules of the whole system (the storage, the endpoint, the access rule and the revision number) go into record 42. Plan decisions 2 and 3 are candidates for that record. The record also gets 2 rules of this plan:
- The icon write has no access condition. This changes the clause of decision 41 on the writes, for an icon write only.
- An OpenCelium user is not a resource with an ACL. The rule of the kind `users` is a rule of the access control (decision 22).

## Decisions

1. **The EXIF orientation.** The image I/O of the JDK gives the EXIF segment of a JPEG file as bytes, but it has no EXIF reader.
   - Option a: core reads the orientation field itself.
   - Option b: the library metadata-extractor, with the Apache 2.0 license.
   - Option c: the metadata module of TwelveMonkeys ImageIO.
   Recommended: option a.
   - The orientation is 1 field in a fixed structure: the TIFF header, the first directory, the tag 274.
   - Each read stays inside the segment, so a damaged segment gives no rotation and no error (ICO-02).
   - No new dependency, and no parser of other metadata.

2. **The access of a kind.** How does the icon endpoint get the access rule of an invoker or of an OpenCelium user?
   - Option a: `core.icon` declares 1 access contract, and the feature of each kind implements it (design guide rules 6 and 9).
   - Option b: `core.icon` calls the invokers feature and the users feature.
   - Option c: a permission evaluator of the method security.
   Recommended: option a.
   - Option b makes a cycle of features (decision 36).
   - Decision 41 does not permit option c.
   - A new kind, for example `connectors`, adds 1 value and 1 implementation, and no endpoint.
   - At the start, core stops when a kind has no implementation or 2 implementations.

3. **The identity of an icon document.** Which fields identify an icon?
   - Option a: 1 document ID with the kind and the subject ID, for example `invokers:6f1c2a`.
   - Option b: 2 fields with a unique index.
   Recommended: option a.
   - The tenant-document access has no upsert. The set is 1 change of the icon document, or 1 insert without an icon. A refused insert repeats the change, as in decisions 17 and 33.
   - The collection gets no new index, so the open decision on the indexes in the cloud mode does not apply to it.

4. **The form of the fingerprint.** Which text is the fingerprint?
   - Option a: the first 16 bytes of the SHA-256 hash of the PNG, in base64url, 22 characters.
   - Option b: the full SHA-256 hash in hexadecimal, 64 characters.
   Recommended: option a. With 128 bits, 2 PNG files with 1 fingerprint are not a real risk. Each list item stays short. A hash without a key uses no key material (decisions 21 and 29).

5. **The memory of a decode.** A full raster of a 4096 × 4096 image is 64 MB, for each upload at the same time. How does core limit the memory?
   - Option a: source subsampling: the reader reads each n-th pixel, to a long side of 512 to 1023 pixels.
   - Option b: a full decode, with a fixed limit of parallel decodes.
   - Option c: a full decode without a limit.
   Recommended: options a and b together.
   - The PNG and JPEG readers of the JDK support source subsampling, so the largest raster in the Java heap is approximately 4 MB.
   - Subsampling does not limit the memory outside the Java heap. For a JPEG file with more than 1 scan, the decoder keeps the coefficients of the whole image. At 4096 × 4096 that is approximately 96 MB, also for a file of 314 bytes.
   - The limit of parallel decodes of ICO-04 keeps that memory small, and an upload that waits too long gets 503.

6. **The error of an unknown subject.** Which error code does a 404 of the endpoint give?
   - Option a: 1 code `icon-not-found` for an unknown kind, an unknown subject, a subject without access and a subject without an icon.
   - Option b: 1 code for each case, for example `invoker-not-found`.
   Recommended: option a. The frontend shows the default picture in each case, and 1 code tells nothing about the existence of a subject.

## Interfaces and contracts
**The API of `core.icon`.** 2 services with these operations, by responsibility:
- For the endpoint: set, remove and read the icon of a kind and an ID of the path, for the user ID of the sender. The service asks the access contract first. The set reads the stream and the media type only after it.
- The result of a set is a result type: the fingerprint, no subject, too large, not supported, or busy. The service applies the limits of the spec.
- For the features of the subjects: read the fingerprint of 1 subject or of a list of subjects of 1 kind, without a PNG. Delete the icon of 1 subject or of a list.
- The operations for the features of the subjects are in the second service, which uses only the repository. The icons service uses each access implementation, and an access implementation uses the feature of its kind. If that feature used the icons service, the services would make a cycle, and core would not start.

**The access contract.** 1 implementation for each kind. It gets the user ID of the sender, the ID from the path and the operation (read or change). It gives the subject ID, for example the user ID for `me`, or no subject (404). It refuses an access level that is too low through the access control (decisions 41 and 23).

**The endpoint.** `PUT`, `DELETE` and `GET /api/icons/{kind}/{id}`, in `core.icon`, with the access of the spec, section "Scope".
- The mapping has no message converter and no media type. The endpoint makes 1 call of the service with the stream.
- The response to a `GET` request has the strong `ETag` in quotes. The cache headers of Spring Security stay, so a shared cache keeps no photo.

**The error codes** (decisions 19 and 23):

| Status code | Error code | Criterion |
|---|---|---|
| 413 | `icon-too-large` | ICO-04 |
| 415 | `unsupported-icon` | ICO-03 |
| 404 | `icon-not-found` | ICO-05, ICO-08, ICO-09 |
| 403 | `access-denied` | ICO-08, ICO-09 |
| 503 | `icons-busy` | ICO-04 |

**The storage.** The `icons` collection holds tenant documents on the tenant-document access (decisions 15 and 16). A document holds the document ID of plan decision 3, the tenant ID, the PNG as binary data and the fingerprint.

**Settings, properties and dependencies.** None. The limits are fixed values of the spec.

## Test strategy

| Criterion | Unit test | Full-application test |
|---|---|---|
| ICO-01 | — | The fingerprint in the list and the read, the revision number, the log output |
| ICO-02 | The clean copy: the size, the aspect ratio, no EXIF, the orientation, the first frame, the transparency | 1 upload gives a PNG of 256 × 128 |
| ICO-03 | GIF, SVG, WebP, CMYK JPEG, a damaged file, a JPEG as `image/png`, another media type | The old icon stays |
| ICO-04 | 4097 pixels, without a decode; a decode that waits too long | 5,242,881 bytes, with and without `Content-Length`; the old icon stays |
| ICO-05 | — | The PNG, the `ETag`, 404 without an icon and for an unknown kind |
| ICO-06 | — | 204 also without an icon, then 404 |
| ICO-07 | — | The delete of 1 and of a list, a replace, a change, the download |
| ICO-08 | — | View gives 403, no access gives 404, and a GIF of 6 MB gets 403 or 404 first |
| ICO-09 | The access of `users`: `me`, the own user ID, another user ID | `GET /api/auth/me`, another tenant |

- The full-application tests run against the local MongoDB, with the existing helpers of `testsupport`.
- A new fixture in `testsupport/fixture` makes PNG and JPEG test images in memory. It adds EXIF orientation and GPS data, or a header of 5000 × 5000 pixels.
- An animated PNG and a CMYK JPEG are small files in the test resources, because the JDK writes neither.
- A unit test finds no file in the cache folder of the image I/O after an upload.
- The feature-boundary test and the build-rule test examine the new package.

## Risks

| Risk | How the plan handles it |
|---|---|
| A small file gives a very large image (a decompression bomb). | Core reads the width and the height from the header of the image file and refuses a value above the limit before the decode (ICO-04). The subsampling of plan decision 5 limits the raster. |
| By default, the image I/O keeps a stream cache in a temporary file. | Core gives each reader a stream in memory, never a stream on a file. The unit test of the cache folder finds a write. |
| The image I/O selects a reader from the content, also for GIF, BMP and TIFF. | Core examines the signature in the first bytes and asks for the reader of that 1 format. Another signature gets 415 before a decode. |
| A defect in a decoder, with an untrusted file. | The PNG decoder is Java code. The JPEG decode uses a native library of the JDK, which the JDK or system updates repair. An exception of a decoder gives 415, and the log line holds only its class. |
| After a 404 or 403, Tomcat reads 2 MB of the body and then closes the HTTP connection. | Accepted. The status code goes out first, and the frontend knows the access level before an upload. |
| The icon delete fails after the invoker delete, or an upload ends after it. | Accepted. The access implementation examines the invoker first. |
| An OpenCelium user loses Edit between the access check and the icon write. | Accepted. The icon write has no access condition, because it is not a write to the invoker. |
| A compressed chunk of a PNG file, a text or a colour profile, inflates to a large size. | The PNG reader ignores the metadata, so it inflates no such chunk. A test file with a large chunk shows it. |
| A colour profile of a JPEG file gives wrong colours. | The clean copy changes a JPEG image to sRGB. It drops a PNG colour profile. |
| The EXIF segment is damaged. | The clean copy does not turn the image and refuses nothing (plan decision 1). |
| A JPEG file with more than 1 scan makes the decoder keep approximately 96 MB outside the Java heap, and many parallel uploads stop core. | Core decodes only a limited number of uploads at the same time (ICO-04, plan decision 5). |
| A JPEG file holds a second frame header that the header check does not see, with a larger size. | The header check searches each marker as the decoder does, so it finds the same frame header. As a second guard, core also compares the size that the decoder reads with the limit, before the decode (ICO-04). |
| A JPEG file repeats its scans, and each scan adds the time of a full pass over the image. | Core counts the scans before the decode and refuses a file above the limit of the spec (ICO-03). The count finds the markers as the decoder does. A reserved marker code makes the file damaged (ICO-03), because inside the scan data the decoder skips such a code and runs the scans behind it. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- Section 3.4 has the icons block and the icon parts of the invoker storage, users and REST API blocks. Section 7 has record 42.
