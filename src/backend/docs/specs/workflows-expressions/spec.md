# Workflows: the expressions

## User story
As an OpenCelium user, I want to write conditions and calculated values in a workflow, so that a node uses the correct data without a script.

## Context
A workflow holds expressions in OCEL, the OpenCelium Expression Language (workflows spec). An expression with an error cannot run, so core refuses it at the save. The engine uses the same language. Sections 3.3, 3.4 and 6.1 of the architecture document apply.

## Scope
This spec gives the language and its check. The check is a part of each save and of the check endpoint of the workflows spec. It calculates no value.

An expression is the text of `condition`, of `items` or of `$oc_expr`:

```text
{#loop_1.item.$.state} == 'open' && {#loop_1.item.$.tags} contains 'vip'
{#getTickets_1.rs.body.$.result[*]}
lower({#loop_1.item.$.email} orElse 'none')
```

A `$oc_expr` object is the value of 1 path parameter, 1 query parameter or 1 header. It can also be the full `body` or a value in it.

**The values.**

| Value | Form |
|---|---|
| Reference | The form of the workflows spec |
| Text | In single quotes. `\'` gives a quote, and `\\` gives a backslash. Another character after `\` is a syntax error. |
| Number | The JSON form, for example `-1.5` |
| Fixed word | `true`, `false`, `null` |
| List | `['open', 'new']`, with 0 elements or more |
| Function | `name(...)` with its arguments |

- Core reads an expression from left to right. A quote in a reference starts no quoted text.
- In a quoted text, `{#`, `{##` and a placeholder `{name}` keep their characters. Outside a quoted text, `{##` and a placeholder are syntax errors.
- The engine reads no reference and replaces no placeholder in the result of an expression.
- An argument and an element of a list are expressions. Parentheses make a group.
- Spaces, tabs, line feeds and carriage returns can be between 2 parts. They are necessary only between 2 words or numbers.
- Capital letters and small letters are different in each word.

**The operators.** Level 1 applies first: `1 == 2 orElse 3` is `1 == (2 orElse 3)`. An operator of level 2 cannot follow another one without parentheses, so `1 < 2 < 3` is a syntax error.

| Level | Operator | Result |
|---|---|---|
| 1 | `orElse` | The left value. When it is missing or `null`, the right value. |
| 2 | `==`, `!=` | The comparison of 2 values. Values of different types are not equal. |
| 2 | `<`, `<=`, `>`, `>=` | The comparison of 2 numbers |
| 2 | `contains`, `notContains` | A search for an element in a list, or for a part in a text |
| 2 | `startsWith`, `endsWith` | The comparison of the start or the end of a text |
| 2 | `in`, `notIn` | A search for the left value in the list on the right |
| 2 | `matches` | `true` when the full text agrees with the pattern on the right |
| 2 | `exists`, `notExists` | After 1 value: `exists` is `false` for a missing value and for `null` |
| 2 | `isEmpty`, `isNotEmpty` | After 1 value: a text, a list or an object without content is empty, and also `null` (assumption) |
| 3 | `&&` | `true` when the 2 sides are `true` |
| 4 | `\|\|` | `true` when 1 side is `true` |

- `&&` and `||` do not read the right side when the left side gives the result.
- Only `number`, `text`, `boolean` and the functions for JSON change the type of a value.
- A missing value is an error at an execution. The exceptions are `orElse`, `exists`, `notExists` and a reference with `?`.
- A **pattern** is 1 quoted text directly after `matches`. After the change of `\'` and `\\`, its text is a regular expression of the RE2 syntax (assumption). Thus `'\\d+'` finds digits.

**The functions.**

| Function | Result |
|---|---|
| `number(v)`, `text(v)`, `boolean(v)` | The value in that type |
| `lower(t)`, `upper(t)`, `trim(t)` | The text in small letters, in capital letters, or without white space at its 2 ends |
| `replace(t, old, new)` | The text with `new` at each place of the text `old` |
| `concat(t, t, ...)` | 1 text from 2 texts or more |
| `split(t, separator)`, `join(list, separator)` | A list from a text, or a text from a list. The separator is a text. An empty text gives an empty list. |
| `length(v)` | The number of characters or of elements |
| `first(list)`, `last(list)` | The first or the last element that is not `null` |
| `compact(list)`, `unique(list)`, `flatten(list)` | The list without `null`, without repeated elements, or with 1 level less |
| `sum(list)` | The sum of the numbers |
| `entries(object)` | A list with a `key` and a `value` for each field |
| `parseJson(t)`, `toJson(v)` | A value from a JSON text, or the opposite |
| `base64(t)`, `fromBase64(t)` | The Base64 form of a text, or the opposite |

**The errors.** Core refuses a save in these cases:

1. An expression does not follow the language. Examples: an empty expression, 1 `=`, a quoted text without its end.
2. A function is unknown or has a wrong number of arguments.
3. The value after `matches` is not a pattern, or the pattern is incorrect.
4. An expression or a pattern is above a limit.
5. `path`, `query` or `header` is a `$oc_expr` object. Core cannot examine the names in its result.

| Limit, a fixed value (assumption) | Value |
|---|---|
| Characters of an expression | 10,000 |
| Parentheses, lists and functions in each other | 50 |
| Characters of a pattern | 1,000 |
| Repetitions of a part of a pattern: 6 for `(a{2}){3}`, 5 for `a{2,5}`, 2 for `a{2,}` | 1,000 |

Core gives 1 of the errors 1 to 4 for each expression, for the first incorrect place. The error has the form of the workflows spec and the field `position`:

- It is the index of the first incorrect character, from 0. It counts as JavaScript counts the characters of a text. The first limit counts in the same way.
- For a missing end, it is the length of the text. For errors 2 to 4, it is the start of the function, of the value after `matches`, or of the first part above another limit.
- The message holds no part of the text.

An expression without these errors follows the rules for references and for clear-text credentials of the workflows spec. Only a reference outside a quoted text is a reference. A reference with a wrong form gets the error of the workflows spec.

**The warnings.** Core keeps the workflow with a warning in these cases:

1. A quoted text of an expression holds `{#`.
2. A text in `request` is not an expression, and `orElse` follows a reference in it.

## Acceptance criteria

- **WFE-01** Given a workflow with correct expressions, when its owner saves it, then core must keep each expression without a change.
  1. The check accepts each operator and each function of the tables.
- **WFE-02** Given an expression with 1 `=`, when its owner saves the workflow, then core must refuse it.
  1. The error gives the `position` of the incorrect character.
  2. `condition`, `items` and `$oc_expr` give the same error.
  3. The check endpoint gives the same error.
- **WFE-03** Given an expression with an unknown function, when its owner saves the workflow, then core must refuse it.
  1. A wrong number of arguments gives an error.
- **WFE-04** Given an incorrect pattern after `matches`, when its owner saves the workflow, then core must refuse it.
  1. A reference after `matches` gives an error.
- **WFE-05** Given an expression above a limit, when its owner saves the workflow, then core must refuse it.
  1. A pattern above a limit gives an error.
- **WFE-06** Given an expression with a reference to a later node, when the owner saves, then core must refuse the workflow.
  1. The same reference in a quoted text gives no error.
- **WFE-07** Given only quoted text in an `Authorization` expression, when the owner saves, then core must refuse the workflow.
  1. A placeholder in the quoted text gives the same error.
  2. A `$oc_expr` object as the full `header` gives an error.
- **WFE-08** Given an expression with `{#` in a quoted text, when the owner saves, then the response must have a warning.
  1. A read gives the same warning.
  2. `orElse` after a reference in a text that is not an expression gives a warning.

## Out of scope
- The calculation of a value, the errors of an execution, and the type that each field accepts. They are a part of the engine.
- A preview of a result with sample data.
- Arithmetic operators, variables, scripts and functions that an OpenCelium user defines.
- The functions for files.

## Decisions that apply
Decisions 3, 8, 9, 13, 19, 23, 37, 38, 61, 62, 64 and 65.

A new decision is necessary for the form of OCEL and its place in the engine library. It closes the open decision "The relation of the placeholder of an invoker and OCEL": a placeholder and a step reference are not OCEL. It changes the clause of decision 62 on the placeholders, for the text of an expression only. The architect agent drafts it.

## Open questions
1. Does OCEL need functions for dates? Assumption until the answer comes: no, a later feature adds them to the table (assumption).
2. Can a pattern come from a reference? Assumption until the answer comes: no, so core examines each pattern at the save (assumption).
3. Is an operator `!` necessary? Assumption until the answer comes: no, because most word operators have an opposite (assumption).
