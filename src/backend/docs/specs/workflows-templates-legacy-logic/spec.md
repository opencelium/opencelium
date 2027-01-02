# Workflow templates: the legacy logic

## User story
As an OpenCelium user with template files of an earlier OpenCelium version, I want core to convert the conditions, LOOPs and scripts in them, so that my workflows run again without much repair.

## Context
The workflows-templates-legacy-format spec converts the steps, the requests and the references of an old template file. Most of these files also have conditions and JavaScript code, and each one without a conversion rule must have a repair before a run starts. Sections 3.4 and 6.1 of the architecture document apply.

## Scope
This spec gives the converter the rules for the conditions, the other LOOPs and the scripts. The workflows-templates-legacy-format spec gives the upload, the stop script, the conversion warnings and the references. Where the old engine gives a result, a converted part gives the same result, apart from the accepted risks. A part that these rules do not name gets a stop script.

**The conditions.** The old text in `expression` becomes the expression in `condition`:

```text
old:       {%#FFCFB5.(response).body.$.[i].name%} AllowList 'WEB%,DB%'
converted: ({#getHosts_1.rs.body.$[{#loop_1.index}].name} like 'WEB*') || ({#getHosts_1.rs.body.$[{#loop_1.index}].name} like 'DB*')
```

In the table, `a` is a reference or a typed value. A `list` is a reference with `[*]` or `[]`, or a webhook value with the type `array`.

| Old condition | Converted condition |
|---|---|
| `&&`, `\|\|`, `!`, parentheses | The same |
| `a = b`, `a != b` | `a == b`, `a != b` |
| `a = 'true'`, `a = 'false'`, `a = 'null'` | `a in [true, 'true']`, and the same form for the other 2. The old engine compares them as texts. |
| `a < b`, `a <= b`, `a > b`, `a >= b` | The same |
| `a IsNull`, `a NotNull` | `a !exists`, `a exists` |
| `a IsEmpty`, `a NotEmpty` | `a empty`, `a !empty` |
| `list Contains a`, `a Contains list` | `list contains a`, `a in list` |
| `list ContainsSubStr a` | `join(compact(list), ' \| ') contains a` |
| `a Contains b`, `a ContainsSubStr b`, without a list | `a contains b` |
| `a PropertyExists 'x'` | `a contains 'x'` |
| `a Like 'x%'` | `a like 'x*'` |
| `a AllowList 'x%,y'` | `(a like 'x*') \|\| (a like 'y')`. A comma or a line feed divides the list. |
| `a RegExp 'x'`, `a Matches 'x'` | `a matches 'x'` |
| `a IsTypeOf 'NUM'`, `a IsTypeOf NUM` | `type(a) in ['number', 'null']`. `STR` gives `'text'`, `BOOL` gives `'boolean'`, and `ARR` gives `'list'`. |

- `NotContains`, `NotContainsSubStr`, `PropertyNotExists`, `NotLike` and `DenyList` give the opposite, with `!`.
- The converter adds parentheses where the new language needs them, for example after `!`. It also adds them where the 2 languages have a different sequence of the operators.
- **The typed values.** A text in `'` or `"` becomes a text in `'`, with `\'` and `\\` for these 2 characters. At `=`, `!=`, `<`, `<=`, `>` and `>=`, a text that is a JSON number becomes a number. The reason: the old engine compares `'5.0'` and `'5'` as numbers.
- **A text with references.** `"%{%#FFCFB5...%}%"` becomes `concat('*', {#...}, '*')`. A text that is only 1 reference becomes this reference.
- **The patterns.** In `Like`, `NotLike`, `AllowList` and `DenyList`, `%` is each text and `_` is each 1 character. A `*` is only a character. Thus a pattern with `_` or `*` becomes `matches` with an equal regular expression that ignores capital letters.
- **The webhook values.** They get the expression of the workflows-templates-legacy-format spec, in parentheses. Before `exists` and `empty`, the expression has no type function, because such a function accepts no missing value.

