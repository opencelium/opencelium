/**
 * The MongoDB connection of core: the client, its factory, the resolver of the connection, and the start-up ping.
 * <p>
 * A sub-package is private to its feature. This one is open under the name {@code config::mongo}, because each feature
 * with stored data must have the connection; a feature that names it in its own annotation can use it.
 */
@NamedInterface("mongo")
package io.opencelium.core.config.mongo;

import org.springframework.modulith.NamedInterface;
