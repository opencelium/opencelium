# Workflows: the continuation of a run after a restart

## User story
As an OpenCelium user, I want an open run to continue after a restart of OpenCelium, so that the external systems get all their data.

## Context
A run that ends in the middle leaves incomplete data in the external systems. Sections 3.3, 3.4 and 6.4 of the architecture document apply, and sections 3, 4, 8, 13, 14 and 16 of the [engine document](../../execution-engine-arch.md).

## Scope
An open run continues after the next start of its process, from the place where it stopped. This applies after a planned stop, a crash and a power failure of the host.

A waiting run stays in the run queue, and a failed run stays failed.

**The working file.** The engine keeps the data of its open runs in 1 SQLite file in the data directory.

- It holds the job message, the finished nodes and rounds, the values for later nodes, and the states that the run record does not have. For an open node with `retry` or `split`, it also holds the calculated values.
- The engine deletes and overwrites the data of a run after the run record has the end state. At its start, it deletes data that it cannot use. If the job message of a started run does not open, its data stays for 1 day (assumption), because a start with a wrong database has other keys. Its reports stay until core has them (workflows-run-log spec).
- The data directory must be on a local disk and must stay after a restart. In a container, it must be a volume.
- A second process with the same data directory stops at its start, and the error names the directory.

**The continuation.** At its start, core reads the run record of each saved run. A run continues only if its run record shows an open run without a stop. If not, the engine sends nothing and deletes the data. Without a run record, it deletes the data only after the longest downtime. Without an answer of the database, the run waits.

- A finished node and a finished round do not execute again. An open LOOP does not calculate `items` again.
- An open condition or script starts again, because it has no effect in an external system.
- A node without an open request starts again. A node with `split` continues with its next request.
- The engine sends the authentication steps again, because the working file holds no value of them.
- A list with pages starts again from its first page, because the engine saves no page. If its method is not `GET`, a list with 1 page or more counts as an open request.
- A wait before a repeat keeps its end time, but it is not longer than its full length.
- A run that did not start obeys its latest start time (workflows-run-start spec).
- All saved runs continue together, also above `runs.max-parallel`.

**The lost request.** After a crash, nobody knows if the external system did the work of an open request. The first row that applies counts:

| Open request | Effect after the start |
|---|---|
| Method `GET` | The engine sends it again. This is no try. |
| `retry` with a try that remains | The next try goes out after its wait, with the same values. The lost request counts as 1 try. |
| `onError` with `continue` | The node shows `failed`, and the next entry starts. |
| Each other request | The run fails. |

The failed request has the reason `request-lost`, and all rules for `timeout` apply to it, also for `split.onError`. The error names the node and the round. The message tells that the external system possibly did the work.

**The planned stop.** No new node, round, request or try starts, and a wait ends. The engine waits 30 seconds or less for the open requests and scripts. A request that is open after this time is a lost request. The run record keeps `running`.

**The longest downtime.** The **downtime** is the time when a process does not run or cannot reach the database. After a downtime of more than `runs.max-downtime-hours`, the run fails with `downtime-too-long` and never continues. The default is 24 hours, because nobody can repair a server at night.

- Core fails the run at its start, or another core instance does this at the end of the time.
- When only the database does not answer, the run continues, and core writes the states later. The stop procedure fails the run with `database-lost` 5 minutes before the end of the longest downtime. Thus a failed run sends no new request.
- The time without a process does not count for the longest run time.

**The stop by an OpenCelium user.** A run in the stop procedure gets its end state after the start. A run with a stop also gets `stopped` when its downtime becomes longer than 5 minutes. If not, a lost process blocks its workflow for 24 hours.

**The runs that cannot continue.** The run record keeps the finished nodes, and the data in the external systems stays.

| Code | Case |
|---|---|
| `downtime-too-long` | The downtime was longer than the setting. |
| `too-many-crashes` | The process had `runs.max-crashes` crashes while the run was open. The message tells that another run can be the cause. |
| `saved-data-not-usable` | The run started, and its data is missing, damaged or not readable. The same applies to a working file or a job message with another format number. |
| `process-ended` | The process ended before the run started, and the engine has no usable data of the run. |

