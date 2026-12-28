# 8. Promise-based (dataflow) execution

*Why:* A DAG with fan-out, AND-joins, and parallel loops maps naturally to promises. Blocked waits hold threads and serialize branches. A reactive framework changes each method signature.

- The lifecycle of a node has 2 phases. **Prepare** is immediate. The engine parses the node and evaluates the OCEL that it can already evaluate. It identifies the inputs that are not available yet and subscribes to the promises that will deliver them. Then it continues with the next node. **Execute** is triggered: when the last input promise completes, the placeholders get the real data and the request is sent.
- Graph semantics: fan-out = more than one subscriber on one promise. AND-join = `allOf` over the branch promises. Parallel LOOP = a limited number of open rounds. When a round ends, the next round starts (decision 72).
- Implementation: promises (`CompletableFuture` style) for coordination. **Virtual threads** do the operations in a node, so that the code in a node looks sequential. Each branch has its own virtual thread, and the join waits for all of them (decision 72). The structured concurrency of the JDK is a rejected option. It cancels the other branches after a failure and interrupts their open requests, against decision 72. It is also a preview API in Java 25. No reactive framework.
- The preparation is bounded. LOOP iterations are prepared in windows, only when necessary, not all 50,000 at the start.
- Visibility: each promise and node carries the execution ID and the node ID into logs and events. The node state (`prepared`, `waiting-on`, `running`, `done`, `failed`) can be examined. This supplies the live WebSocket stream.
- Testability: engine tests must be able to complete promises in controlled orders, also in the worst orders. The executor and the clock are always injected.

*(The order of the nodes, from which the engine makes the promise graph, is in decision 61. An entry of the order also waits for the entry before it.)*
