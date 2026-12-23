package io.opencelium.core.invoker.items;

import org.springframework.modulith.NamedInterface;

/**
 * 1 item of the config of an invoker, as a connector sees it.
 *
 * @param name         the item name
 * @param access       the access of the item
 * @param required     {@code true} when a connector needs a value for the item; {@code false} for a private item
 * @param defaultValue the default value of a public item without its escapes; {@code null} for a public item without a
 *                     default value, for a protected and a private item, and for each item that the read of a connector
 *                     or the check of a workflow gets, because these 2 need no default value
 */
@NamedInterface(name = "connectors", propagate = false)
public record InvokerItem(String name, ItemAccess access, boolean required, String defaultValue) {

}
