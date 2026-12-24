# Execution data: the plan

## Approach
A new package of `execution` holds the execution data of 1 run. The engine makes it at the start of a run, with the references of each node. When a node ends, the execution data keeps only the values that later nodes read. A node asks through a view that knows the node and its current rounds. The view implements the contract of OCEL (decision 68), and each reference outside an expression uses the same view. The reader of a reference finds the kind of data, the execution data selects the round, and the path dialect evaluates the path. Each evaluation takes memory from 1 budget of the application.

## Modules and packages

| Package | Content |
|---|---|
| `execution.data` | The execution data of 1 run, the view of a reader, and the writes of the engine |
| `execution.ocel` | The contract for a value, with the 4 kinds of answer |
| `execution.path` | The JSON value that a path finds, the limits of an evaluation, and the memory budget |
| `core.dispatch` | The definitions of the 3 settings |

- The execution data is an execution feature, so it cannot be in `core` or `worker`. It cannot be in `common`, because it uses the path dialect.
- `execution.data` uses `execution.ocel`, `execution.reference`, `execution.path` and the workflow model of `common`. None of them uses `execution.data`.
- `core.dispatch` is the package of the Execution Dispatcher (section 3.4). It uses `settings` only.

## Decisions

1. **The place of the contract.** Which package of `execution` declares the contract for a value (decision 68)? Options:
   - (a) `execution.ocel`, in this feature. The execution data implements it.
   - (b) `execution.data`. The calculation uses the execution data directly.
   - (c) `execution.ocel`, in the feature of the calculation. Until then, the execution data has only its own types.

   Recommended: (a). OCEL then knows no source of a value, and the lower side declares the contract (design guide, rule 6). Option (b) is against decision 68. With option (c), the answers have 2 forms.

2. **The kept part of a result.** As a JSON value, a body of 20 MB takes 137 MB to 249 MB of memory. Its parse takes approximately 0.1 seconds. What does the execution data keep of a request and a response? Options:
   - (a) The values that later nodes read, as JSON texts, until no node can read them again. The memory budget also keeps the JSON values of the last large bodies.
   - (b) The full text, for the same time.
   - (c) The full text, until the end of the run.

   Recommended: (a). Most readers read small fields, so a LOOP keeps little for each round. Options (b) and (c) keep a large list for 1 field. Candidate for section 7, in record 69.

3. **The evaluations at the same time.** The evaluations together must stay in half of the memory (spec, "The limits"). How do they share it? Options:
   - (a) 2 steps. Each evaluation starts with a small fixed part, and many of them run at the same time. An evaluation that needs more stops. It starts again when the budget has the memory of its full limit.
   - (b) Each evaluation waits for the memory of its full limit.
   - (c) A fixed number of threads, as the connector test has.

   Recommended: (a). Almost all evaluations are small, and they do not wait for a large one. The restart is safe, because an evaluation changes no data. With option (b), an application with 2 GB of memory does only 1 evaluation at a time with the default limit. With option (c), the number of threads depends on the limit, but the limit is a setting.

4. **The plaintext of a secret global variable.** The execution data must not keep it (EXD-09). Where does an answer get it? Options:
   - (a) The engine gives 1 operation for each secret global variable. The operation gives the plaintext, and the execution data calls it for each question.
   - (b) The execution data holds the ciphertext and decrypts it.
   - (c) The execution data uses the secret provider SPI.

   Recommended: (a). The execution data then needs no key material: the engine opens the secrets of a run (decision 73). Candidate for section 7, in record 69. Option (b) breaks build rule 2 of section 6.9, because only `core.secrets` decrypts. Option (c) gives a run a write and a delete of secrets, and a worker has no secret storage (decision 9).

5. **The time of the settings.** A change of the 3 settings has no effect until core can start a run. When does core declare them? Options:
   - (a) In this feature.
   - (b) In the feature of the engine.

   Recommended: (a). A hand test can change them through the settings API. Option (b) splits EXD-07 between 2 features.

## Interfaces and contracts

**The contract for a value** (`execution.ocel`) has 1 operation. The question is a reference that the reader of a reference made, or the name of an item. The answer is 1 of 4 kinds:

- a value, which can be `null`, with or without the secret mark
- a missing value with 1 reason of the spec
- the error `secret-in-request`
- the error `above-limit`, with the limit.

No kind shows a value in its text form.

**The start of a run.** The engine gives these data 1 time:

- the order of the workflow, for the LOOPs around each node
- the references of each node, also in its expressions
- the start data and the global variables, each with its value or with the operation of decision 4
- for each `operation` node, the public values of its connector
- the 3 limits.

The Request Builder gets the same public values for an address (decision 50). Thus the execution data gets no protected value. Each other node type has no public values, so it gives `no-item`.

