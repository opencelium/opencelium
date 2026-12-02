# Package boundaries

## User story
As a backend developer, I want the build to stop a dependency that crosses a feature boundary, so that a change to 1 feature stays inside that feature.

## Context
Decision 1 says that ArchUnit rules examine the feature-package boundaries in `core`. The 5 build rules of section 6.9 do not examine a dependency between 2 packages. Without a rule, a class can use a class of each other package, and dependency cycles between the packages occur. Sections 3.4 and 6.9 of the architecture document apply.

## Scope
The feature adds 3 package rules to the build rules of section 6.9. The package rules apply to each module. They examine the code of each module, not its test code. The feature uses these terms:

- A feature package is a package directly under the package of its module, for example `io.opencelium.core.auth`.
- A sub-package is a package under a feature package, for example `io.opencelium.core.auth.totp`. A sub-package is internal to its feature, also for a class of another module.
- A published type is a type of a sub-package that other features can use. An annotation in the code marks a published type. Only a building block that more than 1 feature uses publishes types. A published type can name the features that can use it.
- A feature declaration is an annotation on a feature package. It names each feature of the same module and each published type that the feature package can use.
- The allow-list names each dependency that a package rule does not permit. Each entry gives the change that removes it.

## Acceptance criteria

- **PKB-01** Given the code of each module and the allow-list, when the build runs, then the 3 package rules must pass.
- **PKB-02** Given a dependency cycle outside the allow-list, when the build runs, then the build must fail.
- **PKB-03** Given a dependency outside the allow-list on a sub-package of another feature, when the build runs, then it must fail.
- **PKB-04** Given a dependency on a published type that the feature declaration names, when the build runs, then it must pass.
  - The MongoDB connection of `core.config.mongo` publishes its types.
  - The keys of `core.secrets.keys` publish the token signature to `core.auth` only.
  - The keys publish the root-key operations to `core.setup` only.
- **PKB-05** Given an allow-list entry that matches no dependency, when the build runs, then the build must fail.
- **PKB-06** Given a package-rule failure, when the build ends, then the report must name the rule and each class.
- **PKB-07** Given a published type that names its features, when another feature uses it, then the build must fail.
- **PKB-08** Given a dependency outside the allow-list and outside the feature declaration, when the build runs, then it must fail.
  - A feature package without a feature declaration can use no other feature of its module.

## Out of scope
- The changes to the code that remove the entries of the allow-list. Each change is a refactoring of its own.
- A new Gradle module or a change to the dependency direction of the 4 modules.
- A change to the behaviour of core or of the worker at runtime.
- A rule for the frontend.

## Decisions that apply
Decisions 1, 16, 17, 21 and 25 of the architecture document.
A new decision is necessary for the 3 package rules, for their modules, and for the published types of a sub-package. It also selects the annotations and the library that examines them. It can change the library that decision 1 names. The architect agent drafts it.

## Open questions
None.
