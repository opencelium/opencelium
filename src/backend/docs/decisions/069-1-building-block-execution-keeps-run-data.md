# 69. 1 building block of `execution` keeps the run data of 1 run and implements the contract of the values. The run data stays in memory only while a process executes the run

*(Extends decisions 3, 8, 9, 11, 12, 13, 20, 22, 24, 39, 49, 50, 61, 62, 64 and 68. Closes a part of the open decision on the source of the values of an expression at a run. Closes a part of the open decision on the credential safety of the raw request node: the read of a request with a secret at a run. Closes a part of the open decision on the size limit of a response body at an execution: the limit is an installation setting.)*

*Why:* Each reference of a workflow needs a value at a run, and OCEL asks 1 contract for it (decision 68). With 1 building block for all values, the check of the rounds and the rules for a secret are in 1 place. The rounds of a LOOP can execute at the same time (decision 8), so a result must not change after its node ends. A worker has no database (decision 9), so the values stay in memory. A reference to the request of a node can copy a secret (decision 64), so the run data must not keep that value. 1 path on a large body can use all the memory of a process, and each installation has another size, so the limits are settings.

- **The place.** 1 building block of `execution`, the run data, keeps the values of 1 run. The 2 deployment shapes use the same building block (decision 3).
- **The contract.** The run data implements the contract that gives OCEL each value (decision 68). The engine gives the run data of the run with each calculation.
- **1 source.** The run data also gives the value of each reference outside an expression. Thus each reference of a workflow has 1 source.
- **The content.** The run data holds the start data, the global variables of the run and the public items of the connectors of the nodes. It also holds the list of each LOOP, and the request and the response of each node that executes.
- **The values from the start.** The run gets the value of each global variable at its start. A later change of a global variable changes no answer of that run.
- **1 run.** The run data belongs to 1 run, and an answer holds no value of another run. The run data knows no tenant (decision 11).
- **In memory.** The run data keeps its values in the memory of the process that executes the run. It reads no database and uses no transport (decision 9).
- **The end.** The run data ends when the process stops the execution of the run. It does not stay after the end of the run.
- **A result does not change.** The run data gets the result of a node when that node ends. The result does not change after that, so parallel rounds read the same values (decision 8).
- **The rounds.** The run data keeps 1 result for each round in which a node executes. A reader in a LOOP gets the values of its own round (decision 61).
- **The answer.** An answer is a value, the value `null`, a missing value with a reason, or an error (decision 68). A reason holds no part of a value.
- **Only data.** An answer is only data. The engine reads no reference and replaces no placeholder in a text of an answer (decisions 62, 68).
- **The limits.** The installation setting `runs.max-response-size-mb` gives the largest size of a response body at an execution (decisions 13, 20). The run data applies it to each body that a path reads. 2 more installation settings limit the time and the memory of the evaluation of a path. The levels of a body have a fixed limit, a value of the code.
- **The limits on a worker.** Core reads the 3 settings at the start of a run and gives their values to the engine with that run (decision 24). The engine reads no setting, so a worker needs no database (decision 9). A changed setting applies only to a new run.
- **Above a limit.** An answer above a limit is an error, and it is not a missing value.
- **1 memory budget.** All evaluations of a process at the same time have 1 memory budget, also the evaluations of a connector test (decision 49). The budget is half of the memory of the process or less, and a higher setting does not change it. A process with less than 256 MB still does 1 evaluation of a connector test at a time.
- **The public items.** The run data gets only the public values of a connector, the same public values that the Request Builder gets for an address (decision 50). It gets no other value of a connector.
- **The placeholders in a request.** In the request of a node, a placeholder outside an expression stays a placeholder (decision 62). Thus no request in the run data holds a value of a protected or private item.
- **The secret mark.** The value of a secret global variable has the secret mark in each answer (decision 68). The run data keeps no plaintext of that value between 2 answers (decision 13). The caller of the run data gives an operation for the plaintext, and the run data has no key material.
- **A request with a secret.** The run data keeps no part of a request that got an answer with the secret mark. A reference to that part gets an error (decision 64).
- **No value in a log.** No application log line and no error message holds a value of the run data.

*(The way a worker gets the public items of a connector and the global variables stays on the [open decisions](../architecture.md#open-decisions) list. The checkpoints, the files of a run and the continuation of a run are not part of this decision (decision 12). The other checks of a secret global variable at a run, the run log, the failure of a node with a response above the limit, and the limit of paging are also not part of it. The question who changes an installation setting in the cloud mode stays on the list.)*
