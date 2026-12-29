# Workflows: the LOOP node in a run: the plan

## Approach
The flow of the engine gets the walk through the rounds of a LOOP. A LOOP has as many threads as rounds can be open, and each thread takes the next round of the list. The flow gives the current rounds of a node to each action. The execution data, the calculation of `items` and the actions of the nodes accept these rounds already. The script runner gets 1 more use: the list of a LOOP. The engine reports each execution of a node with its rounds. The run records of core add these reports to counts in memory, and they write only the counts. Thus the size of a run record does not depend on the length of a list. An error gets the field `round`. The feature has no new endpoint, no setting, no dependency and no package.

## Modules and packages

| Module | Package | Part |
|---|---|---|
| `common` | `common.transport` | The reports and the rounds of an error, a contract between the engine and core. |
| `execution` | `execution.engine.flow` | The walk through the rounds, their threads, the effect of a stop, and the contract for the values of a LOOP. |
| `execution` | `execution.engine.intake` | The implementation of that contract, with the execution data, the calculation and the script runner. The examination accepts a LOOP and examines `items` and `concurrency`. |
| `execution` | `execution.node` | The action for a script as `items`, and the errors at `items`, next to the ones of a condition. |
| `core` | `core.monitoring` | The counts and the states of the nodes in a LOOP, stored and in a response. |
| `core` | `core.dispatch.queue` | It forwards the new reports to the run records. |

The 2 deployment shapes use the same engine (decision 3) and the same reports. The feature of the workers gives the path of the reports from a worker.

## Decisions

1. **The counts of the executions.** Which block calculates the counts and the state of a node in a LOOP? Options:
   - a: the run records of core, in memory, from 1 report for each execution.
   - b: the engine, which reports complete counts.

   Recommended: a, because core already calculates each other state of a node there, also after a crash. A report stays a fact about 1 execution, as the run log must have it (decision 75). With b, 2 modules hold the rules of the states.
   Held by: test, WLO-08.

2. **The nodes of a LOOP.** How do the run records know which nodes are in a LOOP? Options:
   - a: each report on a node in a LOOP names the rounds and the outermost LOOP around the node.
   - b: the report of the start of a run names the LOOPs around each node of the workflow.

   Recommended: a, because core must know only the nodes that executed. At the end of the outermost LOOP, core gives these nodes their last state. A run that ends before that gives it at the end of the run. After the loss of the process, the read calculates it from the stored counts. The report of the start, and the report of a run that never starts, keep their form. With b, a run record of a large workflow gets counts for each node that never executed.
   Held by: test, WLO-04.

3. **The errors that come last.** The errors of the nodes that continued come after all other errors (workflows-run-errors spec, "The run record"). After an end of the process, core puts its own errors between the 2 groups. How does core know the groups? Options:
   - a: the report of the end of a run has 2 lists.
   - b: each error has a mark.
   - c: core keeps the alias and the rounds of each execution that continued.

   Recommended: a, because the engine already has the 2 lists. The alias alone is not sufficient in a LOOP. 1 node can continue after a failure in round 1 and have a mistake in round 2. With b, each new kind of error must set the mark correctly. With c, the memory grows with the number of rounds.
   Held by: test, the test of the 2 groups in the test strategy.

No decision is a candidate for section 7 of the architecture document. The threads of the rounds follow section 13 of the [engine document](../../execution-engine-arch.md).

## Interfaces and contracts

**The contract of the flow for a LOOP.** The flow declares it (design guide, rule 6), and it has 3 operations:

- The start of a LOOP in its current rounds. It gives the number of rounds, the errors of the list, or the end by the stop.
- The end of 1 round, only for a round that came to the end of `body`.
- The end of the LOOP after the end of each thread of its rounds, also after a stop. It comes only when the start gave a number of rounds.

The contract also tells if `items` is a script, as the contract of a condition does. Such a LOOP takes 1 place of the open nodes, but only until its list is ready.

**The 2 other contracts of the flow.** The execution of a node and the calculation of a condition get the current rounds as a parameter. Outside a LOOP, the rounds are empty.

**The reports.**

| Report | Change |
|---|---|
| The start of a node, the end of a node | They get the current rounds and the outermost LOOP. The end loses the mark of a node that continued. |
| The number of the rounds of a LOOP | New. It comes after the list is ready. |
| The end of a round | New. It comes only for a round that came to the end of `body`. |
| The end of a run | It gets 2 lists of errors (decision 3 of this plan). The limit of 100 errors applies to the 2 lists together. |
| An error | It gets the rounds. They are empty outside a LOOP and in the preparation. |

No report holds an element or another value of the run. The report of the end of a LOOP comes after all reports of its rounds.

