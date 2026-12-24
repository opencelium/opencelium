# 72. The flow of the engine walks through the order of a workflow, on virtual threads. 1 stop procedure applies to each reason, and it interrupts no open request

*(Extends decisions 3, 61, 68 and 69. Changes the clause of decision 8 on the 2 phases and on the promises: the engine makes no promise graph. Changes the clause of decision 8 on a branch with a failure: the engine interrupts no open request. Changes the clause of decision 61 on the promise graph.)*

*Why:* A save refuses a reference to a node that is not earlier in the order (decision 61). Thus each value that a node reads is there when the node starts, and a graph of promises adds no function. A walk through the order is simple code, and a virtual thread that waits costs almost nothing. A request that the engine interrupts leaves an unknown state in the other system.

- **The walk.** The flow walks through the entries of the order in sequence. A step calls the action of its node. An IF node selects 1 branch. A Parallel node gives each branch its own virtual thread and waits for all branches. A LOOP node gives each open round its own virtual thread.
- **The rounds.** When a round ends, the next round starts. A LOOP has no fixed groups of rounds.
- **The preparation.** Before the first request of a run, the engine reads each text of each node 1 time. It makes the parts of each field, the tree of each expression (decision 68) and the list of the readers (decision 69). A mistake that needs no value of the run fails the run before the first request.
- **The stop procedure.** 1 procedure applies to a failed node, an internal error, a stop by an OpenCelium user and a limit of the run. No new node and no new round starts. A request that waits for a free place does not go out. An open request ends.
- **The errors.** A failed request follows the choice of its node. A mistake in the workflow and an internal error stop the run. A LOOP can let a failed round end without a stop of the run.
- **The threads.** A virtual thread does the work that waits. A calculation on a virtual thread gives the processor to the next thread at a short interval. Work that only calculates for a long time runs on a pool of platform threads.
- **The limits.** A limit for requests at the same time makes a node wait, and it gives no error. A node waits for the place of its connector before the place of its run.
- **The memory.** 1 memory budget of the process gives memory to the work that uses much memory (decision 69). Work without memory waits.
- **No order of the writes.** The engine keeps no order between 2 requests to the same connector in 2 branches or in 2 rounds.
- **The tests.** The tests of the flow control the threads and the clock. They let the branches and the rounds end in each order.

*(The document of the architecture of the execution engine gives the details. The fields of a node and of a LOOP for a failure, and the values of the limits, are in the specs of their features.)*
