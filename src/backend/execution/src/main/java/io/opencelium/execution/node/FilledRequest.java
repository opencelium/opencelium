package io.opencelium.execution.node;

import java.util.Map;

/**
 * The field {@code request} of a node in 1 execution, which later nodes can read. Each reference and each expression in it
 * has its value. A placeholder outside an expression is still its text, for example <code>{token}</code>, because its
 * value can be a credential.
 *
 * @param parts each part that the node has, by its name in the node: {@code path}, {@code query}, {@code header} and
 *              {@code body}. The path and the query are objects with 1 JSON value for each name. The header part is an
 *              object with each header of the node that the request sends, and each value in it is a text. The body is a
 *              JSON value, which can be {@code null}.
 */
public record FilledRequest(Map<String, ?> parts) {

}
