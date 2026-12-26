# 80. The script engine is replaceable: QuickJS in the process by default, and a separate script service in the cloud mode

*Why:* In the cloud mode, the code of many tenants must not run in a process with their secrets.

- **The contract.** The script runner calls each script engine through 1 contract: the code, the inputs, the limits and the time zone. Each script engine must pass the same tests.
- **The default.** The library `quickjs4j` has only Java code.
- **The script service.** It gets no secret. In the cloud mode, no process runs a script in QuickJS. Without a script service or its answer, the script gives an error.
- **Rejected.** GraalJS with an isolate: native code for each platform. Nashorn: it cannot stop a script without an end.
- **Accepted risk.** In the self-host mode, a vulnerability of QuickJS is in the process of the engine and core.
