# Workflow templates: the legacy format

## User story
As an OpenCelium user with template files of an earlier OpenCelium version, I want core to convert them at the upload, so that I can use them again.

## Context
Customers keep template files of OpenCelium 4 and 5 in another format. Sections 3.4 and 6.1 of the architecture document apply.

## Scope
An **old template file** is a JSON object with the field `connection` and without the field `format`. The upload of the workflows-templates spec also takes it. The **converter** makes a template file of `format` 1 from it, in memory. Then each rule of that upload applies, also its size limits for the 2 files. Core does not keep the old file.

The workflows-templates-legacy-logic spec converts the conditions, some LOOPs and the scripts. A part without a conversion rule gets a stop script.

**The refused files.** These files get 400, and core keeps nothing:

1. The `version` is below 4.4, or it is missing. The code is `unknown-template-format`. An OpenCelium 5 installation can convert such a file (assumption).
2. The steps give no order: an index is missing or incorrect, occurs 2 times, or has no IF or LOOP above it. Or the `to` of a field binding names no known method, or no field of its body (assumption). The code is `invalid-old-template`. The error has the `index` of the step, or `null` without one.
3. A field binding fills a method without a body, or with a body without `fields`. Such a file is damaged, and core cannot know the other fields of the body. The code is `incomplete-old-template`.
4. The converted template file still breaks a rule of the upload, for example with its name or a number of its parts. The error has the path there.

The error `incomplete-old-template` tells the OpenCelium user the step, the cause and the repair (assumption):

```json
{
  "code": "incomplete-old-template",
  "detail": "This step has no body in the old template file, so the file is not complete. Make the template again in the earlier OpenCelium version, and upload the new file.",
  "index": "1_0",
  "step": "Create ticket"
}
```

The field `step` is the old `label` of the method, or else its old name, cut to 100 characters.

**The stop script.** Some old parts have no equal part in a workflow. The converter puts a **stop script** there: a script that always stops with an error. A wrong value can damage data in an external system.

```json
"title": { "$oc_script": {
  "code": "// RESULT_VAR = VAR_0.strip()\nthrow new Error('Not converted: a Python script. Replace this script.');"
} }
```

- The code has the cause. An old script, condition or reference is in it as a comment, with all its lines. A comment above the limit of a script is cut off.
- No other old text is in the code. It can be a credential, and core finds none in code.
- Where a field accepts no script, a `script` node with the stop script stands directly before the node. The field is then absent.
- Each part that a save refuses also becomes a stop script, for example a reference to a later node or a typed credential in `Authorization`.
- A run stops there before the request of that node. The OpenCelium user repairs the place in the new workflow.
- In the cloud mode without a script service, a save refuses each script (workflows-scripts spec). Thus core refuses a file that needs a stop script.

**The conversion warnings.** The response of the upload has them in `warnings`, before the warnings of the workflows-templates spec, 100 or less together. Each has the `alias`, the `path`, a code and a fixed message without a value of the file. Core does not store them, because each stop script stays visible in the workflow.

| Code | Case |
|---|---|
| `stop-script` | The converter added a stop script. |
| `part-removed` | The converter removed a part, and a rule below names this warning. |

**The template.**

| Old part | Converted part |
|---|---|
| `name`, `description` | The same field |
| `fromConnector`, `toConnector`, and `connector` of a method | A connector place for each different `connectorId` in each of them, if it has an `operation` node. The names follow the rule of the make, for example `connector_1`. |
| The invoker name of a connector | `invoker` of the place, or `null` when it is missing or incorrect |
| A `dataAggregator` other than 0 | Removed, with the warning `part-removed` |
| Each other part, for example `link`, `license`, `ui` and the sample responses | Removed |

The converted `draft` has no `layout`, because most old files have no positions (assumption).

**The order.** An old step is a method, an IF or a LOOP. It has an index, for example `1_0_2`. The numbers give the order, and a longer index is in the IF or the LOOP of the shorter one. The steps of `fromConnector` come before the steps of `toConnector`.

- A method becomes an `operation` node, and its `operation` is the ID that the invokers-legacy-format spec gives to the old name. A method with the type `HTTP_REQUEST` becomes a `request` node.
- The alias of a method is this ID with `_` and the lowest available number, for example `cmdb_objects_read_1`. A long ID is cut to keep the limit of an alias.
- `name` is the old `label`, or else the old name, cut to 100 characters.
- An IF becomes `if_1`, a LOOP becomes `loop_1`, and a new script node becomes `script_1`. The steps in an IF go into `then`.
- A method with the type `WEBHOOK` becomes a stop script.
- A `jump` and an entry of `globalWrites` become a stop script directly after the node.

**The request.**

- The header and the fields of the body keep their names and values, also a `{token}`.
- The query of the old URL goes into `query`, with the decoding rules of the invokers-legacy-format spec. A name that occurs 2 times gets a list of its values.
- An XML body becomes a stop script, because the engine cannot write XML.
- Some texts get an escape: `{##` for `{#`, and `\:` for a `:` in the path of `url`.
- The full parameter, header or field with `@{offset}` or another `@{x}` is removed, with the warning `part-removed`. The invoker operation then gives the target of the paging (workflows-request spec), but no other value, for example no `@{limit}`.

**The references.** An old reference names a method by its color:

