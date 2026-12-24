# 74. The engine keeps the working files of its open runs, and a run continues in the same process after a restart. A run has no pause

*(Extends decisions 3, 4, 13 and 69. Changes the clause of decision 9 on the state of a worker: a worker keeps the working files of its open runs. Changes the clause of decision 11 on the engine: the engine uses the tenant ID of a job message as a label. Changes decision 12: a run has no checkpoint in the database, it does not continue on another worker, and it has no pause. Changes the clause of decision 9 on the removal of a worker: the open runs of a removed worker fail. Changes the clause of decision 39 on the checkpoint: the journal holds the kept values of the 1 response and no page. Changes the clause of decision 61 on the node types: a workflow has no Wait-for-Human node.)*

*Why:* A write to a local file costs almost nothing. A write to a database or to a second system after each step costs much, and it adds 1 more system for each customer. The replay of a run log gives the debugger (decision 75), so a pause at a breakpoint is not necessary.

- **The folder of a run.** The engine keeps 1 folder for each open run in its data directory, below a folder of the tenant. The folder holds the job message and the journal. The engine limits the access to the folder to its own process.
- **The journal.** The journal has 1 line for each event of the run. The line of a node holds the values that the execution data keeps for later nodes (decision 69), encrypted with the key of the run. Each other field holds no body and no secret.
- **A restart.** After a restart, the engine reads the journal, makes the execution data again and continues the run. It skips each node and each round that the journal names as done. It continues only a run that it confirmed to the transport before the stop.
- **A crash.** After a crash of the process, the engine continues the run from the journal. It sends an open request again only if a second send is safe. If not, the run fails, because nobody knows if the other system received the request. After a power failure of the host, the run fails.
- **The same process.** A run continues only in the process that has its folder. Thus each worker has a disk that stays after a restart, and the open runs of a removed worker fail.
- **A worker that does not answer.** A worker sends a heartbeat, and core sends its own heartbeat to the workers. After a time without the heartbeat of a worker, core shows the runs of that worker as failed. The worker stops its runs after the same time without the heartbeat of core.
- **No pause.** A run does not stop at a breakpoint, and it does not wait for a person.
- **The end.** The engine deletes the folder of a run after the last report of the run.

*(The names of the files and the values of the times are in the spec of the feature.)*
