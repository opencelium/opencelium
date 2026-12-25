# Workflows: the calculation of expressions

## User story
As an OpenCelium user, I want each expression to give the correct value during a run, so that each node uses the correct data.

## Context
Core refuses an incorrect expression at a save (workflows-expressions spec). An API can send `null`, no value or a number as a text, so the result of these cases must be clear. The execution-data spec gives the value of each reference and of each placeholder. Architecture sections 3.3, 6.1, 6.4 and 6.5 apply.

## Scope
The **calculation** reads 1 correct expression with the values of a run. Its **result** is 1 JSON value or 1 error. The workflows-expressions spec gives the operators and the functions. This spec gives the cases that its tables do not show.

| Expression | Permitted value |
|---|---|
| `condition` | `true` or `false` |
| `items` | A list. `null` gives 0 rounds. |
| `$oc_expr` | Each JSON value |

The calculation goes from left to right and stops at the first error. It asks for a value only when necessary (decision 68). Thus a right side of `&&`, `||` or `orElse` that it does not read gives no error.

**A missing value.**

- A reference with `?` gives `null` for a missing value.
- `orElse`, `exists` and `empty` accept a missing value only directly on their side, also in parentheses. `lower({#getUser_1.rs.body.$.email}) exists` gives an error for a missing `email`.
- When the last side of `orElse` is missing, the result is missing, with the `reason` and the `position` of that side.
- No operator hides an error of the execution data.

**Equal values.**

- Numbers are exact: `1 == 1.0` is `true`.
- Lists are equal with equal elements in the same order. Objects are equal with the same fields and equal values, in each order.
- `5 == '5.0'` is `true`, because the text is a form of the number. `'5' == '5.0'` compares 2 texts and is `false`. The same rule applies to elements and fields: `[5] == ['5']` is `true`.
- `<`, `<=`, `>` and `>=` always compare numbers: `'5' < '10'` is `true`.
- A text with an exponent that is too large or too small for the calculation is not a number: `'1e99999999999' < 5` gives `incorrect-value` (assumption).
- `==` and `!=` stop at the first difference, in the order of the fields of the left object. A value after it gives no error (assumption).
- An operator or a function that reads a text also reads a number, as `text(v)`: `4711 startsWith '47'` is `true` (assumption).
- `like` compares 1 character with 1 character: `ß` is not equal to `SS`.

**The value `null` in an operator** (assumption).

| Operator | Result |
|---|---|
| `==`, `!=` | `null` is equal only to `null`. |
| `contains`, `startsWith`, `endsWith`, `like`, `matches`, `in` | `false`. But a search in a list finds the element `null`. |
| `<`, `<=`, `>`, `>=`, `!`, `&&`, `\|\|` | The error `wrong-type` |

Thus `{#getUser_1.rs.body.$.tags} contains 'vip'` is `false` when `tags` is `null`, and `!contains` gives `true`. For `like`, only a text or a number in a list can be a match.

The operator examines its left value first. Thus `null contains true` is `false`, but `true contains null` gives `wrong-type` (assumption).

**The functions.** Only `type` and `toJson` accept `null` as an argument (assumption). A list can hold `null`, but not for `join` and `sum`.

| Function | Rule |
|---|---|
| `number(v)` | It accepts a number or its JSON form in a text. |
| `boolean(v)` | It accepts `true`, `false`, 1 and 0, also in a text (assumption). The number `1.0` is 1, but the text `'1.0'` is not correct (assumption). |
| `text(v)` | A text stays the same. Each other value gives the text of `toJson`. |
| `toJson(v)` | JSON without white space, with the fields in their order and only the necessary escapes. A number keeps each digit and has no exponent: `1e3` gives `1000`, and `1.50` gives `1.50`. |
| `parseJson(t)` | The limits of the levels and digits of a body apply (execution-data spec). The last field with a name counts. |
| `concat`, `join` | They read each value as `text(v)`. The separator of `join` is a text or a number (assumption). |
| `trim` | It removes each Unicode white space. |
| `lower`, `upper` | The language of the computer has no effect. |
| `length(v)` | It counts characters as JavaScript does. It accepts no object. |
| `replace`, `split` | An empty `old` or separator is an error. `split` keeps an empty part. |
| `first`, `last` | Without such an element, the result is `null`. |
| `unique` | It keeps the first of equal elements. A number and a text are different, also in an element (assumption). |
| `flatten` | An element that is not a list stays the same. |
| `sum` | It accepts the values of `number(v)`. The sum is exact: `sum([1.5, 1.5])` gives `3.0`. An empty list gives `0`. |
| `entries` | The order of the fields stays the same. |
| `base64`, `fromBase64` | UTF-8 and the standard characters of RFC 4648. `base64` writes U+FFFD for an incorrect UTF-16 character (assumption). `fromBase64` ignores the white space of `trim` and the unused bits of the last character (assumption). The `=` characters at the end are complete or absent (assumption). |

**The errors.**

