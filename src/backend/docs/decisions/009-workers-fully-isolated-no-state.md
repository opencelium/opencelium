# 9. Workers are fully isolated and have no state

No MongoDB access. A worker keeps only its working file, its key pairs, the public key of core, the last number of its heartbeat and the stop of an admin (decisions 74, 77, 88). The job message is self-contained: workflow snapshot, credentials, and Global Params, encrypted on the broker. All output leaves the worker as events. Local log files are a temporary spool. More workers add capacity after an admin adds each of them ([workers spec](../specs/workers/spec.md)). And infrastructure that only core has cannot get into the engine.

*(The term "global variable" replaces the term "Global Params": decision 63.)*
