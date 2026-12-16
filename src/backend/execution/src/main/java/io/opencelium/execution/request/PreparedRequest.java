package io.opencelium.execution.request;

import java.net.URI;
import java.util.Map;

/**
 * A request with each value of the connector, ready to send.
 *
 * @param method  the HTTP method
 * @param uri     the URL with the path parameters and the query parameters
 * @param headers each header of the request, by header name
 * @param body    the body; {@code null} for a request without a body
 */
public record PreparedRequest(String method, URI uri, Map<String, String> headers, String body) {

}
