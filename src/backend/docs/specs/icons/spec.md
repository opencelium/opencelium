# Icons

## User story
As an OpenCelium user, I want an icon for my invokers and for myself, so that the OpenCelium users of my tenant find an invoker and a colleague fast.

## Context
The frontend shows an icon next to each invoker and each OpenCelium user. An icon comes from an image that a person uploads, and a photo of a person is personal data. Thus core keeps only a small clean copy in the tenant database and gives it only to the OpenCelium users of the tenant. Sections 3.4, 6.3, 6.6 and 6.7 of the architecture document apply.

## Scope
The endpoint reads and writes only the icons of the current tenant (decision 15). It is a protected endpoint, so each request needs a session JWT.

**The endpoint.** The subject of an icon is 1 invoker or 1 OpenCelium user. At `/api/icons/{kind}/{id}`, `PUT` sets, `DELETE` removes and `GET` gives the icon of the subject:

| `{kind}` | `{id}` | Access to set and remove | Access to read |
|---|---|---|---|
| `invokers` | The invoker key | `edit` | `view` |
| `users` | The user ID, or `me` for the current OpenCelium user | Only the current OpenCelium user | Each OpenCelium user of the tenant |

- The invokers-access spec gives the access levels of an invoker and the refused requests.
- An unknown kind gets the status code 404.
- For a set and a removal, core reads the sender from the database. A deleted sender gets the status code 401. A locked sender gets 403, also for its own icon. Core reads the sender again directly before it keeps an icon.
- Core examines the access before the image. Thus 404 and 403 come before 413 and 415. Only the 415 for a multipart request comes first (invokers spec).
- No other endpoint sets an icon. No endpoint gives an icon by its fingerprint.

**The upload.** The body of a `PUT` request is the image, with the header `Content-Type` `image/png` or `image/jpeg`. Core examines the real content of the body, not only the header. The content gives the format, so a JPEG body with the header `image/png` is valid. These limits are fixed and are not settings:

| Rule | Value | Status code |
|---|---|---|
| The size of the body | 5 MB (5,242,880 bytes) or less | 413 |
| The width and the height of the image | 4096 pixels or less | 413 |
| The format of the content | PNG or JPEG | 415 |
| The scans of a JPEG file | 30 or less | 415 |
| The number of uploads that core decodes at the same time | 2 or less; an upload waits 5 seconds or less | 503 |
| The number of uploads of 1 OpenCelium user that core reads at the same time | 1; 4 or less can wait, each for 5 seconds or less | 503 |

- An SVG file, a GIF file, a WebP file and a damaged image get the status code 415.
- A JPEG file in CMYK colours also gets 415.
- The frontend can change an image of another format into PNG before the upload.
- A header `Content-Type` with another value also gets 415.
- A refused upload keeps nothing, and the old icon stays.
- No application log line holds the image.
- Core keeps the body of an upload in memory. Many slow uploads of 1 OpenCelium user must not fill the memory. A very slow upload stops only the other uploads of the same OpenCelium user (accepted risk).

**The clean copy.** Core decodes the upload in memory and keeps only a new PNG:

1. The PNG fits in 256 × 256 pixels. Core keeps the aspect ratio and does not make a smaller image larger.
2. Core rotates the image by its EXIF orientation, so a phone photo does not show on its side.
3. The PNG holds no metadata of the upload, for example no EXIF data and no GPS position.
4. A transparent area stays transparent.
5. Of an animated PNG, core keeps only the first frame.
6. Core writes the upload to no disk and keeps no copy of it.

**The fingerprint.** The fingerprint is a text that core calculates from the kept PNG. 2 equal PNG files give the same fingerprint, and a different PNG gives a different fingerprint.

- The response to a `PUT` request has the status code 200 and the body `{"icon": "<fingerprint>"}`.
- The response to a `GET` request holds the PNG, with the header `Content-Type: image/png` and the fingerprint in the header `ETag`. Without an icon, the status code is 404.
- The response to a `DELETE` request has the status code 204, also without an icon.

**The field `icon`.** These responses hold the field `icon`, with the fingerprint or `null` without an icon:

1. Each item of `GET /api/invokers` (invokers spec).
2. `GET /api/invokers/{key}` (invokers spec).
3. `GET /api/auth/me` (authentication spec).

The frontend keeps each icon by its fingerprint and reads an icon only for a new fingerprint. It reads the icon with the session JWT, because an image element of HTML sends no session JWT.

`GET /api/auth/me` holds the field because the frontend reads that response after each login.

**The storage.** Each icon is 1 tenant document of the `icons` collection. The document holds the kind and the ID of its subject, the PNG and the fingerprint. Each subject has its own document, also when 2 subjects have equal images. The document of an invoker holds no part of its icon.

