package io.opencelium.execution.node;

/**
 * 1 incorrect field of a node.
 *
 * @param alias   the alias of the node
 * @param path    the JSON Pointer of the field in the workflow, for example
 *                {@code /draft/nodes/createCI_1/request/header/X-Team}
 * @param code    the kind of the error
 * @param message the cause and the repair, for the OpenCelium user; it shows no value of the node
 */
public record NodeError(String alias, String path, NodeErrorCode code, String message) {

}
