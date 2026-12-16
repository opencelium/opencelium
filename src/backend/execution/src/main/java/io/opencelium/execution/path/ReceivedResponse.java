package io.opencelium.execution.path;

import java.util.List;
import java.util.Map;

/**
 * The response that a request client received, as a path of the invoker format reads it. The header names are as the
 * server sent them, and the body is text: the client decodes it with the charset of the header {@code Content-Type},
 * else with UTF-8, and a response without a body has an empty text. A header and the body can hold a credential, so
 * the text of the record shows only the status code.
 *
 * @param statusCode the status code of the response
 * @param headers    each header of the response by its name as the server sent it, with each of its values
 * @param body       the body as text; empty for a response without a body
 */
public record ReceivedResponse(int statusCode, Map<String, List<String>> headers, String body) {

}
