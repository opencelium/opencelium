package io.opencelium.core.invoker.model;

/**
 * 1 warning of an invoker file: a change that core made to the file, with the place of the changed part. The warning
 * code gives the fixed message, so a warning holds no text of the file.
 *
 * @param line the line number of the changed part in the file, from 1; {@code null} for a warning about the whole file
 * @param path the element path of the changed part in the XPath form, for example {@code /invoker/icon};
 *             {@code null} for a warning about the whole file
 * @param code the warning code
 */
public record InvokerWarning(Integer line, String path, WarningCode code) {

}