These conditions get a stop script as the full `condition`:

1. A condition with a date function, for example `current_date()`, or with a typed date after `<`, `<=`, `>` or `>=`. An expression has no dates.
2. A converted condition that a save refuses, for example with a reference in a pattern of `matches`.
3. A condition with a placeholder outside quotes, with an unknown operator, or with an incorrect form.
4. `Contains` with a list on the 2 sides, or `ContainsSubStr` with a list on the right side (assumption). The same applies to the opposite operators. The old engine stops the run at 2 lists.
5. `AllowList` or `DenyList` with only a reference as its patterns (assumption). The converter cannot divide a value into patterns.

**The other LOOPs.**

| Old LOOP | `items` |
|---|---|
| `forin` with a reference | The expression `entries(...)` with the reference. A webhook value with the type `string`, `number`, `integer` or `boolean` gives a stop script, because it is no object (assumption). |
| A reference with `SplitString ';'` | A script that divides the text at each `;`. The old engine ignores empty parts at the end, so the script removes them. An empty text and `null` give no round. |

The old engine reads the separator as a regular expression. Thus a separator with a special character, for example `'|'` or `'.'`, gives a stop script (assumption). A reference to the part of such a LOOP is converted, so only `items` needs a repair.

An old reference can read the element of such a LOOP. Its letter is `i` in this table:

| Old reference | LOOP | Converted reference |
|---|---|---|
| `obj['i']~`, `${obj[i]~}` | `forin` | `{#loop_1.item.$.key}` |
| `obj['i']`, `obj['i'].name` | `forin` | `{#loop_1.item.$.value}`, `{#loop_1.item.$.value.name}` |
| `field[i]~` | `SplitString` | `{#loop_1.item}` |

The converted reference is correct only when the LOOP and the reference read the same object or text. Each other combination gets a stop script.

**The scripts.** A field binding with JavaScript code becomes a `$oc_script` object in its field:

```json
"memory": { "$oc_script": {
  "inputs": { "VAR_0": "{#getVm_1.rs.body.$.memory}" },
  "code": "var RESULT_VAR = null;\nvar mem = VAR_0 / 1024;\nRESULT_VAR = mem | 0;\nreturn RESULT_VAR;"
} }
```

- The old code stands between a declaration of `RESULT_VAR` and its `return`. Thus code that never writes `RESULT_VAR` gives `null`.
- Each line `//var VAR_0 = ...;` of `expertVar` gives 1 input. When 2 lines have the same variable, the last one counts, as in the old engine. Without these lines, the sequence of `from` gives `VAR_0`, `VAR_1` and so on.
- Only `ref("...")` changes in the old code. It becomes the name of a new input, for example `REF_0`.

These scripts get a stop script:

1. A script in another language than JavaScript, or without a language. A script that only copies a value becomes the reference in each language.
2. Code that core refuses at a save, for example because of a syntax error.
3. Code that changes a global variable with `set(...)`, or that reads one as a function, for example `VAR_1(VAR_0)`. Code that has a `ref(...)` in another form than `ref("...")`.
4. A script whose `expertVar` has a line in another form than `//var VAR_0 = ...;` or `//var RESULT_VAR = ...;` (assumption).

**Accepted risks.**

