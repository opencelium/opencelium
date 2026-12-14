# Design guide for the code

This guide gives the rules for the design of a class in the backend. The [architecture document](architecture.md) gives the modules, the features and the decisions. This guide starts where that document stops: inside a feature package.

The rules apply to each class of each module. They are the same for each feature.

## The role of a class

A class has 1 role. The role says what the class does:

| Role | The class does this | The class does not do this |
|---|---|---|
| **Entry point**: a controller, a filter, a job, a runner, a listener, a transport endpoint | It changes an input from outside into 1 call of a service, and the result into the output. | It holds no rule of the feature. It uses no repository. |
| **Service**: a class with rules of the feature, in an application or in the engine | It holds the rules. Each public operation is complete (rule 3). | It does not know the form of the input or of the output, for example HTTP or a job message. |
| **Repository** | It reads and writes the stored data of its feature. | It holds no rule of the feature. |
| **Stored type** | It gives the form of the data in the database. | It does not leave its package. |
| **Client**: a class that calls another system | It changes a value into a request, and the answer into a value. It applies the time limit of the request. | It holds no rule of the feature. It uses no repository. |
| **Value**: a command, a result, an event, a value type | It carries data, and it examines its own format and limits. | It does not change after the constructor. It calls no service. |
| **Contract**: an interface with 2 or more implementations, an interface that a lower feature declares (rule 6), an interface that a framework implements, or an interface of the API of a feature (rule 12) | It says what each implementation does. | It names no implementation. |
| **Configuration** | It makes the beans and declares the settings of the feature. | It holds no rule of the feature. |

## The rules

1. **1 role and 1 responsibility.** A class has 1 role of the table. 1 sentence, without "and" between 2 subjects, says what the class does.
2. **The owner of the data changes the data.** Each operation that changes the stored data of a feature is in that feature. A rule that only uses the data of another feature stays in its own feature. It reads the data through the API of the owner.
3. **A public operation of a service is complete.** It does each step that keeps the data correct, in the correct order. It leaves no second call and no clean-up to its caller. A change that must be all or nothing is 1 conditional update of 1 document. No operation uses a transaction over 2 documents.
4. **A feature has 1 API.** The API is its public services, 1 for each responsibility, and the values in their signatures. Each other class is package-private. A class is public only when another package uses it. A class in a sub-package can be public for its own feature, and the package rules keep other features out. A service changes a stored type into a value, and it gives a caller only the data that the caller must have.
5. **The dependencies have 1 direction.** In a feature, an entry point uses a service, and a service uses a repository. A service can use another service of its feature, but 2 services do not use each other. A feature does not use a type of a feature that uses it.
6. **The lower side declares the contract.** When a feature must have a value or a call of a feature above it, it declares the type or the interface. The feature above gives the implementation.
7. **A class gets each collaborator through its constructor.** The clock and the source of the threads are collaborators too. Thus a test controls them.
8. **A value does not change.** A type that only carries data is a record. A value that holds a secret, a password or a code shows no content in `toString()`. Key material and a password are the 1 exception: they stay in an array without a copy, and the code zeroes the array after use. A value in a stored type is part of the stored form: a change to the value changes the stored data.
9. **A new kind is a new implementation.** When the behaviour differs by a kind, 1 contract has 1 implementation for each kind, and 1 place selects. A new kind adds a class and changes no other implementation.
10. **An implementation does all of its contract.** No operation of an implementation refuses with "not supported". A contract that is too large for 1 implementation is 2 contracts.
11. **An interface and a pattern must have a reason.** The reason for an interface is rule 6, rule 12, 2 or more implementations, or a framework that implements it. The reason for a pattern is its trigger in the table below. Without a reason, write the simple code.
12. **The package of a feature holds only its API.** The API is the types that other features use (rule 4). A feature with 2 or more parts has 1 sub-package for each part. A part has 1 responsibility of the feature, for example the login or the session of the authentication, and the check or the upload of the invokers. Each entry point is in the sub-package of its part, thus each part has its own controllers. The API of a part for the other parts is 1 class, and the values and the exceptions of its operations. Another part uses only this API. A type that 2 or more parts use, and that no other feature uses, is in a sub-package for the types of 2 or more parts, for example `model`. The package of the feature uses no sub-package. When a type of the API must use a part, the type is an interface, and the part gives the implementation. In a feature, the dependencies between the packages have 1 direction. A feature with 1 part has no sub-package: its public types are its API.
13. **An entry point of the REST API describes its contract in the code.** The code of each endpoint gives its endpoint group, a summary and a description. It also describes each parameter, each field of a body and each status code with its error codes. The OpenAPI document also names the token and the permission rule of each endpoint. The OpenAPI document comes from the code only. The build fails when an endpoint has no endpoint group or no summary. It also fails when an endpoint group, an endpoint, a parameter, a body field or a status code has no description.

## The patterns

| Trigger in the code | Pattern |
|---|---|
| The behaviour differs by a kind that the code selects at runtime | Strategy (rule 9) |
| Each feature adds an item to a shared list | Registry: each feature declares a bean, and 1 registry collects the beans |
| An object has states, and each state permits different operations | State machine: 1 place holds the states and the permitted changes |
| An operation has more than 2 results | Result type: a sealed interface with 1 record for each result. A `switch` on it has no `default` branch, so the compiler finds a result without a case |
| A value has a format or limits | Value type: a record that examines its value in the constructor |

Examples in the design: the node types, the transport and the notification channels are strategies. The setting definitions are a registry. The execution states are a state machine. The tenant ID is a value type.
