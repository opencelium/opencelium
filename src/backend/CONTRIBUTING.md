# Contributing to OpenCelium

This document defines the git policy and contribution workflow for the OpenCelium rewrite. The git policy (branching, commits, pull requests, versioning) applies to the whole repository; the code and test standards are specific to the backend (`src/backend`).

## Table of contents

1. [Prerequisites](#1-prerequisites)
2. [Getting started](#2-getting-started)
3. [Branching model](#3-branching-model)
4. [Commit messages](#4-commit-messages)
5. [Pull requests](#5-pull-requests)
6. [Code review standards](#6-code-review-standards)
7. [Versioning](#7-versioning)
8. [Backend code standards](#8-backend-code-standards)
9. [Testing](#9-testing)
10. [What not to commit](#10-what-not-to-commit)

---

## 1. Prerequisites

| Tool | Minimum version | Purpose |
|---|---|---|
| JDK | 25 | Compilation and test execution (Gradle toolchain downloads it if absent) |
| Gradle | wrapper (`./gradlew`) | Build and test orchestration |
| MongoDB | 7.0 or later, 8.x recommended | Document store. The `core` integration tests and a local run of the core app use it. On macOS: `brew install mongodb-community`, then `brew services start mongodb-community`. |
| Docker | A maintained version | The container with the RabbitMQ of the tests (section 2). |

Unit tests and slice tests do not use a database. The `core` integration tests connect to the MongoDB server that `OC_TEST_MONGO_URI` names, default `mongodb://localhost:27017` (section 9.5). The tests of the broker connection connect to RabbitMQ in a Docker container.

All `./gradlew` commands in this guide run from `src/backend/`.

## 2. Getting started

Start the RabbitMQ of the tests 1 time. It uses approximately 160 MB of memory, and it starts again each time Docker starts. Port 15672 has the management page, login `guest` with the password `guest`.

```bash
docker run -d --restart unless-stopped --name opencelium-rabbitmq -p 127.0.0.1:5672:5672 -p 127.0.0.1:15672:15672 rabbitmq:4.4.2-management
```

```bash
./gradlew build                      # compile everything + run all tests
./gradlew :core:bootRun              # run the core app (http://localhost:9090)
./gradlew :worker:bootRun            # run the worker app (no HTTP port; it needs spring.rabbitmq.host)
./gradlew :core:bootJar :worker:bootJar   # deployable jars in <module>/build/libs
```

## 3. Branching model

| Branch | Purpose | Rules |
|---|---|---|
| `prod` | Production releases. Every commit on `prod` is a released, tagged version. | Never commit directly. Only `next` (releases) and `hotfix/*` branches merge here. |
| `next` | Integration branch — the current state of development. | Never commit directly. Changes arrive only via pull requests. |
| `feature/<short-description>` | New functionality. Branched off `next`. | e.g. `feature/workflow-engine-loop-operator` |
| `fix/<short-description>` | Bug fixes for unreleased code. Branched off `next`. | e.g. `fix/if-operator-null-comparison` |
| `hotfix/<short-description>` | Urgent fixes for production. Branched off `prod`. | Merged into `prod` **and** back into `next`. |

Flow: branch off `next` → open a PR into `next` → review + green CI → squash-merge. When a release is cut, `next` is merged into `prod` and tagged.

### Branch naming

- Lowercase, hyphen-separated: `feature/node-type-registry`, not `feature/NodeTypeRegistry`. A ticket key keeps its upper case.
- If a ticket exists, include its number: `feature/OC-123-node-type-registry`.
- A task of a spec folder (`docs/specs/<feature>/tasks.md`) uses `feature/<feature>-task-<n>`, without a ticket number: the ticket links to the spec.
- Keep branches short-lived (days, not weeks). Rebase onto `next` if you fall behind; never rebase a branch others are working on, and never force-push a branch that is under active review without coordinating with the reviewer.

## 4. Commit messages

We follow [Conventional Commits 1.0.0](https://www.conventionalcommits.org/):

```
<type>(<optional scope>): <description> (OC-NNNN)

[optional body]

[optional footer(s)]
```

**Types:**

| Type | Use for |
|---|---|
| `feat` | New user-facing functionality |
| `fix` | Bug fixes |
| `refactor` | Code change that neither fixes a bug nor adds a feature |
| `perf` | Performance improvements |
| `test` | Adding or correcting tests |
| `docs` | Documentation only |
| `build` | Build system, Gradle, dependencies |
| `ci` | CI configuration |
| `chore` | Maintenance that touches no src/test code |

**Scope** is optional but encouraged; use the module or area: `core`, `worker`, `execution`, `startup`, `common`, `frontend`.

**Ticket references** are encouraged, not mandatory: when a Jira ticket exists, append it to the subject — `feat(core): add role endpoint (OC-1412)`. Small chores without a ticket are fine.

**Examples:**

```
feat(execution): add LOOP operator for iterating over collections (OC-1501)
fix(core): reject workflow definitions with cyclic connections (OC-1489)
build: bump Spring Boot to 4.1.2
refactor(common)!: split credentials out of Connector into CredentialRef

BREAKING CHANGE: public API renamed; update stored workflow definitions.
```

**Rules:**

- Imperative mood, lower case, no trailing period: `add LOOP operator`, not `Added LOOP operator.`
- Subject line ≤ 72 characters; details go in the body.
- Breaking changes: append `!` after the type/scope and add a `BREAKING CHANGE:` footer.
- One logical change per commit. Don't mix a refactor with a feature.
- Squash WIP commits before marking a PR ready; every remaining commit follows this format.

## 5. Pull requests

Every change to `next` or `prod` goes through a PR — no direct pushes.

### 5.1 What a PR must include

Before a PR is marked Ready for Review, all of these hold:

| Requirement | Detail |
|---|---|
| **Green build** | `./gradlew build` passes locally; integration tests too when the PR touches integration paths. |
| **Tests for the change** | Every changed behavior has at least one covering test, in commit 1 of the PR. |
| **One logical change** | A feature and its refactor ship separately unless truly inseparable. |
| **Ticket reference** | The Jira ticket (`OC-NNNN`) is linked when one exists. |
| **Complete description** | The 3 sections of the template (5.4) are filled in; no placeholder is left. |
| **Self-review done** | You read your own diff first; typos, stray TODOs, and obvious gaps are yours to catch, not the reviewer's. |

PR titles follow the Conventional Commits format (they become the squash-merge commit message).

### 5.2 What to leave out

A PR contains its one change and nothing else:

- **No drive-by edits.** Refactors of classes you happened to open, unrelated test fixes, and restyling of untouched files each get their own PR.
- **No commented-out code and no debug leftovers.** Git history is the archive; `System.out.println`, `log.debug("here")`, and temporary `@Disabled` never reach review.
- **No secrets** — not even in test resources. Externalize via environment variables or property placeholders.
- **No formatter noise.** Reformatting files the PR doesn't otherwise touch buries the real diff.
- **No dependency bumps riding along with features.** A version upgrade affects the whole project and must be revertable on its own.
- **No TODOs.** Fix it in this PR, or put the follow-up under "Assumptions and follow-ups" in the PR text. A comment never names a ticket (section 8).

### 5.3 PR size

Small PRs merge faster and revert safer. Measured in changed lines of production files, comments included. Tests, Markdown documents and files that a tool writes (for example the Gradle wrapper) do not count:

| Size | Expectation |
|---|---|
| ≤ 200 | The target — reviewable thoroughly in one sitting. |
| 201–400 | Fine for a self-contained feature; open with a short orienting summary. |
| 401–700 | Split it if any natural seam exists (data layer vs. service layer, feature vs. refactor). |
| > 700 | Needs prior agreement with the reviewer — break it up or pair on it instead. |

For a task of a spec folder (`docs/specs/<feature>/tasks.md`), this table is the only size rule. It applies to a task as follows:

1. The target of a task is 400 lines, measured as described above the table.
2. A task above 400 lines is split only along a seam that `plan.md` names (for example the data layer and the service layer, or a step and its renderer). A split never produces a PR that cannot be hand-tested or that leaves a class without a caller.
3. A task above 700 lines stays in `tasks.md` with the note "above 700 lines, the reviewer decides" and the reason; the agent does not split it on its own.
4. A mechanical change (a rename, a move, a formatter run) is its own PR outside the task list of the feature and does not count toward the task size.

To split a large change: put the shared groundwork (new types, interfaces) in a base branch off `next`, stack follow-on PRs against that base branch, and finish with one thin PR merging the base branch into `next`.

### 5.4 PR description template

The title is the Conventional Commits subject (section 4). The description has 3 sections and nothing after "How to test": no checklist, no attribution line. The checks of 5.1 are the author's own work before the PR is Ready for Review, not text in the PR.

```markdown
## What
<3 to 4 lines: the change as the diff shows it>

## Why
Spec: src/backend/docs/specs/<feature>/spec.md, <the criteria in words>. Task <n> of tasks.md.
(For a change without a spec: the reason in 1 to 2 lines, and the ticket when one exists.)

## How to test
- <the hand test steps, 1 to 2 bullets>
- Confirmed: <the build command and its result; the hand test steps that were done>
- Not confirmed: <what was not run and why>, or "nothing"
- Assumptions and follow-ups: (assumption) <...>; follow-up: <...>   (only when there is one)
```

The PR text names a criterion in words, not by its ID. An ID can change, and the PR text stays in the git history. A task number stays, because task numbers do not change.

A fully filled-in example — and a bad counter-example with annotations — is in [docs/pr-and-review-examples.md](docs/pr-and-review-examples.md).

### 5.5 PR lifecycle

```
Draft → Ready for Review → In Review → Changes Requested → Approved → Merged
```

- Open as **Draft** while work is in progress; CI runs, reviewers don't engage.
- Mark **Ready for Review** only when §5.1 is satisfied; assign at least one reviewer.
- Reviewers respond within **2 business days** or hand off.
- On **Changes Requested**: resolve every `blocking:` comment, answer every `question:`, then re-request review explicitly. Resolve your own threads once addressed.
- **Do not merge your own PR** without at least one approval from someone else. CI must be green — a red pipeline is a reason to fix the build, not to skip review.
- Merge strategy: **squash merge** into `next`; `next → prod` release merges are regular merge commits, tagged `vX.Y.Z`. Delete the source branch after merging.
- The squash commit message is the PR title: the Conventional Commits title of the task (section 4). Set the repository default for squash merges to "Pull request title". A squash merge keeps the red test commit of a task off `next`, so each commit on `next` has a green build.
- Don't leave a PR open more than 5 business days without a status update.

## 6. Code review standards

Worked examples of every comment type and a full review exchange: [docs/pr-and-review-examples.md](docs/pr-and-review-examples.md).

Every review comment starts with a prefix that tells the author how to treat it:

| Prefix | Means | Author must respond? |
|---|---|---|
| `blocking:` | Merge-stopper: a correctness bug, security issue, missing test, or standards violation. | Yes — resolve before merge |
| `question:` | The reviewer needs to understand something; not a change request. | Yes — answer inline or in code |
| `nit:` | Style or polish. | No — author's discretion |
| `suggestion:` | An alternative the reviewer finds worth weighing, with reasoning included. | No — author's discretion |

How to review:

- For logic-heavy changes, check out the branch and run it — a diff alone doesn't reveal behavioral subtleties.
- When only nits remain, approve and say "address or ignore as you like" — nit-level issues never hold a merge hostage.
- Prefer "have you considered X?" over "do X" — it invites context you may be missing.
- A PR too large to review meaningfully gets a split request, not a rubber stamp.
- Architecture disagreements move to a ticket or a call; PR comments are for the code in front of you.

## 7. Versioning

[Semantic Versioning](https://semver.org/): `MAJOR.MINOR.PATCH`.

- `fix:` → patch, `feat:` → minor, `BREAKING CHANGE` → major.
- Releases are tagged on `prod` as `vX.Y.Z`.

## 8. Backend code standards

Why the backend is shaped this way — modules, deployment shapes, recorded design decisions — is documented in [docs/architecture.md](docs/architecture.md): the building blocks in [section 3](docs/architecture.md#3-building-block-view), the list of decisions in [section 7](docs/architecture.md#7-architecture-decisions), with 1 file for each decision in [docs/decisions/](docs/decisions/). The rules below follow from it.

- Java 25, Spring Boot 4.x, Gradle multi-module. Base package `io.opencelium.<module>`.
- Respect the module boundaries — the dependency direction is `core`/`worker` → `execution` → `common` and `core`/`worker` → `startup` → `common`, never the reverse. `execution` and `startup` do not depend on each other:
  - shared contracts, DTOs and small rules that more than 1 module applies → `common`
  - workflow execution logic (nodes, IF, LOOP) → `execution`; a building block goes there only when a run uses it (decision 90)
  - code that core and a worker use before Spring (env file, data directory, setup wizard) → `startup`
  - REST API, persistence, auth, scheduling → `core`
  - `worker` stays a thin wrapper around `execution`
- If a class fits two modules, put it in the lower one: the lower position keeps more options open.
- A new feature becomes a package in one of the five modules. It never adds a module and never changes the dependency direction.
- A repository is in the package of its feature (decision 16).
- A REST endpoint has a path under `/api`. Its error response has the problem-details form of RFC 9457 with the field `code`. The code of the endpoint describes it for the OpenAPI document and names the error codes of each status code; `ApiDocsTest` fails `./gradlew build` when a description is missing ([architecture.md, decisions 19 and 43](docs/architecture.md#7-architecture-decisions), design guide rule 13).
- Both deployment shapes must keep working: monolith (`oc-app.jar`, in-process `local` transport) and distributed (`oc-app.jar` + `oc-worker.jar`, broker transport via the SPI).
- The build rules of [architecture.md section 6.9](docs/architecture.md#69-build-checks) are ArchUnit tests. The `BuildRulesTest` class of each module fails `./gradlew build` when a class breaks a rule, and the report names the rule and the class. Never weaken or skip a rule test to make a build green. Section 6.9 names the modules of each rule:
  - no `@Value`
  - cryptography with key material only in `core.secrets` and `execution.secrets`; a password hash and a random value that is not a key are outside the rule
  - no plaintext secret-named fields on `@Document` classes; a secret reference and a name that ends with `Hash` or `Id` pass
  - only the settings service reads and writes the `settings` collection and the `tenant_settings` collection
  - a class reads and writes a tenant document only through the tenant-document access of `core.tenant`. Section 6.9 names the building blocks outside the rule and the 3 exceptions, which are operations of the start.
  - an endpoint method takes each request header by its name, never all headers or the full request (`HttpEntity`), and never the header `Authorization` or `Cookie`
  - only `core.authz` examines a role of the sender of a request; an endpoint names one of its permission rules, for example `@MemberOnly`
  - only the package `execution.request` makes an HTTP client or opens a URL; the OIDC client of `core.auth.oidc` is outside the rule
  - in `execution`, only `execution.path` uses the library Jayway JsonPath
  - in `execution`, a static field holds each regular expression of the JDK; for the text of a user, use RE2/J or `indexOf`
  - only `execution.script.quickjs` uses the libraries QuickJS4J and Endive, and only `core.config.script` makes the script engine with QuickJS
  - only `execution.state` uses the library sqlite-jdbc and the package `java.sql`
  - only `execution.transport.amqp` uses the Java client of RabbitMQ
- The feature packages of `core` have boundaries (decision 36). The `package-info.java` of a feature lists each other feature that it can use. To use another feature, add it to the list. To open a type of a sub-package to other features, give it a name with `@NamedInterface`. A feature that uses a named type adds `<feature>::<name>` to its list. `FeatureBoundariesTest` fails `./gradlew build` in these cases:
  - a feature package has no list, or it is open
  - a feature uses a feature that its list does not name
  - the features make a dependency cycle
  - a feature uses a type of a sub-package of another feature, and the type has no name
  - a feature other than `auth` lists `secrets::token-signature`, a feature other than `setup` lists `secrets::root-key`, a feature other than `dispatch` lists `secrets::job-message` or `secrets::start-data`, a feature other than `trigger` lists `secrets::call-signature`, or a feature other than `workers` lists `secrets::core-public-key`
- Code explains itself. Comments and Javadoc state only facts that the code cannot show, for example a security reason or a measured limit, in at most 3 lines. Comments and Javadoc never reference `docs/architecture.md`, its decision numbers, or Jira tickets. The document can change or get lost, the code must stand alone.
- New code comes with tests — see below.

### 8.1 How to add a configuration value

The placement rule — yml file, secret, or runtime setting — is [architecture.md section 6.4](docs/architecture.md#64-configuration-placement). Answer its three questions in order; the first "yes" decides. Then:

1. **Bootstrap value (yml file).** First check whether Spring already owns a property for it.
   - If yes, use the standard name and add only our validation.
   - If no, add the value to `OpenCeliumProperties` in `core.config`. Parse and validate it by hand, so that a bad value throws `BootstrapPropertyException` naming the property.
   - Put the default, if there is one, in `DefaultsEnvironmentPostProcessor`, so that startup logs it as `(default)`.
   - Add a description to `META-INF/additional-spring-configuration-metadata.json`.
   - In each case, add one comment line to the sample yml file, [core/src/main/resources/application.yaml](core/src/main/resources/application.yaml).
   - Expect objections in review: this list must not grow.
2. **Runtime setting (database).** Declare a `SettingDefinition` bean in the package of your feature: the setting key, the type, the default, and the limits of a valid value. The setting key has the form `<group>.<name>` with exactly 1 dot, for example `broker.port`: the settings API gives each setting in the JSON object of its group. The setting registry of `core.settings` collects it at the start; a setting key with 2 definitions or with another form stops the start. A secret setting names the settings that are the address of its secret, the host first (`withAddress`): a change of the address must then give the secret again. Read the value only through the settings service. A component that must react to a change at runtime needs the change notifications of the settings service, which are an open decision ([architecture.md section 7](docs/architecture.md#open-decisions)).
3. **Secret.** Write it through the secret provider SPI (`SecretProvider` of `common.secret`) and hold only the `SecretReference` that it returns. A read gives the plaintext as bytes: zero them after use, and never cache or log them. A `@Document` class never has a plaintext field for a secret; build rule 3 enforces it. A runtime setting that is a secret has the type `SECRET`, and the settings service keeps its reference.

## 9. Testing

### 9.1 Test taxonomy

Tests without a database are kept separate from tests that use MongoDB:

| Kind | Source root | Suffix | Gradle task | Database? | Where |
|---|---|---|---|---|---|
| Unit | `src/test` | `*Test` | `test` | No | all modules — the default; `common`, `execution` and `startup` contain *only* these |
| Slice | `src/test` | `*Test` | `test` | No | `core`, `worker` |
| Integration | `src/test` | `*Test` | `test` | MongoDB | `core` — a full `@SpringBootTest` against the local MongoDB, one database for each test class |

> All tests are in `src/test` and run with `./gradlew test`. The project has no separate integration source root and does not use Testcontainers. The complete `core` suite runs in about 35 s against a local MongoDB.

**Unit tests** — pure Java: no Spring context, no database, no network. Instantiate the class under test with `new` (or `@InjectMocks`), mock collaborators with `@ExtendWith(MockitoExtension.class)` + `@Mock`. These run in milliseconds and should cover the bulk of the logic — the engine, IF/LOOP operators, mapping, validation, exception paths. Never use `@SpringBootTest` or slice annotations in a unit test. The exceptions: a test of `execution` that needs the working file uses a real file in a temporary directory, and the tests of the AMQP connection use the real RabbitMQ (section 9.5).

**Slice tests** — load exactly one Spring layer: `@WebMvcTest(MyController.class)` for controllers, `@JsonTest` for serialization. No `@DataMongoTest` in `core`: slices ignore `CoreApplication`'s exclusion of Boot's Mongo auto-configuration, so Mongo code is tested in a full `@SpringBootTest` integration test. Declare `@ActiveProfiles("test")` on every slice test.

**Integration tests** — a full `@SpringBootTest` against the local MongoDB. Each test class gets its own database `oc_test_<class>_<6 random chars>` and drops it after the last test, so the `opencelium` database is never touched. Use the `@MongoIntegrationTest` annotation and the `LocalMongo` helper from `testsupport` (section 9.3). Declare the `@DynamicPropertySource` in the test class itself: Spring caches contexts by that method, and a shared method in a base class would give all subclasses one context and one database. Never hard-code the server or credentials; `LocalMongo` reads them from `OC_TEST_MONGO_URI`. A test that starts the application as `java -jar` does uses `CoreStartup`. The 1 exception: `RunKilledProcessTest` starts core as a real process and kills it, because only a killed process shows what is on the disk.

Rule of thumb: push logic down into `execution`/`common` where it's cheap to unit-test, and keep `@SpringBootTest` for wiring checks and end-to-end paths.

### 9.2 Test file location

Tests mirror the production class's package — same module, same package, `test` source root:

```
execution/src/main/java/io/opencelium/execution/engine/WorkflowEngine.java
→ execution/src/test/java/io/opencelium/execution/engine/WorkflowEngineTest.java
```

Same-package placement allows package-private access; the module split and the `*Test` suffix handle test routing. A test never lives in a different module than the code it tests. Test fixtures/resources go in `<module>/src/test/resources`. A fake that the tests of 2 modules use is in the test fixtures of the lower module (`<module>/src/testFixtures`, the Gradle plugin `java-test-fixtures`), for example the test proxy and the relay to RabbitMQ of `execution`.

### 9.3 Shared test utilities — `testsupport/`

Each module can have an `io.opencelium.<module>.testsupport` package in its test root for shared test infrastructure. In `core` it holds `LocalMongo` (the test server and the database of each test class), `MongoIntegrationTest` (the composed annotation), `CoreStartup` (starts the real application without a web server and with a fixed environment) and `MutableClock`. Use these sub-packages when the package grows:

| Sub-package | Purpose | Example |
|---|---|---|
| `testsupport/fixture/` | Named, reusable test objects (object mothers/builders) | `WorkflowFixture.aLinearTwoNodeWorkflow()` |
| `testsupport/fake/` | In-memory implementations of repositories/services, when mocks need too much setup | `InMemoryWorkflowRepository` |
| `testsupport/assertion/` | Custom AssertJ assertions for domain objects | `WorkflowAssertions.assertThat(wf).hasNode("http-1")` |
| `testsupport/annotation/` | Composed annotations that bundle boilerplate | `@MongoIntegrationTest` (today in the package root) |

`testsupport` must not contain `@Test` methods.

### 9.4 Naming conventions

A test method name states the expected behavior, not the mechanics: `<methodName><ExpectedBehavior>When<Condition>`, camelCase, present tense. Reading the name alone should tell you what broke when it fails:

```java
// Correct
existsByIdReturnsTrueWhenWorkflowExists()
runThrowsCyclicWorkflowExceptionWhenGraphHasCycle()

// Avoid
testExistsById()                        // redundant prefix
existsById_returnsTrue()                // underscore style
existsByIdReturnedTrue()                // past tense
runCallsNodeExecutor()                  // describes implementation
```

Use `@DisplayName` for extra context only when the method name isn't sufficient.

### 9.5 Running tests

The `core` integration tests need a MongoDB server. `LocalMongo` reads it from the environment variable `OC_TEST_MONGO_URI`, default `mongodb://localhost:27017`. The value can carry credentials and options; a database path in it is ignored. On a Mac with the Homebrew `mongodb-community` service, nothing else is necessary. `ZeroConfigStartupTest` checks the documented default server and is skipped if `OC_TEST_MONGO_URI` is set. If MongoDB is stopped, each integration test fails within seconds with a message that names the server.

The tests of the broker connection need the RabbitMQ container of section 2. `LocalRabbitMq`, in the test fixtures of `execution`, reads the server from `OC_TEST_RABBITMQ_URI`, default `amqp://guest:guest@localhost:5672`, and its management API from `OC_TEST_RABBITMQ_MANAGEMENT_URI`, default `http://localhost:15672`. Each test class makes its own virtual host and deletes it after the last test. Without RabbitMQ these tests fail with a message that names the server; they are never skipped.

```bash
./gradlew test                                        # all tests, all modules
./gradlew :execution:test                             # one module
./gradlew :core:test --tests "*.CoreApplicationTest"  # one class (short pattern)
./gradlew :core:test --tests "io.opencelium.core.CoreApplicationTest.contextLoadsWithDocumentedDefaults"  # one method
OC_TEST_MONGO_URI=mongodb://oc:pw@db.example:27017 ./gradlew :core:test   # another MongoDB server
./gradlew build                                       # full verification (what CI runs)
./gradlew test --info                                 # full output on failure
```

Gradle skips tests when nothing changed; add `--rerun-tasks` to force a run.

CI (planned, GitHub Actions) runs the same tests against a pinned MongoDB version and the RabbitMQ version of section 2 in service containers. These versions are the reference; a local server can be newer.

### 9.6 Test dependencies

- `spring-boot-starter-*-test` brings JUnit 5, Mockito, AssertJ, JSONassert, and Spring Test transitively — do not redeclare them.
- Use Awaitility for async assertions — never `Thread.sleep()`.
- New test-only dependencies go under `testImplementation` (or `testRuntimeOnly` for drivers), never `implementation`.

## 10. What not to commit

- Secrets, credentials, API keys — ever. Use environment variables / externalized config.
- IDE files, build output, `.DS_Store` (covered by `.gitignore`).
- Generated artifacts (jars, `build/` directories).
- Code copied from the legacy OpenCelium codebase — this is a ground-up rewrite. Legacy material is reference for analysis only.
