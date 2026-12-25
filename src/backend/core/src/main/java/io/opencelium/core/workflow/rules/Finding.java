package io.opencelium.core.workflow.rules;

/**
 * 1 error or 1 warning of a workflow. It names the place and the rule, and it holds no value of the workflow.
 *
 * @param alias    the alias of the node with the incorrect part, or of the node that the entry with the part in the order
 *                 names, as the body gives it; {@code null} for each other part, for example the workflow name, and for
 *                 an entry that names no node of the workflow
 * @param path     the JSON Pointer (RFC 6901) of the incorrect part in the body, for example
 *                 {@code /draft/nodes/createCI_1/connector}; for a missing field, the pointer that the field would have
 * @param code     the rule that the part breaks
 * @param message  the text for the OpenCelium user: the fixed message of the code, or for a setting above an admin limit
 *                 the fixed message with the setting key and the limit
 * @param position the index of the incorrect character, or of the start of the incorrect placeholder, in the expression
 *                 at the part, from 0, as the reader of an expression counts it; {@code null} for a finding that names no
 *                 place in a text
 * @param line     the number of the line with the syntax error in the code of a script at the part, from 1; {@code null}
 *                 when the script engine gives none, and for a finding of another kind
 */
public record Finding(String alias, String path, CheckCode code, String message, Integer position, Integer line) {

}
