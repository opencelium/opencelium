package io.opencelium.core.connector.values;

import java.util.List;
import java.util.Map;

/**
 * The values of a connector as its read shows them, against the current items of its invoker.
 *
 * @param values  each stored value of a public or a protected item, by item name, with {@code ****} for a value in the
 *                secret storage and for each value of a protected item
 * @param missing the name of each required item without a value; empty when each required item has a value
 */
public record ShownValues(Map<String, String> values, List<String> missing) {

}
