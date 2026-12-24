# 77. Core signs each job message with the private key of its own key pair

*Why:* A worker must examine each job message, but the worker key file must not permit a false one.

- **The key pair.** Core makes 1 key pair for each installation. Core signs each job message with the private key, and the engine examines the signature with the public key.
- **The place.** The system DEK encrypts this private key and the private key of the engine of the monolith (decision 14). The worker key file holds the private key of the workers and the public key of core.
- **Rejected.** The signing key of the tokens: a worker with that key can make a session JWT (decision 17). 1 shared key: a stolen worker key file then permits false job messages.
- **Accepted risk.** A stolen worker key file opens the job messages of each tenant.
