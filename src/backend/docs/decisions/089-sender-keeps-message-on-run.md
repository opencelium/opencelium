# 89. The sender keeps each message on a run until it has its effect

*Why:* RabbitMQ does not know if the database has a state, and it can lose a message.

- **The rule.** The sender sends a message on a run again until it has its effect: a question until its answer, a block until its confirmation, a stop until the worker ends the run. Core confirms a block only after its write to the database.
- **The receiver.** A message that comes again has no second effect.
- **The exception.** Core sends a job message 1 time (decision 73). A durable queue keeps it until the working file of the worker has it.
- **Rejected.** A durable queue for each kind of message: RabbitMQ keeps a message, but it does not know the effect.
- **Accepted risk.** A lost job message fails its run at the latest start time.
