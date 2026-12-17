package io.opencelium.execution.request;

import java.util.Map;

/**
 * The values of the step items of 1 request, by item name: the text that the step reference of each step item found in
 * the response of its authentication step. A value can be a credential, for example a token, so the text of the value
 * type shows no value.
 *
 * @param values the value of each step item, by item name
 */
public record StepItemValues(Map<String, String> values) {

}
