# Workflows: the expressions: the plan

## Approach
A new package of `execution` reads an expression. It gives a tree, or 1 error with its position. The check of a workflow in core calls it for each expression, and the engine uses the same reader (decision 3). The reader is a Pratt parser: 1 pass from left to right, with the level of each operator from 1 table. It finds only the end of a reference. The reference rules of core then read that reference, the same as in each other text. For a placeholder, core asks the connector feature which item names are public. The connector feature gets the items from the invoker feature. No package calculates a value. The worker gets no part, so the 2 deployment shapes have the same behaviour.

## Modules and packages

| Package | Content |
|---|---|
| `execution.ocel` | The reader of an expression, the tree, the operators with their levels, the functions with their argument counts, the patterns, and the limits |
| `execution.reference` | The end of the reference that starts at an index of a text |
| `common.invoker` | The end of the item name that starts at an index of a text |
| `core.workflow.rules` | The rules for an expression, with their codes. Each rule that reads a text of a node gets the references of an expression from the reader. |
| `core.workflow.shared` | The field `position` of an error and of a warning |
| `core.connector.nodes` | The public items for the check of a workflow, with the name `connector::workflows` |
| `core.invoker.items` | The items of more than 1 invoker in 1 read, with the name `invoker::connectors` |

The reader is in `execution`, because the engine must read an expression with the same rules (decisions 3, 61). It cannot be in `common`: it uses the reader of a reference and a library for patterns. The package has 1 part, so it has no sub-package.

The feature declarations of core stay the same, because the 2 names exist.

## Decisions

1. **The reader of OCEL.** Which technique reads the language of the spec? Options:
   - (a) A Pratt parser, written by hand.
   - (b) A parser that ANTLR generates from a grammar.
   - (c) A ready expression language, for example the Common Expression Language (CEL) or the Spring Expression Language (SpEL).

   Recommended: (a). The language has 4 levels and approximately 20 functions, so the parser is small. It gives the position of each error, and it needs no dependency. Option (b) adds a build step and a library at runtime. Option (c) has another syntax, without the references of a workflow. SpEL can also call Java classes, which is a security risk for a text of an OpenCelium user. Candidate for section 7 of the architecture document; the architect agent drafts the record.

2. **The library for the patterns.** An OpenCelium user writes the pattern, so it must not block a thread. Options:
   - (a) RE2/J 1.9. Its time grows only linearly with the length of the text.
   - (b) The regular expressions of Java, with a time limit for each search.

   Recommended: (a). With option (b), a short pattern can use a processor core until the time limit, and each search needs a second thread. RE2/J has the Go licence, a BSD licence, and 1 small dependency with annotations only. The OSV database has no vulnerability for it. Version 1.9 is the minimum: an earlier version has no limit for the memory of a pattern with nested repetitions. RE2/J has no look-ahead and no back-reference, and the spec gives this syntax as an assumption. Candidate for section 7, in record 68.

3. **The result of the reader.** This feature calculates no value. What does the reader give for a correct expression? Options:
   - (a) The full tree.
   - (b) Only the places of the references, the placeholders and the quoted texts.

   Recommended: (a). A test can then compare the tree, and only the tree shows that the levels of the operators are correct. The calculation uses the same tree, so the check and the engine cannot disagree. Option (b) is smaller, but the calculation then needs a second reader or a new one.

4. **The facts of a placeholder.** What does the connector feature give to the check of a workflow? Options:
   - (a) The names of all public items of each connector.
   - (b) For each connector key and the item names of its nodes, the names in that list that are public.

   Recommended: (b), the same as the facts of a global variable (decision 65). The answer holds no item name that the OpenCelium user did not write. Thus the workflow feature cannot show other items by mistake. Option (a) has a simpler input and no other advantage. Candidate for section 7, in record 68. For a placeholder in an expression only, it changes a clause of decision 44 and 2 clauses of decision 62.

## Interfaces and contracts

**The reader of an expression** (`execution.ocel`) has 1 operation. The input is a text and, for a draft, the counter of the patterns. The result is the tree, or 1 error with its kind and its position.

- The tree does not change after the read, so parallel rounds can use it.
- The tree holds each function and each pattern in a prepared form. Thus a later use reads no text again.
- The tree gives the place of each reference, the place of each placeholder, and the quoted texts with `{#`.
- A chain of `&&`, `||` or `orElse` is 1 element of the tree with a list. Thus only the limit on nested parts gives the depth of the tree.
- No type of the package shows a part of the expression in its text form.

**A reference in an expression.** The reader does not examine the form of a reference. The read of a path is expensive, and the limit of the filter conditions applies to the full draft. Thus the reference rules read each reference 1 time and stop at that limit, as for each other text.

**The values at a run.** The calculation of a value is not part of this feature. Decision 68 gives the 1 contract that supplies the value of a reference or of a placeholder.

