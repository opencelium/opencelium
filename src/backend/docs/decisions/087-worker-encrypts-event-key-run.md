# 87. A worker encrypts each event of a run with the key of the run

*Why:* An event holds data of a customer, and the broker login must not permit a false event.

- **The events.** A worker encrypts each event of a run with the key of the run. Core accepts an event only for an open run and only with this key.
- **The copy.** Core keeps a copy of the key of each open run on a worker, encrypted with the DEK of the tenant (decision 14).
- **Without the key.** A worker signs its list of saved runs and its refusal of a job message.
- **Rejected.** A signature of the worker with an encryption for a key pair of core: 2 operations for each event, and 1 more private key. Only TLS: the broker reads each event.
- **Accepted risk.** A database backup can keep the copy of a key.