- Old code can use a function that the script engine does not have, for example `print`. The run then stops at that script.
- The script engine uses the strict mode. Thus old code that writes a variable without a declaration stops the run (assumption). No sample file has such code.
- `RESULT_VAR` with `undefined`, `NaN` or an infinite number stops the run (workflows-scripts-run spec).
- The old engine uses the time zone of its computer for a `Date`. The script engine uses the time zone of the workflow (workflows-scripts-run spec).
- A comparison of 2 references compares 2 texts as texts, also `'5.0'` and `'5'`. A text and `true`, `false` or `null` are different values. The old engine compares numbers, and then texts. It compares the elements of a list as texts. It compares a full list or an object as its JSON text, also with the text `[]`. There, the sequence of the fields is important (assumption).
- `IsNull` of the old engine also accepts the text `null`, and `IsEmpty` the text `[]`. `!exists` and `empty` do not.
- Some rare forms have another meaning in the new language, for example the number `'+5'` or the pattern `[a-z&&[^b]]` of `RegExp`. A number with more than 17 digits is not rounded.
- Without `[*]`, the converter does not know that a value is a list. Then `ContainsSubStr` finds only a full element, and a text before `Contains` with such a list stops the run.
- The old engine reads `true` and `false` as texts at the operators for patterns and parts of a text. In the new language, the run stops there (assumption).
- `AllowList` and `DenyList` compare the elements of a list. The old engine compares the JSON text of the list (assumption).
- `list ContainsSubStr a` can give `true` for an empty text, a space or `|` in `a`, because `join` adds ` | ` (assumption).
- `Like` ignores the capital letters of all languages, and the old engine only those from `A` to `Z` (assumption).
- A webhook value `null` stops the run in a comparison. The old engine gives a result for `=` and `!=` (assumption).
- A reference in `'`, and a webhook value or a global variable in a text, get their value. The old engine keeps the text (assumption).
- A `null` in a text with references or in a `forin` LOOP stops the run, because `concat` and `entries` accept no `null`.
- A `forin` LOOP over a list stops the run, because `entries` accepts only an object.
- A webhook value `null` with the type `string` stops the run at a `SplitString` LOOP, because `text` accepts no `null` (assumption).
- `<`, `<=`, `>` and `>=` compare only numbers. When 2 references give dates, the run stops at that condition.
- A value of a reference in a pattern can hold `%`, `_`, `*` or a comma. Then `like` can give another result than the old engine.
- A typed credential in old code stays in the code, as in the old template file. Core does not find it.

## Acceptance criteria

### The conditions

- **WTG-01** Given an old condition of the table, when core converts it, then `condition` must have the form there.
  1. `!`, `&&` and `||` keep the sequence of the old engine.
  2. A webhook value in a condition becomes an expression.
- **WTG-02** Given a pattern with `_` or `*`, when core converts the condition, then it must become `matches`.
  1. `_` agrees with each 1 character. `*` agrees only with `*`.
  2. Capital and small letters stay equal.
- **WTG-03** Given a condition with a date function, when core converts the file, then `condition` must be a stop script.
  1. An unknown operator and a converted condition that a save refuses give one too.

### The LOOPs

- **WTG-04** Given a LOOP with `forin`, when a run executes it, then each field of the object must give 1 round.
  1. The references give the name and the value of the field.
- **WTG-05** Given a LOOP with `SplitString`, when a run executes it, then each part must give 1 round.
  1. An empty part at the end gives no round.
  2. The separator `'|'` gives a stop script.

### The scripts

- **WTG-06** Given old JavaScript code, when a run executes the converted script, then the field must get the value of `RESULT_VAR`.
  1. Code that never writes `RESULT_VAR` gives `null`.
  2. Each `VAR_0` has the value of its reference.
- **WTG-07** Given a Python script, when core converts the file, then the field must get a stop script.
  1. Code with a syntax error or with `set(...)` gives one too.

### The sample files

- **WTG-08** Given each sample file, when core converts it, then the result must be equal to its expected file.
  1. Each condition and each script without a stop script passes the check of a save.

## Out of scope
- The upload, the steps, the requests and the other references (workflows-templates-legacy-format spec).
- Dates in an expression.
- A change of old code to a simpler expression, for example `parseInt(VAR_0)` to `number(...)`.
- The run of an old script with the old script engine.
- The conversion of the workflows in the database of an earlier OpenCelium version (the migration).

## Decisions that apply
Decisions 6, 61, 62, 64, 65, 68, 69, 71, 80 and 81.

## Open questions
None.
