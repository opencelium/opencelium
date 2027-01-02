# Workflows: the continuation of a run after a restart: the plan

## Approach
The engine writes each step of a run into the working file, and the thread of a node waits for this write. At the start, the engine gives core a list of its saved runs, and core gives 1 answer for each: continue, end or delete. The engine then makes the execution data again from the steps and gives core all states again. The flow walks through the order again and skips each finished node and each finished round. The run record holds the ID of its process and the end of its longest downtime, so core also finds a run without saved data. When the run record has an end state, core confirms this, and the engine deletes the data.

## Modules and packages

| Package | Change |
|---|---|
| `common.transport` | The time in each report, the 2 new limits in the job message, the confirmation of the end of a run |
| `execution.state` (new) | The working file: its folder, its exclusive lock, the thread that writes, the saved runs |
| `execution.secrets` | The encryption of a saved value with the key of the run. It binds the value to its run and its step. |
| `execution.data` | The saved form of a kept value, and the execution data from saved values |
| `execution.node` | The saved form of the calculated values, the open request, the reason `request-lost` |
| `execution.engine` | The flow that skips finished entries, the planned stop, the list and the answers |
| `core.config` | The process ID in the data directory |
| `core.monitoring` | The new fields of the run record, the calculated ends |
| `core.dispatch.restart` (new) | The continuation at the start of core |
| `core.dispatch` | The 2 settings, the places of the saved runs, the list of the tenants, the last states at a planned stop, the beans of the engine |

`execution.state` knows no node and no path: it gets names, numbers and texts. A worker uses it too, so it is not in `core` (decisions 3, 74). The host application gives it the data directory.

## Decisions

1. **The identity of a process.** How does core find its runs after a restart? Options: (a) a random process ID in a small file of the data directory, and in each run record from its turn. (b) only the list in the working file. Recommended: (a). With (b), core does not find a run after damage of the working file, or before the engine accepted it.
   Held by: test WRR-08.1, and a test of `process-ended`.
2. **The way of the answers.** How does core give the engine its answers? Options: (a) direct calls in the same process, as for the planned stop. (b) new operations of the transport SPI. Recommended: (a), because they are in 1 process. A worker gets messages (decision 73). With (b), a broker gets operations that it cannot do. Only the confirmation uses the transport, as the stop does.
   Held by: review. The `workers-runs` feature gives the answers to a worker.
3. **The states after a restart.** How does the run record get the states that it does not have? Options: (a) the engine gives all states of the run again, with their times. (b) each report has a number, and the engine gives only the reports that core did not confirm. Recommended: (a). In a LOOP, the run record has only sums, so with (b) core does not know their rounds.
   Held by: test WRR-01, WRR-05.
4. **The values of a finished round.** When does the engine delete them? Options: (a) at the end of the round, except the values that a node after the LOOP reads. The states stay. (b) at the end of the run. Recommended: (a). With (b), 10,000 rounds with 100 KB each need 1 GB of the disk.
   Held by: a test: after 1,000 rounds, the file holds only the values of the open rounds.
5. **The journal of SQLite.** Options: (a) the write-ahead log, a side file with the new content. (b) the rollback journal, a side file with the old content. Recommended: (a), because a forced write was 3 to 4 times faster in our measurement. SQLite overwrites the deleted rows with zeros, and the engine cuts the side file to 0 bytes.
   Held by: test WRR-09.2.
6. **The place of the native library.** Options: (a) a folder in the data directory. (b) `/tmp`, the default. (c) a fixed path in the container image. Recommended: (a), because many containers permit no program in `/tmp`. An operator can still select (c) with the option `org.sqlite.lib.path` of the library.
   Held by: a test of the folder, and a hand test in a container.
7. **The version of the SQLite library.** Options: (a) our own pinned version, `org.xerial:sqlite-jdbc` 3.55.0.0. (b) the version of Spring Boot, 3.53.2.1. Recommended: (a). SQLite 3.54.0 repaired 10 published vulnerabilities. The root build file sets it for all modules: if not, `oc-app.jar` gets (b).
   Held by: a test of core reads the version of SQLite.
8. **The test of a crash.** Options: (a) 1 test class of core starts a real process, kills it and starts it again. The other tests only close the file as a crash does. (b) only these other tests. Recommended: (a), because only a killed process shows what is on the disk.
   Held by: the test itself.

## Interfaces and contracts

**The files in the data directory:**

- A file with the process ID.
- A folder with the working file, its side file and the native library. Only the system user of the process can open the folder and its files. SQLite keeps its temporary data in memory.
- SQLite holds an exclusive lock from the start. The error of a second process also names the property `opencelium.data-dir`. Then the engine deletes the native libraries of earlier crashes.

The manifest of `oc-app.jar` gets `Enable-Native-Access: ALL-UNNAMED`, because Java 25 shows a warning without it.

**The contracts of the engine, by responsibility:**