| Old reference | Converted reference |
|---|---|
| `#FFCFB5.(response).body.$.result[0].id` | `{#getUser_1.rs.body.$.result[0].id}` |
| `(request)` in place of `(response)` | `rq` in place of `rs` |
| `(response).header.$.X`, `(response).status` | `rs.header.$.X`, `rs.status` |
| `success.` in place of `body.$.` | `body.$.` |
| `result[]` | `result[*]` |
| `result[i]`, with the letter of a `for` LOOP around the reader | `result[{#loop_1.index}]` |
| `$poolId`, `amp:ap`, and each other name that a path permits only in quotes | `['$poolId']`, `['amp:ap']` |
| `{{global.limit.max}}` | `{#global.limit.$.max}` |
| `${ticketId:string}` as a full value of `query`, `header` or `body` | The expression `text({#webhook.body.$.ticketId} orElse {#webhook.query.$.ticketId})`. A path with 2 names or more, or with an index, reads only the body. |

- **The type of a webhook value.** `string` gives `text`, `number` and `integer` give `number`, and `boolean` gives `boolean`. Each other type, or no type, gives no function.
- **2 LOOPs with the same letter.** When they are around the reader, the letter is that of the outer LOOP, as in the old engine.
- **A finished LOOP.** The reader can be in another LOOP than the method. The old engine then reads the round with the same number. Thus the round selector is `{#loop_2.index}` of the LOOP of the reader at the same depth. Without such a LOOP, the place gets a stop script.
- **A method without an execution.** The old engine then gives an empty value. Thus a reference into an IF or a finished LOOP that is not around the reader gets `?`. But in the path of `url` it gets none, because a request without the ID can change another object.
- **A missing field.** Without `?`, it stops the run, as in the old engine. With `?`, the value is `null`.
- An unknown color or letter, `fail.` or another form gives a stop script. A path into an XML response does too, because a path reads only JSON.

**The LOOPs and the field bindings.**

- A LOOP `for` with a reference gets this reference in `items`.
- A LOOP `for` with a webhook value gets its expression in `items`, for example `{#webhook.body.$.ids} orElse {#webhook.query.$.ids}`. With the type `string`, `number`, `integer` or `boolean`, it gets a stop script, because such a value is no list (assumption).
- A field binding fills the field of `to` from the references of `from`, also when the body shows another value there.
- Without a script, or with only `RESULT_VAR = VAR_0;`, the field gets the reference of `VAR_0`. The line `//var VAR_0 = ...;` of `expertVar` gives this reference, as in the old engine. Without lines for the variables, `from` gives it (assumption). A binding without a script and with 2 references gives a stop script.

**The sample files.** The repository holds sample files of OpenCelium 4 and 5 with each kind of old part, and their expected files. The reviewer makes sure that they have no customer data, host name or credential.

**Accepted risks.**

- A converted workflow can give another result, for example `null` in place of an empty text. The OpenCelium user must do a test of it.
- A run sends each request before a stop script, and then fails. The external systems then have only a part of the data.
- Another OpenCelium user finds the stop scripts only in the nodes or in a failed run.
- Without paging in the invoker operation, a node with a removed `@{offset}` sends only 1 request, and the run has only the first page.
- When 2 operation names of an invoker give the same ID, a node can get the paging of the other operation.

## Acceptance criteria

### The upload

- **WTL-01** Given an old template file, when an OpenCelium user uploads it, then the status code must be 201.
  1. The download gives a template file of `format` 1.
  2. A name in use gets 409.
  3. No application log line has a value of the file.
- **WTL-02** Given an old template file without a correct order, when an OpenCelium user uploads it, then core must refuse it.
  1. The error has the index.
  2. A `version` below 4.4 gets `unknown-template-format`.
  3. A field binding without a known method gets `invalid-old-template`.
  4. Without a body, it gets `incomplete-old-template`.

### The stop script

- **WTL-03** Given a part without an equal part, when core converts it, then a stop script must be there.
  1. The response has the warning `stop-script` for that place. A read does not have it.
  2. A run stops there without the request of that node.
- **WTL-04** Given a typed credential in the header `Authorization`, when core converts the file, then no part must hold its value.
  1. A stop script node stands before the node.

### The rules of the converter

- **WTL-05** Given old steps with indexes, when core converts the file, then the nodes and the order must follow their rules.
  1. Each different connector with an `operation` node gives 1 connector place.
  2. A jump gives a stop script after its node.
- **WTL-06** Given an old request, when core converts the file, then its header, query and body must follow their rules.
  1. A paging value gives `part-removed`.
  2. An XML body gives a stop script.
- **WTL-07** Given an old reference, when core converts the file, then the new reference must follow the table.
  1. In another LOOP, it reads the round with the same number.
  2. An unknown color gives a stop script.
  3. A LOOP over a webhook value without a type, or with the type `array`, gets its expression in `items`.
- **WTL-08** Given a field binding that only copies a value, when core converts it, then the field must get the reference.

### The sample files

- **WTL-09** Given each sample file, when core converts it, then the result must be equal to its expected file.
  1. A use with a connector for each place, and with its global variables, makes a workflow.

## Out of scope
- The conversion of a condition, a LOOP with `forin` or `SplitString`, and a script (workflows-templates-legacy-logic spec).
- The conversion of the workflows in the database of an earlier OpenCelium version (the migration).
- An upload of 2 files together.
- The invokers, the connectors and the global variables that an old template file names. The OpenCelium user makes them first.
- The screens of the frontend.

## Decisions that apply
Decisions 6, 13, 19, 23, 37, 39, 43, 55, 61, 62, 64, 65, 68, 69, 80 and 81.

## Open questions
None.
