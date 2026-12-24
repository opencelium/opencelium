# Workflows: the expressions

## User story
As an OpenCelium user, I want to write conditions and calculated values in a workflow, so that a node uses the correct data without a script.

## Context
A workflow holds expressions in OCEL, the OpenCelium Expression Language (workflows spec). An incorrect expression cannot run, so core refuses it. The engine uses the same rules. Architecture sections 3.3, 3.4 and 6.1 apply.

## Scope
This spec gives the language, and its check at each save and in the check endpoint.

An expression is the text of `condition`, `items` or `$oc_expr`:

```text
{#loop_1.item.$.state} == 'open' && {#loop_1.item.$.tags} contains 'vip'
{#getTickets_1.rs.body.$.result[*]}
lower({#loop_1.item.$.email} orElse 'none')
```

A `$oc_expr` object is the value of 1 path parameter, query parameter or header, the full `body`, or a value in it.

**The values.**

| Value | Form |
|---|---|
| Reference | The form of the workflows spec |
| Placeholder | `{url}`, the value of a public item of the connector of the node |
| Text | In single quotes. `\'` gives a quote, and `\\` gives a backslash. Each other `\` is a syntax error. |
| Number | The JSON form, for example `-1.5` |
| Fixed word | `true`, `false`, `null` |
| List | `[]`, `['open', 'new']` |
| Function | `name(...)` |

- A quote in a reference or in a placeholder starts no quoted text. A placeholder has the form of the invoker-format spec.
- In a quoted text, `{#`, `{##` and a placeholder keep their characters. Outside a quoted text, `{##` is a syntax error.
- An expression never reads a protected or private item.
- The engine reads no reference and replaces no placeholder in the result of an expression.
- An argument and an element of a list are expressions. Parentheses make a group.
- Spaces, tabs, line feeds and carriage returns can be between 2 parts. They are necessary only between 2 words or numbers.
- Each word is case-sensitive.

**The operators.** Level 1 applies first: `1 == 2 orElse 3` is `1 == (2 orElse 3)`. An operator of level 2 cannot follow another one without parentheses, for example in `!true == false`.

| Level | Operator | Result |
|---|---|---|
| 1 | `orElse` | The left value. When it is missing or `null`, the right value. |
| 2 | `!` | Before 1 value: `false` for `true`, and `true` for `false` |
| 2 | `==`, `!=` | The comparison of 2 values |
| 2 | `<`, `<=`, `>`, `>=` | The comparison of 2 numbers |
| 2 | `contains` | A search for an element of a list, a part of a text or a field name of an object |
| 2 | `startsWith`, `endsWith` | A search at the start or the end of a text |
| 2 | `like` | The comparison with a text in which `*` is each text or none. Capital and small letters are equal. In a list, 1 match is sufficient. |
| 2 | `in` | A search for the left value in a list |
| 2 | `matches` | `true` when the full text agrees with the pattern |
| 2 | `exists` | After 1 value: `false` for a missing value and `null` |
| 2 | `empty` | After 1 value: `true` for a missing value, `null`, and a text, a list or an object without content |
| 3 | `&&` | `true` when the 2 sides are `true` |
| 4 | `\|\|` | `true` when 1 side is `true` |

- `!` directly before a word of level 2 gives the opposite: `!in`, `!empty`.
- `&&` and `||` do not read the right side when the left side gives the result.
- Values of different types are not equal. The exception is a number and its JSON form in a text: `5 == '5'` is `true`. `in` and a search in a list follow this rule. `<`, `<=`, `>` and `>=` accept such texts.
- `number`, `text`, `boolean` and the functions for JSON give a value a different type. The workflows-expressions-calculation spec tells when another function or an operator reads a value as another type.
- A missing value is an error at an execution. The exceptions are `orElse`, `exists`, `empty` and a reference with `?`. An item is also missing when it has no value, is not public, or has its value in the secret storage.
- A **pattern** is 1 quoted text directly after `matches`. After the change of `\'` and `\\`, its text is a regular expression of the RE2 syntax.

**The functions.**

| Function | Result |
|---|---|
| `number(v)`, `text(v)`, `boolean(v)` | The value in that type |
| `type(v)` | `'text'`, `'number'`, `'boolean'`, `'list'`, `'object'` or `'null'` |
| `lower(t)`, `upper(t)`, `trim(t)` | Small letters, capital letters, or no white space at the 2 ends |
| `replace(t, old, new)` | `new` at each place of the text `old` |
| `concat(t, t, ...)` | 1 text from 2 texts or more |
| `split(t, separator)`, `join(list, separator)` | A list from a text, or the opposite. The separator is a text. An empty text gives an empty list. |
| `length(v)` | The number of characters or elements |
| `first(list)`, `last(list)` | The first or the last element that is not `null` |
| `compact(list)`, `unique(list)`, `flatten(list)` | No `null`, no repeated elements, or 1 level less |
| `sum(list)` | The sum of the numbers |
| `entries(object)` | A list with a `key` and a `value` for each field |
| `parseJson(t)`, `toJson(v)` | A value from a JSON text, or the opposite |
| `base64(t)`, `fromBase64(t)` | The Base64 form of a text, or the opposite |

**The errors.** Core refuses a save in these cases:

1. An expression is empty or does not follow the language.
2. A function is unknown or has a wrong number of arguments.
3. The value after `matches` is not a correct pattern.
4. An expression or a pattern is above a limit or too large for RE2.
5. `path`, `query` or `header` is a `$oc_expr` object. Core does not examine it (assumption).
6. In a new or changed node, a placeholder of an expression names no public item of the connector. Or the node has no connector. Each incorrect name gets the same error, also without an access level on the invoker.

| Fixed limit (assumption) | Value |
|---|---|
| Characters of an expression | 10,000 |
| Parentheses, lists and functions in each other | 50 |
| Digits of a number without exponent | 34 |
| Digits of an exponent | 4 |
| Characters of a pattern | 1,000 |
| Pattern characters of a draft | 10,000 |
| Their size | 50,000 |

The size counts characters, classes and signs `|*+?`, with repetitions written out: 8 for `a{2,5}` (`aaa?a?a?`). A group counts 2. A `\p` class adds 50, and each 100 characters of a range 1, both 1 time. Above the last 2 limits, core examines no more expressions.

For each expression, core gives 1 of the errors 1 to 4, or else error 6 for the first incorrect placeholder. Each has the form of the workflows spec and a `position`:

- The index of the first incorrect character, from 0. It and the limits count characters as JavaScript does.
- For a missing end: the text length.
- For error 2, 3, 4 or 6: the start of that part.
- The message holds no part of the text.

For a node with a connector, core gives error 6 and warning 2 only with `execute` on it.

An expression without errors 1 to 4 follows the rules of the workflows spec for references and clear-text credentials. Only a reference or a placeholder outside a quoted text counts.

**The warnings.** Core keeps the workflow with a warning in these cases:

1. A quoted text of an expression holds `{#`.
2. A node without a change has error 6.

## Acceptance criteria

- **WFE-01** Given a workflow with correct expressions, when its owner saves it, then core must keep each expression without a change.
  1. The check accepts each value, operator and function of the tables.
- **WFE-02** Given an expression with 1 `=`, when its owner saves the workflow, then core must refuse it.
  1. The error gives the `position` of the incorrect character.
  2. `condition`, `items`, `$oc_expr` and the check endpoint give the same error.
- **WFE-03** Given an expression with an unknown function, when its owner saves the workflow, then core must refuse it.
  1. A wrong number of arguments gives an error.
- **WFE-04** Given an incorrect pattern after `matches`, when its owner saves the workflow, then core must refuse it.
  1. A reference after `matches` gives an error.
- **WFE-05** Given an expression or a pattern above a limit, when its owner saves the workflow, then core must refuse it.
- **WFE-06** Given an expression with a reference to a later node, when the owner saves, then core must refuse the workflow.
  1. The same reference in a quoted text gives no error.
- **WFE-07** Given only quoted text in an `Authorization` expression, when the owner saves, then core must refuse the workflow.
  1. A placeholder in the quoted text gives the same error.
  2. A `$oc_expr` object as the full `header` gives an error.
- **WFE-08** Given an expression with `{#` in a quoted text, when the owner saves, then the response must have a warning.
  1. A read gives the same warning.
- **WFE-09** Given a placeholder of a protected item in an expression, when the owner saves, then core must refuse the workflow.
  1. An unknown item gives the same error.
  2. A placeholder in `condition` gives the same error.
  3. A node without a change gets a warning.

## Out of scope
- The calculation of a value, the errors of an execution, and the type that each field accepts.
- Arithmetic operators, scripts, and functions for dates and files.

## Decisions that apply
Decisions 3, 8, 9, 13, 19, 23, 36, 37, 38, 44, 46, 48, 61, 62, 64, 65 and 68.

## Open questions
None.
