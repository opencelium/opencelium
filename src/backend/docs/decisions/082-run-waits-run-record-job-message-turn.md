# 82. A run waits as its run record, and core makes the job message at the turn

*Why:* The sequence and the limits of the runs must be the same in the 2 deployment shapes, also after a restart.

- **The wait.** Each run waits as its run record, in the database of its tenant. Core makes no job message during the wait.
- **The turn.** Core gives a run its turn only when a process has a free place, or when the transport is not available (decision 4). At the turn, core does the checks and makes the job message (decision 73). A run gets 1 turn.
- **Rejected.** The job message waits in the engine, or in the queue of the broker. Its data becomes old, and many job messages need much space.
- **Accepted risks.** A mistake shows only at the turn. A changed workflow applies to its waiting runs.