- A planned stop is no crash, also when the host ends the process too early. The same applies to a start that core stops itself, for example without a database. Each other end is a crash.
- The release notes must name a changed format number.
- Core deletes a damaged working file and starts with an empty one.
- If the engine cannot write the working file, for example on a full disk, the stop procedure fails the open runs with `saved-data-not-usable`. The process then has no free place until it can write again and its disk has 32 MB of free space (assumption). The application log names the cause.
- The workflows-run and workflows-run-loop specs give `endedAt` and the state of each node that was `running`.

**The run record.** The field `restarts` holds how many times the run continued.

**The settings.** They are installation settings, and a change applies to later turns only. Each value is 1 or more, without an upper limit.

| Setting | Meaning | Default |
|---|---|---|
| `runs.max-downtime-hours` | The longest downtime of the process of a run | `24` |
| `runs.max-crashes` | The crashes after which an open run fails | `3` |

**The protection.** The engine encrypts each saved value with the key of the run, and it saves no plaintext of a secret. Only the IDs, the aliases, the states, the times and the numbers are readable. Only the system user of the process can read the files of SQLite. No application log line or error message holds a saved value.

**Accepted risks.**

- After a crash, a run can fail although the external system did the work. A new run then sends this data again.
- After a restart, a `GET` request or an authentication step can go out again, although an external system can limit its tokens.
- All runs that are open during 3 crashes fail, also when only 1 run is the cause. In the cloud mode, this includes other tenants.
- A run can continue 24 hours later with the values and the access levels of its turn.
- During a downtime, a run shows `running` and counts in the limits and for the second start. After the loss of the data directory, this applies until a stop or the end of the longest downtime.
- A process without the database does not get a stop. Its run can show `stopped` and send requests, also when the next run already started.
- After a downtime, a late run of a schedule can start next to the saved run of its workflow.
- After a return to an old backup, or with a copy of the data directory, the engine can send finished requests again. The same applies when a disk loses a confirmed write at a power failure.
- A backup of the data directory can keep encrypted data of ended runs.
- On Windows, only the access rules of the data directory protect the files of SQLite.
- The working file can fill the disk, and it does not become smaller. A slow disk makes each run slower.

## Acceptance criteria

### The continuation

- **WRR-01** Given an open run, when its process stops and starts again, then the run must continue and complete.
  1. A crash and a power failure give the same result.
  2. Each finished node and each finished round executes 1 time.
  3. The run record shows `restarts` 1.

### The lost request

- **WRR-02** Given an open `POST` request at a crash, when core starts, then the run must fail with `request-lost`.
  1. The engine sends no new request.
  2. With `continue`, the next entry starts.
  3. With `retry`, the same request goes out again, and `repeats` is 1.
- **WRR-03** Given an open `GET` request at a crash, when core starts, then the engine must send it again.
  1. A list starts from its first page.
  2. An open script runs again.

### The downtime

- **WRR-04** Given a downtime above `runs.max-downtime-hours`, when core starts, then the run must fail with `downtime-too-long`.
  1. No request goes out.
  2. Its finished nodes show `done`.
  3. Another core instance gives the same result.
  4. A shorter downtime does not count for the longest run time.
- **WRR-05** Given an open run, when the database does not answer for 10 minutes, then the run must continue.
  1. The run record later shows each state.
- **WRR-06** Given a stop directly before a crash, when core starts, then the run must show `stopped`.
  1. No request goes out.
  2. After 5 minutes of downtime, another core instance gives the same result.

### The runs that cannot continue

- **WRR-07** Given 3 crashes during an open run, when core starts, then the run must fail with `too-many-crashes`.
  1. A planned stop does not count.
- **WRR-08** Given saved data with another format number, when core starts, then the run must fail with `saved-data-not-usable`.
  1. A damaged working file gives the same result.
  2. The waiting runs start.

### The protection

- **WRR-09** Given an open run, when another system user opens the working file, then the host must refuse it.
  1. The file holds no readable value and no readable secret.
  2. After the end of the run and its last report, it holds no data of that run.

## Out of scope
- The workers, the broker, and the sign that a process does not answer.
- The continuation of a run in another process, and of a failed run.
- The run log, and a notification about a failed run.
- The conversion of saved data to another format number.

## Decisions that apply
Decisions 3, 4, 9, 12, 13, 21, 24, 39, 53, 69, 72, 73, 74, 75, 76, 77, 78 and 82.

The feature changes clauses of decisions 74 and 75: the storage, the open request after a crash, and the power failure.

## Open questions
None.
