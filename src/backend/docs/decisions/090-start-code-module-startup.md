# 90. The code that core and a worker use before Spring is in the module `startup`. `execution` holds only the engine

*Why:* No run of a workflow uses this code. In `execution`, it makes the engine a full application.

- **The module.** `startup` is a library: the env file reader (decision 26), the data directory, the start errors and the shared part of the setup wizard.
- **The boundary.** `execution` and `startup` do not depend on each other. An engine block gets a path and gives its own error, and the application makes the start error.
- **The rule.** A building block goes to `execution` only when a run uses it.
- **Rejected.** A package of `execution`. `common`: this code uses Spring Boot. A copy in each application: each repair is then necessary 2 times.
- **Accepted risks.** The build has 5 modules. Each application has its own code for that start error.
