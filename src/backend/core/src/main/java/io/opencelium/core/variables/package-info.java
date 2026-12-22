/**
 * The global variables: a value with a name that the workflows of a tenant can use.
 * <p>
 * <b>API for other features:</b> none. Each type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Shared by the parts:</b> {@code shared} holds the reader of the JSON body of a request and the rules of the fields
 * of a global variable.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = {})
package io.opencelium.core.variables;

import org.springframework.modulith.ApplicationModule;
