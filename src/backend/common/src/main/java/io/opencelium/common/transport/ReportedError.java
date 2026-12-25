package io.opencelium.common.transport;

/**
 * 1 reason of a failed run, as the engine reports it. It holds no value of the workflow and no value of the run.
 *
 * @param alias    the alias of the node with the error
 * @param path     the JSON Pointer (RFC 6901) of the part with the error in the body of the workflow, for example
 *                 {@code /draft/nodes/createCI_1/request/header/X-Team}. An error of the full node has the path of the node,
 *                 for example {@code /draft/nodes/loop_1}.
 * @param code     the code of the error, for example {@code incorrect-value}; it does not change
 * @param position only for an error of an expression itself, for example an unknown function: the index of the incorrect
 *                 character or of the start of the incorrect part in the text of the expression, from 0. {@code null} for
 *                 each other error, also for the error of a reference in an expression.
 * @param message  the cause and the repair, for the OpenCelium user
 */
public record ReportedError(String alias, String path, String code, Integer position, String message) {

}
