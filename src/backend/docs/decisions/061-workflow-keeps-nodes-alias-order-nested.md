# 61. A workflow keeps its nodes by alias and their order as nested lists, without edges. The engine makes the promise graph from the order and the references

*(Extends decisions 3, 8, 16, 37 and 38. Changes the clause of decision 8 on the phase "execute": the entry before a node in the order is also an input of that node.)*

*Why:* An OpenCelium user builds a workflow as steps in an order, with blocks for an IF, a LOOP and parallel branches. A stored graph of nodes and edges permits a cycle, a jump and a join of unrelated branches. The check must then find each of them. With nested lists, each stored workflow has 1 order and no cycle. The check of a reference reads the place of a node from the order. A patch of 1 node changes 1 entry of a map. The engine needs a promise graph (decision 8), and the order and the references give each dependency of that graph.

- **The stored form.** A workflow holds a map of its nodes by alias and 1 order. It holds no edge and no graph.
- **The document.** Core keeps each workflow as 1 tenant document of the `workflows` collection (decision 16). The document holds the nodes, the order and the layout as 3 JSON texts, and each other field as a field of MongoDB. MongoDB limits the keys, the numbers and the depth of its own form, and that form can be many times larger than the JSON text. Core finds a workflow only through the other fields.
- **The order.** The order is a list of entries, and each entry names 1 node by its alias. The entry of an IF node holds 2 lists, and the entry of a LOOP node holds 1 list. The entry of a Parallel node holds 2 lists or more. Each alias occurs 1 time in the order.
- **The node types.** The 5 node types are the connector-operation node, the raw request node, the IF node, the LOOP node and the Parallel node. The Wait-for-Human node is a sixth type (decision 12).
- **The graph.** The engine makes the promise graph from the order and the references (decision 8). Core keeps no second form of a workflow.
- **The 2 dependencies.** A node waits for the entry before it in its list, also without a reference to that entry. A reference adds a data dependency.
- **The Parallel node.** The branches of a Parallel node start at the same time. The entry after a Parallel node waits for each branch. These are the fan-out and the AND-join of decision 8.
- **The start.** A workflow starts at the first entry of its order. A Parallel node as the first entry gives more than 1 start node.
- **What the form does not hold.** The form holds no jump, no cycle and no join of the branches of 2 Parallel nodes.
- **The references.** A reference names a node by its alias. 1 building block of `execution` reads each reference of a workflow. The check of core and the engine use it (decisions 3, 37, 38).
- **The expressions.** An object with only the key `$oc_expr` holds an OCEL expression. A workflow uses no other key that starts with `$oc_`.
- **As built.** Core keeps the nodes and the order as the OpenCelium user built them. Core adds no default value to a node.
- **The model.** The workflow model of `common` holds the nodes and the order, and it holds no edge.

*(The access to the connector of a node is in decision 62. The released form of a workflow and the workflow snapshot of a job message are not part of this decision. The field of the workflow document with the names of its global variables is in decision 65. The entry "The relation of the placeholder of an invoker and OCEL" stays on the [open decisions](../architecture.md#open-decisions) list.)*
