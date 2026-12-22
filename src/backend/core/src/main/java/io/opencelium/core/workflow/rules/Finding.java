package io.opencelium.core.workflow.rules;

/**
 * 1 error or 1 warning of a workflow. It names the place and the rule, and it holds no value of the workflow.
 *
 * @param alias the alias of the node with the incorrect part, as the body gives it; {@code null} for a part outside
 *              the nodes, for example the workflow name
 * @param path  the JSON Pointer (RFC 6901) of the incorrect part in the body, for example
 *              {@code /draft/nodes/createCI_1/connector}; for a missing field, the pointer that the field would have
 * @param code  the rule that the part breaks
 */
public record Finding(String alias, String path, CheckCode code) {

}
