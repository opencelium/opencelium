package io.opencelium.core.invoker.items;

import org.springframework.modulith.NamedInterface;

/**
 * {@code defaultValue} is also {@code null} for a public item that has one, when the reader can have no access level on
 * the invoker.
 */
@NamedInterface(name = "connectors", propagate = false)
public record InvokerItem(String name, ItemAccess access, boolean required, String defaultValue) {

}