**The rules of a node.** 4 parts of core read the texts of a node:
- the rule for a clear-text credential
- the reference rules
- the rules of the global variables
- the search for the global variables that a workflow uses.

For an expression, each of them uses the places from the reader. None of them reads an expression as a plain text.

**The limits of a draft.** The rules of core make 1 counter for a draft. The reader adds the size and the characters of each pattern to it before it prepares the pattern, also in an incorrect expression. Above a limit, the reader gives error 4.

**The published operation** in `connector::workflows`. The check gives the sender, and for each connector key the item names in the expressions of its nodes. The operation gives the public names of that list for each connector with Execute. A connector without Execute is not in the answer, so its node gets only the error of the connector (decision 62). The check calls the operation 1 time or less, and only for a workflow with a placeholder in an expression. The operation reads the connectors with 1 query, and their invokers with 1 query.

**The items of an invoker** in `invoker::connectors`. 1 more operation gives the items of a list of invoker keys, without an access level on the invokers. It gives no default value (decisions 44, 68).

**The codes of the check.** A code does not change. Each code has 1 fixed message without a value.

| Spec | Code |
|---|---|
| Error 1 | `invalid-expression` |
| Error 2 | `expression-function` |
| Error 3 | `expression-pattern` |
| Error 4 | `expression-outside-limits` |
| Error 5 | `expression-not-permitted` |
| Error 6, warning 2 | `placeholder-not-usable` |
| Warning 1 | `reference-in-quoted-text` |

**The response.** An error and a warning of the check get 1 more field, `position`, a whole number. It is in the response only for the errors 1 to 4 and 6, and for warning 2. The OpenAPI document describes the field and the codes (decision 43).

**The endpoints and the settings.** The feature adds no endpoint, no runtime setting and no bootstrap property. Each limit is a fixed value (decision 13).

**The dependency.** `execution` gets RE2/J 1.9 with a pinned version, because the Spring Boot BOM does not set it. No other module uses it.

## Test strategy
The fixtures are the workflow fixture, the workflow requests, the connector requests, the invoker files and the stored connectors of `testsupport`.

| Criterion | Test |
|---|---|
| WFE-01 | Unit in `execution`: each value, operator and function, and the tree of each pair of levels. Full application: a save and a read give the same text. |
| WFE-02 | Unit in `execution`: the position of each syntax error, also after a surrogate pair. Unit in `core`: the 3 fields. Slice: the field `position` in the response. |
| WFE-03 | Unit in `execution`: each function with 1 argument less and 1 argument more. |
| WFE-04 | Unit in `execution`: incorrect patterns, and a look-ahead. |
| WFE-05 | Unit in `execution`: each limit and the value above it. Unit in `core`: the size of the patterns of 2 expressions together. |
| WFE-06 | Unit in `core`: the reference rules and the rules of the global variables, with a reference in a quoted text and outside it. |
| WFE-07 | Unit in `core`: each header with a credential, and a `$oc_expr` object as `path`, `query`, `header` and `request`. |
| WFE-08 | Unit in `core`: the warning. Full application: the read. |
| WFE-09 | Unit in `core`: each result, with given facts. Full application: a public, a protected, a private and an unknown item, a sender without an access level on the invoker, and a node without a change. |

## Risks

| Risk | How the plan handles it |
|---|---|
| A workflow of 5 MB holds thousands of expensive patterns. | The 2 limits of a draft apply, and the count comes before the library reads a pattern. A range after `(?i)` is expensive also without a repetition. A test measures the check of the most expensive workflow inside the limits. |
| A short pattern uses much memory, because RE2/J writes out each repetition. | The size has a limit, and the reader counts it without the library. |
| Nested groups, or `a{0,1000}`, use the full stack of a thread. | A pattern has 500 groups in each other or less, and a test reads them. When the stack is not sufficient for `a{0,1000}`, the reader gives error 4. |
| The error text of RE2/J holds a part of the pattern. | The reader keeps only the kind of the error. The text and the exception go to no log, no response and no other exception. |
| The trees of a large workflow use much memory. | The check holds the tree of 1 expression at a time, and it keeps only the places. |
| 2 readers disagree about the end of a quoted text, so a clear-text credential passes. | 1 reader finds the quoted texts, the references and the placeholders for each rule. |
| An item is public at the save and protected at a run. | The save gives no permission for a run (decision 62). The spec gives the result at a run: the value is missing. |
| A stored workflow has an expression that the reader refuses. | The read of that workflow gives no error for it. The next save gives the error. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The folder `docs/decisions/` has the record 68, and the open decision on the placeholder and OCEL is closed.
- Section 3.3 has a block for the reader of an expression. Section 3.4 names the public items in the workflow storage and in the 2 published names.
- The workflows spec says that core examines an expression. It names 1 comparison with an invoker: the placeholder in an expression.
- The build limits `connector::workflows` to the workflow feature, and `invoker::connectors` to the connector feature (decision 36).