```json
{ "code": "missing-value", "position": 0, "reason": "no-place", "message": "..." }
```

| Code | Case |
|---|---|
| `missing-value` | The expression reads a missing value. `reason` comes from the execution-data spec. |
| `wrong-type` | An operator or a function does not accept the type of a value: `true < 5`. |
| `incorrect-value` | It accepts the type, but not the content: `'abc' < 5`, `parseJson('{')`. |
| `wrong-result` | `condition` or `items` gives a value that is not permitted. |
| `secret-not-permitted` | See the secret mark. |
| `secret-in-request` | The error of the execution-data spec |
| `above-limit` | The calculation or the execution data goes above a limit. |

- `position` is the start of the reference, the placeholder, the operator, the function or the list. In each other case, it is 0.
- The message is a full sentence with the cause. For example: "The operator `<` compares 2 numbers, but its left value is a list." It names an exceeded limit.
- The message holds no value of the run and no quoted text of the expression.

**The limits.** 2 installation settings (settings-and-secrets spec):

| Setting key | Limit | Default | Valid value |
|---|---|---|---|
| `runs.max-expression-memory-mb` | Approximate memory of all values that 1 calculation reads and makes | `500` | 10 to 10000 |
| `runs.max-expression-seconds` | Time of 1 calculation, without its waits for memory, for the execution data and for the other runs (assumption) | `5` | 1 to 60 (assumption) |

- All calculations of a process at the same time use 25% of its memory or less, also with a higher setting. The message then names the process.
- Of these 25%, 1/8 is only for small calculations. The rest is the most memory that 1 calculation can have (assumption).
- A calculation without free memory waits. Then it starts again, and its full time starts again too (assumption).
- A value that the expression reads 2 times counts 2 times (assumption).
- A number in a sum or in a text has 1,000 digits or less (assumption). When the calculation reads a number in a text, the digits of its exponent count too (assumption).
- `matches` counts the largest memory that its pattern can need, also for a short text (assumption).
- A large pattern of `matches` can need more stack than the thread has. The message then names the pattern (assumption).
- A changed setting applies only to a new run.

**The secret mark.** A result from a value with the secret mark has the mark too (decision 68). Only `orElse`, `concat` and `base64` accept such a value. Each other operator, function or list gives `secret-not-permitted`, and `condition` and `items` give it too. Thus no result and no error shows a part of the secret. No application log line holds a value of a calculation.

## Acceptance criteria

### The values

- **WEC-01** Given a missing value before `orElse`, when a run calculates the expression, then the result must be the right value.
  1. `null` before `orElse` gives the same result.
  2. `exists` gives `false`, and `empty` gives `true`.
- **WEC-02** Given the number `5` and the text `'5'`, when `==` compares them, then the result must be `true`.
  1. `in`, and `contains` in a list, find the number.
  2. 2 numbers of 20 digits with a different last digit are not equal.
- **WEC-03** Given a field with `null`, when a run searches in it with `contains`, then the result must be `false`.
  1. Each other operator follows its table.
- **WEC-04** Given a correct call of each function, when a run calculates it, then the result must follow its 2 tables.
  1. A text `{token}` in a value stays that text.
- **WEC-05** Given `false` before `&&`, when a run calculates the expression, then the right side must have no effect.
  1. The run asks for no value of the right side.
  2. `true` before `||` and a value before `orElse` give the same behaviour.

### The errors

- **WEC-06** Given a missing value without `?`, when a run calculates the expression, then the result must be the error `missing-value`.
  1. The error holds the `reason` and the `position` of the reference.
  2. Each other case of the table gives its code.
- **WEC-07** Given a `condition` with a text as its value, when a run calculates it, then the error must be `wrong-result`.
  1. An object as the value of `items` gives the same error.
- **WEC-08** Given a calculation above a limit, when a run does it, then the result must be the error `above-limit`.
  1. The other runs continue.
  2. The settings-and-secrets spec gives the error of an incorrect setting.
  3. The message names this limit.
  4. A waiting calculation then gives its result.

### The protection

- **WEC-09** Given a secret global variable, when `concat` reads it, then the result must have the secret mark.
  1. `matches` gives `secret-not-permitted`, and `number` gives it for each content of the secret.
  2. No error message and no application log line holds the value.

## Out of scope
- The value that a path parameter, a query parameter, a header or a body accepts, and the text that a request gets.
- The effect of an error on the run, and the alias, the round and the path in that error.
- The error `secret-not-permitted` at a save.
- Functions for dates, arithmetic operators and scripts.
- An endpoint that calculates an expression.

## Decisions that apply
Decisions 3, 9, 13, 20, 22, 24, 37, 61, 62, 64, 68, 69, 71, 72, 73 and 75.
The feature closes a part of the open decision "Credential safety of the raw request node". This part is a value with the secret mark in an expression.

## Open questions
1. Which functions for dates are necessary? Assumption until the answer comes: none here. They get their own feature, with the time zone of the workflow (assumption).
