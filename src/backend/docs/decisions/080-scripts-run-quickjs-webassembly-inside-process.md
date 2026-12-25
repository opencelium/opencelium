# 80. The scripts of a workflow run in QuickJS, as WebAssembly inside the process of the engine

*Why:* An OpenCelium user writes the code of a script. A script without an end must not stop the runs of other tenants.

- **The choice.** QuickJS runs through the library `quickjs4j`, which has only Java code. Thus no other program is necessary on a host.
- **The limits.** The default limits of the library are not sufficient. The script runner must limit the time, the memory and the printed text of each call.
- **Rejected.** GraalJS with an isolate: it has native code for each platform. Nashorn: it cannot stop a script without an end. A separate process: 1 more program on each host.
- **Accepted risk.** A vulnerability of QuickJS is in the process of the engine, and in core at each save. No setting turns the scripts off.
