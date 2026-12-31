# 78. A job message has 1 JSON form, without a codec interface

*Why:* The nodes of a workflow are JSON, and the compression removes most of the size.

- **The form.** The data of a job message is 1 JSON text. 1 building block of `common.transport` writes and reads it.
- **The format number.** 1 format number names the form of all messages between core and a worker (decision 73). The reader refuses an unknown field, but not in a node. Thus each change of the form or of a node field gets a new format number when a released engine knows the old form.
- **Rejected.** A codec interface with JSON as its first implementation: it has only 1 implementation. Protobuf: core must change the JSON of each node into a second form.
- **Accepted risk.** Until its upgrade, a worker with another number gets no run, and its open runs count as not reachable.
