package io.opencelium.execution.node;

import java.util.List;

/**
 * A node with 1 or more errors. The engine sends no request for it.
 *
 * @param errors 1 error for each incorrect field, 100 or less, in the order {@code method}, {@code url},
 *               {@code contentType}, {@code path}, {@code query}, {@code header} and {@code body}
 */
public record IncorrectNode(List<NodeError> errors) implements NodePreparationResult, NodeResult {

}
