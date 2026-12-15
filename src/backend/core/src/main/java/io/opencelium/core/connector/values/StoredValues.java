package io.opencelium.core.connector.values;

import java.util.Map;
import java.util.Set;

/**
 * The values of a connector as core keeps them, without a secret ID.
 *
 * @param texts       the stored text of each value, by item name
 * @param secretItems the name of each item whose value is in the secret storage
 */
public record StoredValues(Map<String, String> texts, Set<String> secretItems) {

}
