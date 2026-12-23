/**
 * The move of the resources of 1 OpenCelium user to a new owner, for each feature whose resource names are unique for
 * their owner. The feature of the resources implements the contract {@code MovableResources} on its own collection,
 * and makes an {@code OwnerMove} with it and with its rule for a numbered name. This package knows no resource.
 * <p>
 * A sub-package is private to its feature. This one is open under the name {@code share::move}, because each such
 * feature must move its resources with the same steps; a feature that names it in its own annotation can use it.
 */
@NamedInterface("move")
package io.opencelium.core.share.move;

import org.springframework.modulith.NamedInterface;
