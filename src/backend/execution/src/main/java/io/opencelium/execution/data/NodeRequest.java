package io.opencelium.execution.data;

/**
 * The request that a node sent, as the engine gives it to the run at the end of the node: the 4 parts of the field
 * {@code request} of the node.
 *
 * @param path   the path parameters
 * @param query  the query parameters
 * @param header the headers as the request sends them: each value is a text, and a header that the request does not send
 *               is not in the object. The names are as the node has them, and a reader finds each name in upper case and
 *               in lower case.
 * @param body   the body
 */
public record NodeRequest(RequestPart path, RequestPart query, RequestPart header, RequestPart body) {

}
