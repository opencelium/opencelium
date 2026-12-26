# 81. The scripts in QuickJS have their own platform threads and their own part of the memory budget

*Why:* QuickJS stops only when its thread gets an interrupt, and an interrupt must not reach the thread of a request or of a node.

- **The threads.** A check and a run of a script in QuickJS use 1 pool of platform threads for scripts only. The pool has 1 thread for each CPU or less.
- **The memory.** All scripts in QuickJS together use an eighth of the memory of the process or less. 1 script can always run.
- **Rejected.** The pool and the part of the path evaluations: the saves of the monolith then hold the threads of the runs. The thread of the caller: an interrupt can stop other work of that thread.
- **Accepted risk.** With little memory, only 1 script runs at a time.