**The endpoints.** The read of a run, the start and the stop give the same body. It gets the 3 fields of the spec: `rounds`, `executions` and `round`. The paths, the permissions and the status codes stay. The OpenAPI document describes the 3 fields, and it loses the code `loop-not-supported`.

**The stored run record.** A stored node gets the counts and the number of rounds, and a stored error gets its rounds. A stored node keeps the time of its last end while its LOOP is open, because the state after a crash must have it. A response shows this time only at the end of the LOOP. A count of executions that is 0 is not stored. The number of rounds is stored also when it is 0. A run record without these fields stays readable, so no migration is necessary.

**The job message.** Its form and its format number stay.

**The settings and the bootstrap properties.** None.

**The spec.** This pull request corrects 3 sentences on the run record in the [spec](spec.md). A field without a value is not in the response, as for `statusCode` and `endedAt` of each other node. The reason is decision 2.

## Test strategy

| Criteria | Tests |
|---|---|
| WLO-01, WLO-02, WLO-03 | Unit tests of the flow for the order, the open rounds and the next entry. Unit tests of the run execution for the element, the number and `[*]`. 1 full-application test with 3 tickets. |
| WLO-04, WLO-05 | Unit tests of the run execution, with an expression and with a script as `items`. |
| WLO-06, WLO-07 | Unit tests of the flow and of the stop sign. 1 full-application test for `round` in the response. |
| WLO-08 | Unit tests of the counts for each row of the state table. Full-application tests: the read of an open LOOP, the state after a crash, a planned end of the process with an open round. |

**The orders.** The unit tests of the flow use the flow fixture with its stop points, so a test selects which round ends first. These cases are necessary:

- The last round ends before the first round.
- An error comes in 1 round while 2 other rounds have an open request.
- The last entry of the only round fails without `continue`.
- A stop comes between 2 rounds, during the calculation of the list, and in the last open round.
- A thread of a round cannot start, or the JVM has no memory for it. The LOOP then waits for each round that started.
- 2 LOOPs are in 2 branches of a Parallel node, and a LOOP is in a round of another LOOP.

**The 2 groups of errors.** 1 node continues after a failure in round 1 and has a mistake in round 2. Then the process ends with an open node. The mistake must come first, then `process-ended`, then the failure of round 1.

**The fakes.** The fake nodes, the fake conditions and the recorded reports of `testsupport` get the rounds. 1 new fake gives the lists of the LOOPs. The fake script engine gives a list for a script. The full-application tests use the fake external system.

**The load.** 1 unit test executes a LOOP with 100,000 rounds and proves that an ended round leaves no object in the flow. The size test of the run record gets the largest workflow with each node in 1 LOOP.

## Risks

| Risk | How the plan handles it |
|---|---|
| The engine accepts a LOOP before the run record can show it, so a run record is wrong. | 1 task gives the 2 parts together. `loop-not-supported` stays until that task. |
| A LOOP that waits for its rounds holds a place of the open nodes, and its nodes wait for all time. | A LOOP holds no place during its rounds. A test has 20 open LOOPs with 1 node each. |
| A round ends the run, and the LOOP ends before another round. The run then deletes values that an open request must have. | The LOOP waits for each thread that started, with the same wait as a Parallel node. This wait throws nothing. |
| A round whose last entry fails or is stopped looks like a complete round. The LOOP then shows `done`, and its number of ended rounds is too high. | The walk of a round tells if each entry had its usual result. A look at the stop alone is not sufficient, because another round can have the error. |
| A report that comes 2 times or in another order makes the counts wrong. | In 1 process, a report is a call. With workers, each report has a number (engine document, section 10), and their feature must keep the order. |
| LOOPs in each other multiply their threads: 3 LOOPs with `concurrency` 50 can have 125,000 threads. | Only 20 nodes are open, and each other thread waits. The spec accepts this risk. |
| A LOOP with many small rounds takes the processor from other runs. | The thread of a round has the pauses of the flow, also for an empty `body`. |
| A secret global variable is in `items`. | The examination refuses it before the first request, as in a condition. The calculation also refuses the secret mark (decision 71). |
| The errors or the log show an element. | An error has only numbers for its rounds. A test looks for an element in the responses and in the log. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done.
- The architecture document, the engine document and the writing guide are updated when the plan changes them.
- The code `loop-not-supported` is in no code, no document and no OpenAPI description.
- `script-not-supported` tells only of an installation without a script engine.
- The specs `workflows-run`, `workflows-run-errors` and `workflows-scripts-run` tell the rules of a LOOP or point to the spec of this feature. Each task changes the sentences of its own function.