**The writes of the engine.** Each write occurs 1 time for a node and its rounds. A second write is an error of the engine, and it stops the run. The same applies to a question with a reference that the start did not name, or of a node after its reads end.

- Before the first round of a LOOP: its list. The list gives the elements and the number of rounds. This also ends the read of `items`.
- After a node: its request and its response, or its request only. This also ends its reads.
- For an IF node after its condition, and for a skipped node: the end of its reads.
- After a round and after a LOOP: the end of the reads in it.
- After the last node, also of a run that stops: the end of the run. It ends all reads and deletes all values.

Each part of a request is content, or the mark that it got a secret. A list with the secret mark is also not permitted.

**The view of a reader.** The engine asks for a view with the alias of a node and the numbers of its current rounds. The view implements the contract. The engine asks for an `rs` or `rq` value only after its node ends (decision 61).

**The evaluation of a path** (`execution.path`). 1 more operation gives the JSON value of a path. It tells apart: a value, `null`, no place, a body that is a text, and each limit. 1 operation keeps a body for many paths until its caller closes it. An evaluation that waits for memory ends kept bodies; later paths parse them again. The request client keeps its operations and its limits, and it takes the memory from the same budget. Its 2 rules stay: the number of processors, and 1 evaluation at a time on an application with less than 256 MB (connectors-test spec). A cancelled node stops its wait.

**The settings** (EXD-07). Each limit is a runtime setting, and its owner is the installation (decisions 20, 69).

The definitions in core are the 1 source of the defaults and the valid values, and `execution` has no copy. Core gives the 3 values with each run (decision 69). The feature adds no endpoint, bootstrap property, transport change or dependency.

## Test strategy
A new fixture of `testsupport` in `execution` takes the role of the engine. It writes the results of a workflow with 3 LOOPs, 2 IFs and 1 Parallel. The tests control the threads, the clock and the memory measure.

| Criterion | Test |
|---|---|
| EXD-01 | Unit in `execution`: each JSON type, a number with many digits, a wildcard with 0 values, and each header rule. The kept values. |
| EXD-02 | Unit in `execution`: each part of a request, and a text with a placeholder. |
| EXD-03 | Unit in `execution`: the start data, and a global variable whose source changes after the start. |
| EXD-04 | Unit in `execution`: 2 rounds on 2 threads, in 2 orders. |
| EXD-05 | Unit in `execution`: each round selector, 0 rounds, a skipped round, 2 LOOPs, and the kept values, also for a reader in an IF in a LOOP. |
| EXD-06 | Unit in `execution`: each reason of the table, and `null` at the place. |
| EXD-07 | Unit in `execution`: each limit and the value above it, an error that no node reads, a small evaluation during a large one, and 2 runs with different limits. Full application in `core`: the default, the limits and the owner of each setting. |
| EXD-08 | Unit in `execution`: each node type, and a text `{token}` in a response. |
| EXD-09 | Unit in `execution`: the mark with each path, a read of the part with a secret, and all log lines at the level TRACE. |

## Risks

| Risk | How the plan handles it |
|---|---|
| Many kept values fill the memory. | The budget does not count them. A limit for all data of 1 run is an input for the engine. |
| 2 large bodies do not fit together, so each path parses again. | Each answer stays correct, and only the time increases. A test measures 1,000 paths on a body of 20 MB. |
| The end of a node takes more time, also for a value that no node reads. | Each evaluation keeps the limits of EXD-07. |
| 2 evaluations wait for each other. | An evaluation takes its limit in 1 step, or all that the small parts leave. It holds nothing during the wait. |
| Many large evaluations of 1 run stop the other runs. | The small part of the budget is only for small evaluations. The large ones get the memory in the order of their starts. |
| The parse of a body has no limit of its own. | The parse uses the guard of the evaluation, and its memory counts. A kept JSON value counts its parse for each path, so each question gets the same answer. |
| The text of an exception holds a part of a body or of a path. | The packages keep only the kind of a failure, as `execution.path` does. No exception is a cause. |
| The JVM cannot measure the memory of a thread. | The spec gives the answer, and the application writes 1 warning to the log. |
| A stored node breaks the rule of a secret global variable. | The engine examines the place before a request (decision 64). The execution data still gives the secret mark, and it refuses the read of that part. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document and the writing guide are updated when the plan changes them.
- The folder `docs/decisions/` has the record 69, and the 3 open decisions name only their open part.
- The connectors-test spec names the shared memory budget, in the PR that changes the evaluations.
- Section 3.3 has a block for the execution data. Section 3.4 names the 3 settings in the Execution Dispatcher.
- The feature of the engine gets 3 inputs. Core gives the 3 values with a run, thus section 5.1 and the glossary entry of the job message change. All data of 1 run gets a limit. The workflow check and the engine find the references of a node through 1 building block of `execution` (decision 61).
