# 79. The 2 key pairs of the job messages use X25519 and Ed25519

*Why:* A worker sends its public keys in each heartbeat ([workers spec](../specs/workers/spec.md)), so the keys must be short. The JDK has the algorithms, so `execution` needs no library.

- **The key of a run.** Core encrypts it for the engine with X25519, HKDF-SHA256 and AES-256-GCM, in the sequence of RFC 9180 (HPKE, base mode).
- **The signature.** Core signs each job message with Ed25519. A worker signs its heartbeat with its own Ed25519 key pair.
- **Rejected.** RSA with 3072 bits: a long key, and a new key pair needs 0.1 to 0.6 seconds. A JOSE library: 1 more library in `execution`, and its text form makes each job message a third larger.
- **Accepted risk.** The code of OpenCelium joins 3 operations of the JDK. RFC 9180 has no test vector for X25519 with AES-256-GCM. A test examines the join with its test vectors for AES-128-GCM.
