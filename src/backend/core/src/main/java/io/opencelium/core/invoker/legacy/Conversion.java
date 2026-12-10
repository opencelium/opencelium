package io.opencelium.core.invoker.legacy;

import java.util.List;

import io.opencelium.core.invoker.InvokerWarning;
import io.opencelium.core.invoker.XmlElement;

/**
 * The result of the conversion of an old invoker file: the element tree of the converted invoker and the conversion
 * warnings.
 *
 * @param invoker  the root element of the converted invoker, an invoker of format version 1; each element has the line
 *                 number of its old part
 * @param warnings the conversion warnings, each with the line number and the element path of its old part
 */
public record Conversion(XmlElement invoker, List<InvokerWarning> warnings) {

}