- **The saved runs:** each run with its ID, its tenant ID and the end of its longest downtime. A run with too many crashes has the reason. A run without usable data is not in the list, and the engine deletes its data. Core then ends it as a run without saved data.
- **The answer:** 1 of 3. *Continue.* *End*, as `stopped` or with a code: the engine gives the states and sends nothing. *Delete.*
- **The free place:** before each turn, core asks if the engine can write.
- **The planned stop** gives a run no end state. A run that ends in the 30 seconds ends as usual.

**The answer of core.** 1 conditional write selects *continue*: the run is open, has no stop and is in its longest downtime. It also writes the sign of life, and `restarts` from the count of the engine. Core does this only when the application is ready. Each saved run gets its place before the first turn. Each tenant has its own thread. A run record without saved data gets its end from core.

**The steps of an open request** (`execution.node`): the action saves each request that is not a `GET`. It waits for the disk before the request goes out. The run intake does the same for a job message.

- For `retry` and `split`, the file gets the calculated values, also with `GET`.
- With `continue`, it gets the values of this request that later nodes read. A second calculation can give other values.
- The result of a `split` request, the end of a wait, the number of repeats and the last error are also steps.

**The reports** (`common.transport`): the engine gives the time of each step. A state needs no forced write, because the engine gives it again. The confirmation tells that the run record has an end state.

**The run record.** 3 new fields: `restarts`, the process ID and the end of the longest downtime. A read shows only `restarts`. Each sign of life moves the end of the longest downtime. A record without this field keeps the limit of 6 minutes. The list of the tenants with waiting runs also keeps a tenant with an open run. Thus core finds all runs of its process.

**The number of crashes.** While the engine reads or executes a run, this run has a crash mark in the working file. The planned stop sets the stop signs, and then it removes all crash marks before it waits. At the start, each crash mark adds 1 crash.

**The used run time.** The engine writes it into the working file at a fixed interval, and the longest run time continues from there.

**The format numbers.** The working file starts with 1. The number of the job message stays, because no engine is released (decision 78).

**The settings** are runtime settings of the installation (architecture section 6.4). No bootstrap property and no endpoint is new.

## Test strategy

| Criteria | Kind of test |
|---|---|
| WRR-01, WRR-02, WRR-03 | Unit tests of the flow, the execution data and the tries with a real working file. The killed process has an open `POST`, an open `GET` and a LOOP. |
| WRR-04, WRR-05, WRR-06 | Full-application tests with the moved clock, the database relay and a second core instance |
| WRR-07, WRR-08 | Unit tests of the crash marks and of the start. 1 full-application test for each |
| WRR-09 | Unit tests of the permissions and of the bytes of all files, also after a crash |

More tests:

- **The order of the disk:** the forced write ends before a `POST` goes out, and before a run starts.
- **The skip:** a crash after each step of 1 workflow with an IF, a Parallel, a nested LOOP and a wait. The result stays equal.
- **2 errors:** a run with a failed node and an open `POST` sends nothing and shows both.
- **The stop:** before, during and after the conditional write. A planned stop does not wait for the end of a run that continues later.
- **The full disk:** no request goes out. A run starts after the repair.
- **1 damaged value:** only its run fails.
- **The format:** the code reads a stored example file. A red test tells that the format number must change.
- **The logs:** no line has a saved value.

The tests use the fakes of `testsupport`: held requests, the database relay and the moved clock. The helper for 2 core instances gives each one its own data directory with the same master key.

## Risks

| Risk | How the plan handles it |
|---|---|
| The delete of a large run holds the thread that writes. | The engine deletes in small parts between the other writes. |
| An operator copies the data directory for a second core instance. | The documents name only the master key for a copy. |
| The data directory also permits no program. | The start stops, and the error names `org.sqlite.lib.path`. |
| workflows-run-split and connectors-limits change the same code. | The tasks of this feature start after them. |

## Definition of done
- Each criterion of spec.md has a test that passes.
- `./gradlew build` is green.
- The hand tests of tasks.md are done. 2 use the real jar: no programs in `/tmp`, and a power failure of a virtual machine.
- A build rule for `core`, `execution` and `worker` permits the SQLite library and `java.sql` only in `execution.state`. Architecture 6.9 and CONTRIBUTING 8 have it.
- Architecture 6.8 and CONTRIBUTING 9.1 have 2 exceptions: a real file in `execution`, and a real process in 1 test of `core`.
- The jar has the license file of the SQLite library.
- Architecture sections 3.3, 3.4, 4.1 and 6.4 name the process ID, the list of the tenants, the exclusive lock and the native library. Each process has its own data directory.
- The task that changes a behaviour also corrects the closed specs:

| Task | Closed spec and clause |
|---|---|
| The planned stop and the crash | workflows-run: the end of the process, WRN-09, the working files |
| The downtime | workflows-run: `database-lost`, `process-ended`. workflows-run-limits: `process-ended`, a restart, the 5 to 6 minutes, the pause of 5 minutes, the places above the limit |
| The LOOP | workflows-run-loop: the end of the process, WLO-08.3 |
| The lost request | workflows-run-retry: a wait at a planned stop, `repeats`, the failures with a repeat. workflows-request: the reasons of a failed request |
| The last task | "Out of scope" of the 4 run specs, workflows-run-start, workflows-run-split and execution-data |
