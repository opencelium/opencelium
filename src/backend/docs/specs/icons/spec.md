# Icons

## User story
As an OpenCelium user, I want an icon for my invokers and for myself, so that the OpenCelium users of my tenant find an invoker and a colleague fast.

## Context
The frontend shows an icon next to each invoker and each OpenCelium user. An icon comes from an image that a person uploads, and a photo of a person is personal data. Thus core keeps only a small clean copy in the tenant database and gives it only to the OpenCelium users of the tenant. Sections 3.4, 6.3, 6.6 and 6.7 of the architecture document apply.

## Scope
Each endpoint of this feature reads and writes only the icons of the current tenant (decision 15). Each endpoint is a protected endpoint, and core gives no icon without a session JWT.

**The endpoints.**

| Endpoint | Function | Access |
|---|---|---|
| `PUT /api/invokers/{key}/icon` | Sets the icon of the invoker | `edit` |
| `DELETE /api/invokers/{key}/icon` | Removes the icon of the invoker | `edit` |
| `GET /api/invokers/{key}/icon` | Gives the icon of the invoker | `view` |
| `PUT /api/users/me/icon` | Sets the icon of the current OpenCelium user | The current OpenCelium user |
| `DELETE /api/users/me/icon` | Removes the icon of the current OpenCelium user | The current OpenCelium user |
| `GET /api/users/{id}/icon` | Gives the icon of the OpenCelium user with the user ID `{id}` | Each OpenCelium user of the tenant |

- The access levels and the rules for a refused request are in the invokers-access spec.
- Core examines the access before the image. Thus 404 and 403 come before 413 and 415.
- No other endpoint sets an icon.

**The upload.** The body of a `PUT` request is the image, with the header `Content-Type` `image/png`, `image/jpeg` or `image/webp`. Core examines the real content of the body, not only the header. The content gives the format, so a JPEG body with the header `image/png` is valid. These limits are fixed and are not settings:

| Rule | Value | Status code |
|---|---|---|
| The size of the body | 5 MB (5,242,880 bytes) or less | 413 |
| The width and the height of the image | 4096 pixels or less | 413 |
| The format of the content | PNG, JPEG or WebP | 415 |

- An SVG file, a GIF file and a damaged image get the status code 415.
- A header `Content-Type` with another value also gets 415.
- A refused upload keeps nothing, and the old icon stays.
- No application log line holds the image.

**The clean copy.** Core decodes the upload in memory and keeps only a new PNG:

1. The PNG fits in 256 × 256 pixels. Core keeps the aspect ratio and does not make a smaller image larger.
2. Core rotates the image by its EXIF orientation. Thus a photo from a phone does not show on its side.
3. The PNG holds no metadata of the upload, for example no EXIF data and no GPS position.
4. A transparent area stays transparent.
5. Of an animated image, core keeps only the first frame.
6. Core writes the upload to no disk and keeps no copy of it.

**The fingerprint.** The fingerprint is a text that core calculates from the kept PNG. 2 equal PNG files give the same fingerprint, and a different PNG gives a different fingerprint.

- The response to a `PUT` request has the status code 200 and the body `{"icon": "<fingerprint>"}`.
- The response to a `GET` request holds the PNG, with the header `Content-Type: image/png` and the fingerprint in the header `ETag`. Without an icon, the status code is 404.
- The response to a `DELETE` request has the status code 204, also without an icon.

**The field `icon`.** These responses hold the field `icon`, with the fingerprint or `null` without an icon:

1. Each item of `GET /api/invokers` (invokers spec).
2. `GET /api/invokers/{key}` (invokers spec).
3. `GET /api/auth/me` (authentication spec).

The field holds no URL, because the endpoint of each icon is fixed. The frontend keeps each icon by its fingerprint and reads an icon only for a new fingerprint. It reads the icon with the session JWT, because an image element of HTML sends no session JWT.

`GET /api/auth/me` holds the field because the frontend reads that response after each login. Thus the frontend shows the icon of the current OpenCelium user without 1 more request.

**The storage.** Each icon is 1 tenant document of the `icons` collection. The document holds the invoker key or the user ID, the PNG and the fingerprint. The document of an invoker holds no part of its icon.

- A request that sets or removes an icon is not a change of the invoker (invokers-edit spec). It needs no header `If-Match` and keeps the revision number.
- An upload with `replace=true` and a change keep the icon, because the invoker key stays the same.
- The XML file of a download holds no icon.
- A delete of an invoker also deletes its icon. Core deletes the invoker first. When the delete of the icon fails, no endpoint gives that icon.

**The icon of an OpenCelium user.** Only the current OpenCelium user sets and removes the icon of that OpenCelium user. Each OpenCelium user of the tenant can read it. An unknown user ID gets the status code 404, the same as an OpenCelium user without an icon. A user ID of another tenant is unknown.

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
  4. An animated image gives its first frame.
- **ICO-03** Given a GIF or SVG upload, when core reads it, then the status code must be 415.
  1. Core examines the content, not only the header `Content-Type`.
  2. A damaged image also gets 415.
  3. Core keeps nothing, and the old icon stays.
- **ICO-04** Given an upload larger than 5 MB, when core reads it, then the status code must be 413.
  1. An image with a width or a height above 4096 pixels also gets 413.
  2. Core keeps nothing, and the old icon stays.

### The read and the removal

- **ICO-05** Given an invoker icon, when an OpenCelium user with `view` reads it, then the response must hold the PNG.
  1. The header `ETag` gives the fingerprint.
  2. An invoker without an icon gives the status code 404.
- **ICO-06** Given an invoker icon, when an OpenCelium user with `edit` removes it, then `icon` must be `null`.
  1. The status code is 204, also without an icon.
  2. A read of the icon gives the status code 404.

### The invoker

- **ICO-07** Given an invoker with an icon, when an OpenCelium user deletes the invoker, then core must delete the icon.
  1. An upload with `replace=true` and a change keep the icon.
  2. The XML download holds no icon.
- **ICO-08** Given `view`, when an OpenCelium user sets or removes an invoker icon, then the status code must be 403.
  1. Without access, the status code is 404, the same as for an unknown invoker key.
  2. 404 and 403 come before 413 and 415.

### The OpenCelium user

- **ICO-09** Given the icon of OpenCelium user A, when OpenCelium user B reads it, then the response must hold the PNG.
  1. `GET /api/auth/me` of A gives the fingerprint in `icon`.
  2. Only A sets and removes the icon, through `/api/users/me/icon`.
  3. B in another tenant gets the status code 404.

## Out of scope
- The icons of connectors and workflows. Their specs give them.
- The icons of groups and the logo of the application.
- A gallery of icons, and icons that OpenCelium supplies, for example from the Service Portal.
- An icon in the invoker file. The converter of the invokers-legacy-format spec removes the old `icon` element.
- The migration of the icon files of OpenCelium 5.
- The icon of a deleted OpenCelium user. The user-management spec gives it.
- The screens of the frontend.

## Decisions that apply
Decisions 7, 11, 13, 15, 16, 18, 19, 20, 21, 22, 23, 25 and 36 of the architecture document.

The access levels of an invoker depend on the new decision of the invokers-access spec. The `icons` collection depends on the open decision on the indexes in the cloud mode.

A new decision is necessary for the storage of the icons of each feature. The architect agent drafts it.

## Open questions
1. Which RBAC role do the endpoints of this feature need? Assumption until the answer comes: none, a session JWT is sufficient (assumption).
2. How does the frontend get the user ID and the fingerprint of another OpenCelium user? Assumption until the answer comes: the user-management spec gives them in a list of the OpenCelium users (assumption).
