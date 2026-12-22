/**
 * The stored form of a JSON value in a tenant document.
 * <p>
 * A sub-package is private to its feature. This one is open under the name {@code tenant::json}, because each feature
 * that keeps a JSON value of an OpenCelium user in a tenant document must use the same stored form; a feature that
 * names it in its own annotation can use it.
 */
@NamedInterface("json")
package io.opencelium.core.tenant.json;

import org.springframework.modulith.NamedInterface;
