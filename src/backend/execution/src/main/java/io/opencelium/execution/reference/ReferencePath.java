package io.opencelium.execution.reference;

import java.util.List;

/**
 * The path of a reference: a JSONPath of the path dialect of an invoker, in which a bracket can also hold the number of
 * the current round of a LOOP, for example <code>$.result[{#loop_1.index}].id</code>.
 *
 * @param text       the path from its {@code $}, as the reference gives it, without the {@code ?} at the end of the
 *                   reference
 * @param indexLoops the alias of the LOOP of each index in a bracket, in the order of the text
 */
public record ReferencePath(String text, List<String> indexLoops) {

}