- A request that sets or removes an icon is not a change of the invoker (invokers-edit spec). It needs no header `If-Match` and keeps the revision number.
- An upload with `replace=true` and a change keep the icon, because the invoker key stays the same.
- The XML file of a download holds no icon.
- A delete of an invoker also deletes its icon. Core deletes the invoker first. When the delete of the icon fails, no endpoint gives that icon.

**The icon of an OpenCelium user.** The current OpenCelium user sets and removes its icon with `me` or with its user ID. Another user ID gets the status code 403. An unknown user ID gets the status code 404, the same as an OpenCelium user without an icon. A user ID of another tenant is unknown.

## Acceptance criteria

### The upload

- **ICO-01** Given an invoker, when an OpenCelium user with `edit` uploads an icon, then the response must give its fingerprint.
  1. The list and `GET /api/invokers/{key}` show the fingerprint in `icon`.
  2. The revision number stays the same.
  3. No application log line holds the image.
- **ICO-02** Given a 2000 × 1000 image, when an OpenCelium user uploads it, then the icon must be a 256 × 128 PNG.
  1. A smaller image keeps its size.
  2. The PNG holds no EXIF data.
  3. The EXIF orientation applies.
  4. An animated PNG gives its first frame.
- **ICO-03** Given a GIF, SVG or WebP upload, when core reads it, then the status code must be 415.
  1. Core examines the content, not only the header `Content-Type`.
  2. A damaged image, a CMYK JPEG and a JPEG with more than 30 scans also get 415.
  3. Core keeps nothing, and the old icon stays.
- **ICO-04** Given an upload larger than 5 MB, when core reads it, then the status code must be 413.
  1. A width or a height above 4096 pixels also gets 413.
  2. Core keeps nothing, and the old icon stays.
  3. A decode wait above 5 seconds gets 503.
- **ICO-10** Given a slow upload of an OpenCelium user, when this OpenCelium user sends another upload, then core must give 503.
  1. The code is `icons-busy`, and core does not read the second body.
  2. When the first upload ends in time, core reads the second upload.
  3. The read, the removal, a refusal with 404 or 403, and other OpenCelium users do not wait.

### The read and the removal

- **ICO-05** Given an invoker icon, when an OpenCelium user with `view` reads it, then the response must hold the PNG.
  1. The header `ETag` gives the fingerprint.
  2. An invoker without an icon gives the status code 404.
  3. An unknown kind also gives the status code 404.
- **ICO-06** Given an invoker icon, when an OpenCelium user with `edit` removes it, then `icon` must be `null`.
  1. The status code is 204, also without an icon.
  2. A read of the icon gives the status code 404.

### The invoker

- **ICO-07** Given an invoker with an icon, when an OpenCelium user deletes the invoker, then core must delete the icon.
  1. An upload with `replace=true` and a change keep the icon.
  2. The XML download holds no icon.
- **ICO-08** Given `view`, when an OpenCelium user sets or removes an invoker icon, then the status code must be 403.
  1. Without access, the status code is 404, the same as for an unknown invoker key.
  2. 404 and 403 come before 413 and 415, but not before the 415 for a multipart request.
  3. After a lock, the owner of the invoker also gets 403, and the icon stays.

### The OpenCelium user

- **ICO-09** Given the icon of OpenCelium user A, when OpenCelium user B reads it, then the response must hold the PNG.
  1. `GET /api/auth/me` of A gives the fingerprint in `icon`.
  2. Only A sets and removes the icon. After a lock, A gets 403, and the icon stays.
  3. B in another tenant gets the status code 404.

## Out of scope
- The kinds `connectors` and `workflows`. The connectors spec and the workflows spec add them to the endpoint.
- The icons of groups and the logo of the application.
- A gallery of icons, and icons that OpenCelium supplies, for example from the Service Portal.
- An icon in the invoker file. The converter of the invokers-legacy-format spec removes the old `icon` element.
- The migration of the icon files of OpenCelium 5.
- The icon of a deleted OpenCelium user. The user-management spec gives it.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 11, 13, 15, 16, 18, 19, 21, 22, 23, 25, 36, 40 and 41 of the architecture document.

A new decision is necessary for the icons of each feature: the storage, the endpoint, the access rule and the revision number. The architect agent drafts it.

## Open questions
1. Which RBAC role do the endpoints of this feature need? Assumption until the answer comes: none, a session JWT is sufficient (assumption).
2. How does the frontend get the user ID and the fingerprint of another OpenCelium user? Assumption until the answer comes: the user-management spec gives them in a list of the OpenCelium users (assumption).
