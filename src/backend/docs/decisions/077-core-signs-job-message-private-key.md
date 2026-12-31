# 77. Core signs each job message with the private key of its own key pair

*Why:* A worker must examine each job message, but the keys of a worker must not permit a false one.

- **The key pair.** Core makes 1 key pair for each installation. It also signs each other message to a worker, but not its public key. The engine examines the signature with the public key.
- **The place.** The system DEK encrypts this private key and the one of the engine of the monolith (decision 14). Each worker makes its own 2 key pairs, for encryption and signatures. The public keys go through the broker ([workers spec](../specs/workers/spec.md)).
- **Rejected.** The signing key of the tokens: a worker can then make a session JWT (decision 17). 1 shared key: a stolen key permits false job messages. 1 key file for all workers: a stolen file opens each job message.
- **Accepted risk.** A stolen private key opens each job message for that worker. The broker login permits a false public key before the add.
