# 86. 1 building block of `execution` holds the AMQP connection, with the Java client of RabbitMQ

*Why:* Core and each worker must have the same TLS check. An admin changes the broker settings at runtime (decision 4), and Spring AMQP expects fixed values at the start.

- **The place.** The package `execution.transport.amqp` holds the connection of core and of each worker. The `amqp` transport uses it.
- **The library.** Only this package uses the Java client of RabbitMQ, and a build rule examines this. The root build file pins the version.
- **Rejected.** A connection in `core` with a copy in `worker`: the 2 TLS checks can become different. Spring AMQP. The version of Spring Boot: it had published vulnerabilities.
- **Accepted risk.** The pinned version does not follow an upgrade of Spring Boot.
