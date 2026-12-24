# 73. Core gives the engine 1 job message for each run, and the engine asks core for nothing during the run. A job message that the broker delivers a second time does not start

*(Extends decisions 3, 4, 9, 14, 39, 62, 63, 69 and 70. Changes the clause of decision 21 on the place of the cryptography: the engine decrypts a job message and the secrets of a run. Changes the clause of decision 62 on the data of a run: the error conditions of an operation are also in it. Changes the clause of decision 62 on the check at a run: core examines the access levels before the run. Closes the open decisions "Payload encryption and key distribution" and "Idempotent job consumption". Closes the open decision on the source of the values of an expression at a run.)*

*Why:* A worker has no database (decision 9). An engine that asks core during a run must have a path from each worker to core. A run then stops when core does not answer. A run that starts 2 times sends each request 2 times.

- **1 job message.** Core gathers all data of a run before the run. The data holds the workflow, the data of its connectors, and the pagination and the error conditions of its operations (decisions 39, 62). It also holds the global variables, the start data, the limits and the settings of the workflow. During the run, the engine asks core for nothing and uses no database of core.
- **The access levels.** Core examines the access levels of the owner of the workflow before the run (decision 70). The engine gets the data of a connector and of a global variable only after this check.
- **The same bytes.** The `local` transport gives the engine the bytes that the broker gets (decision 4). Core and the engine share no object.
- **Encrypted.** Core compresses and encrypts the full job message. Core encrypts each secret of the run a second time, with a key that it makes for that run. The engine decrypts a secret only for a request, and it keeps the plaintext only in memory.
- **The key of the engine.** Core encrypts the key of a run for the engine. In the monolith, core makes the key pair of its engine itself. With workers, the installation admin copies 1 worker key file to each worker. The key of a tenant does not leave core (decision 14).
- **The build rule.** The building block of `execution` that opens a job message and its secrets is a second place for cryptography with key material (decision 21).
- **A format number.** A job message has a format number. An engine that does not know the number refuses the job message.
- **A size limit.** An installation setting limits the size of a job message, in the 2 deployment shapes.
- **A second delivery.** The broker marks a message that it possibly delivered before. A job message with this mark does not start. Core does not send the job message of a run a second time.
- **A run that cannot start.** When a check of core before the run is not successful, core writes the run record as failed with the reason. The engine gets nothing.
- **The reports.** After the job message, the data of a run goes only from the engine to core, as reports (decision 75).
- **A global variable that a run changes.** The engine changes its own copy and reports the change to core as an operation. Core applies the operation and keeps the value (decision 63).
- **The stop.** The stop of a run is the 1 message that core sends to the engine during a run.

*(The codec of the job message stays on the [open decisions](../architecture.md#open-decisions) list. The names of the settings and the values of the limits are in the specs of their features.)*
