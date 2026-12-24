# 71. 2 installation settings limit the calculation of 1 OCEL expression. The calculation accepts a value with the secret mark only in an operation that copies it

*(Extends decisions 3, 8, 9, 13, 20, 24, 64, 68 and 69. Closes a part of the open decision on the credential safety of the raw request node: a value with the secret mark in an expression at a run.)*

*Why:* An OpenCelium user writes each expression, and an external system gives its values. 1 expression on a large value can use the memory and a processor of a process that many runs share. Each installation has another size, so a fixed value of the code fits only some installations. A worker has no database (decision 9), so the calculation cannot read a setting. The failure of a node is visible. Thus an expression whose error depends on the content of a secret shows this content in many runs, a small part in each run.

- **The 2 settings.** 1 installation setting limits the memory of the values that 1 calculation reads and makes. The calculation counts this memory itself, and the number is approximate. Another installation setting limits the time of 1 calculation (decisions 13, 20). The time for the answers of the execution data does not count.
- **The declaration.** Core declares the 2 settings together with the 3 settings of the execution data (decisions 24, 69).
- **The limits on a worker.** Core reads the 2 settings at the start of a run and gives their values to the engine with that run. The caller gives them with each calculation. The calculation reads no setting, so a worker needs no database (decision 9). A changed setting applies only to a new run.
- **Above a limit.** A calculation above a limit gives an error. It is not a missing value, so no operator hides it (decision 69).
- **The memory of the process.** The memory limit of 1 calculation is a fixed part of the memory of its process or less. A higher setting does not change it (decision 69).
- **1 calculation.** The 2 limits apply to 1 calculation. They do not limit all calculations of a process together.
- **On the thread of the node.** A calculation runs on the thread of its node and has no thread of its own (decision 8). It examines its limits itself, also during the search of a pattern.
- **A value with the secret mark.** The calculation accepts such a value only in an operation that copies it into its result. Each other operator, function or list gives 1 error that is the same for each content. Thus no result without the secret mark and no error depends on the content of a secret (decision 68).
- **The accepted risk of the size.** The error above a limit is the 1 exception: it can show the size of a secret. It shows no character of the secret, and the design accepts this risk.
- **The condition and the items.** A value with the secret mark is an error as the condition of an IF node and as the items of a LOOP node. Thus no branch and no number of rounds shows a secret (decision 64).
- **No value in a log.** No application log line and no error message holds a value of a calculation (decision 69).

*(The names and the values of the 2 settings and the part of the memory of the process are in the workflows-expressions-calculation spec. The operators, the functions and the operations that copy a value are also there. The memory of all calculations of a process together stays on the [open decisions](../architecture.md#open-decisions) list. The question who changes an installation setting in the cloud mode also stays on that list. The checks of a secret global variable in a request at a run also stay there.)*
