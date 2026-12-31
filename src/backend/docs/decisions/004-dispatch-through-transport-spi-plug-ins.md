# 4. Dispatch through a transport SPI with plug-ins: `local | amqp | custom`

*(It replaces "HTTP first, queue later". The transport is found at runtime, not set in the configuration.)*

- The monolith shape uses the in-process `local` transport. No infrastructure is necessary.
- The distributed shape must have a message broker (`amqp`, at-least-once delivery).
- The SPI lets users add Kafka, SQS, and other brokers.
- There is no HTTP dispatch path. Workers read from the broker. They are not servers.
- No property sets the transport. An earlier draft had `opencelium.execution.transport`. It was removed on purpose. No broker set: `local`. A broker connection set: `amqp`. The broker connection is a runtime setting (decision 13), so the UI can set it without a restart. A custom SPI implementation on the classpath replaces the automatic detection.
- With a broker that is set but not reachable, each new run waits, and its run record shows the reason ([workers-runs spec](../specs/workers-runs/spec.md)). Core does not change to `local`.
