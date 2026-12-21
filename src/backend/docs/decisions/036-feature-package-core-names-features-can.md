# 36. Each feature package of core names the features that it can use, and Spring Modulith examines these boundaries in the build

*(Extends decision 1.)*

*Why:* Decision 1 gives the feature-package boundaries to rules of the build, but no rule examined a dependency between 2 feature packages. Thus a class could use each class of another feature. Spring Modulith has these rules, and it examines the code with ArchUnit.

- **The feature package.** A feature package is a package directly under `io.opencelium.core`. A sub-package is internal to its feature.
- **The feature declaration.** The feature declaration of a feature package names each other feature that the feature can use. The build fails on a use of a feature that the feature declaration does not name. It also fails on a feature package without a feature declaration.
- **No dependency cycle.** The features do not make a dependency cycle.
- **The published type.** A feature can give a name to a sub-package or to a type of a sub-package. Another feature can use it only when its feature declaration has that name. The build can limit a name to 1 feature.
- **The library.** The annotations of Spring Modulith are in the code. Core does not have the library at runtime.
