package io.opencelium.core.connector.store;

import java.util.Map;

/**
 * The body of the make of a connector, each field as the JSON form gives it: a {@link String} for a JSON text, a
 * {@link Number} for a JSON number, a {@link Boolean}, {@code null}, a {@link Map} for a JSON object and a
 * {@link java.util.List} for a JSON array. Nothing in it is examined yet: the body can break each rule of the body
 * table. Its text shows no value, because a value can be a protected value.
 *
 * @param fields each field of the body, by field name
 */
record MakeBody(Map<String, ?> fields) {

}
