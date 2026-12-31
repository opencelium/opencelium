# 88. A worker has 2 processes: the supervisor stays on and controls the worker process

*Why:* A process that is off cannot get a message, and core has no way into the network of a worker.

- **The supervisor.** The host starts only the supervisor. It sends the heartbeat, gets the commands of core through the broker, and starts and stops the worker process.
- **The worker process.** It executes the runs, and only this process opens the working file (decision 74). A stop ends it.
- **1 jar.** The 2 processes come from `oc-worker.jar` and use 1 data directory.
- **Rejected.** An HTTP port or SSH: core needs a way into each network (decision 4). The service manager of the host: each host has another one. 1 process that only stops its engine: it cannot repair itself when it does not answer.
- **Accepted risk.** Core cannot repair the supervisor or the host.
