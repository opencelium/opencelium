# 85. Core refuses each request of a locked or deleted OpenCelium user

*Why:* A session JWT stays valid after a lock or a delete (decision 18). A check in each feature can miss a new endpoint.

- **The check.** In the self-host mode, the main security filter chain asks the access control for the stored sender of each session JWT (decision 56). This is 1 database read by ID. In the cloud mode, it reads no sender (decision 41).
- **The responses.** They are those of decision 56, and they come before each error of a feature.
- **The second read.** A write with the stored sender asks again directly before the write, because a lock can come during a request (decision 67).
- **Accepted risks.** A request that runs at the time of the lock can continue to its end. After an unlock, an old session JWT is valid again until it expires.
