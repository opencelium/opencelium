# 87. A worker encrypts each event of a run with the key of the run

*Why:* An event holds data of a customer, and the broker login must not permit a false event.

- **The events.** A worker encrypts each event of a run with the key of the run. Core accepts an event only for an open run and only with this key.
- **The copy.** Core keeps an encrypted copy of the key of each open run (decision 14), until the end of the run.
- **Without the key.** A worker signs the report of a job message that it refuses.
- **Rejected.** A signature of the worker with an encryption for a key pair of core: 2 operations for each event, and 1 more private key. Only TLS: the broker reads each event.
- **Accepted risk.** A backup of the database can keep the copy of a key.
