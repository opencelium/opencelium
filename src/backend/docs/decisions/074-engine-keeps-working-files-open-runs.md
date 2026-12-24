# 74. The engine keeps the working files of its open runs, and a run continues in the same process after a restart. A run has no pause

*(Extends decisions 3, 4, 13 and 69. Changes the clause of decision 9 on the state of a worker: a worker keeps the working files of its open runs. Changes the clause of decision 11 on the engine: the engine uses the tenant ID of a job message as a label. Changes decision 12: a run has no checkpoint in the database, it does not continue on another worker, and it has no pause.)*

*Why:* A write to a local file costs almost nothing. A write to a database or to a second system after each step costs much, and it adds 1 more system for each customer. The replay of a run log gives the debugger (decision 75), so a pause at a breakpoint is not necessary.

- **The folder of a run.** The engine keeps 1 folder for each open run in its data directory, below a folder of the tenant. The folder holds the job message and the journal.
- **The journal.** The journal has 1 line for each event of the run. The line of a node holds the values that the execution data keeps for later nodes (decision 69), encrypted with the key of the run. Each other field holds no body and no secret.
- **The disk.** A run does not wait for the disk after each node. The engine forces the data to the disk at a short interval.
- **A restart.** After a restart, the engine reads the journal, makes the execution data again and continues the run. It skips each node and each round that the journal names as done.
- **A crash.** The engine sends an open `GET` request again. For each other method, the run fails, because nobody knows if the other system received the request. After a power failure of the host, the run fails.
- **The same process.** A run continues only in the process that has its folder. Thus a worker of a cloud installation has a disk that stays.
- **A worker that does not answer.** A worker sends a heartbeat. After a time without a heartbeat, core shows the runs of that worker as failed. The worker stops its runs after the same time without core.
- **No pause.** A run does not stop at a breakpoint, and it does not wait for a person.
- **The end.** The engine deletes the folder of a run after the last report of the run.

*(The names of the files and the values of the times are in the spec of the feature.)*
