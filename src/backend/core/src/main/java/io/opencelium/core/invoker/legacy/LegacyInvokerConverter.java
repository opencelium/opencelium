package io.opencelium.core.invoker.legacy;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.invoker.rules.InvokerRules;

/**
 * The converter of an old invoker file of OpenCelium 5: a file whose root element {@code invoker} has no attribute
 * {@code formatVersion}. It makes the element tree of an invoker of format version 1 from the element tree of the old
 * file, in memory, and gives the conversion warnings. It keeps no text of the file and no state between 2 conversions,
 * so 1 converter serves all callers.
 * <p>
 * A part that no rule names keeps its name, its attributes, its text and its child elements. Each converted element has
 * the line of its old part, and the converted tree has the numbers of the start tags in the order of the converted
 * invoker, so a path writer finds each element by them.
 */
public final class LegacyInvokerConverter {

	private static final String ROOT_ELEMENT = "invoker";

	/**
	 * @param root the root element of a file that is safe and well-formed XML
	 * @return {@code true} when the file is an old invoker file: the root element is {@code invoker}, and it has no
	 *         attribute {@code formatVersion}
	 */
	public boolean isOldFile(XmlElement root) {
		return root.name().equals(ROOT_ELEMENT) && root.attribute(InvokerFormat.VERSION_ATTRIBUTE) == null;
	}

	/**
	 * The conversion with a limit of the size of the XML form of the converted invoker. The converter counts the bytes
	 * that it adds to the XML form, and it counts these parts, in UTF-8:
	 * <ul>
	 * <li>for each pair <code>{a:b}</code> of the file: the name of the computed item, its text <code>{a}:{b}</code>, and
	 * the placeholder <code>{name}</code> that replaces the pair in the old item;</li>
	 * <li>for each step reference in a text with more text: the name of the step item, its text, which is the step
	 * reference, and the placeholder <code>{name}</code> that replaces the reference in the old item;</li>
	 * <li>for each parameter of a URL: its name, its default value, and the markup of its element, which is at least
	 * <code>&lt;param name="" in="path"/&gt;</code>, 26 bytes, for a path parameter without a default value, 27 bytes
	 * for a query parameter without one, and 34 bytes for a query parameter with one;</li>
	 * <li>for each indexed field that the text of an old array gives: its default value, its index, and the markup of its
	 * element, which is at least <code>&lt;field index="" type="string"/&gt;</code>, 31 bytes, for an indexed field
	 * without a default value, and 38 bytes for one with it;</li>
	 * <li>for each element {@code items} that the converter adds to an array: at least <code>&lt;items/&gt;</code>, 8
	 * bytes, and <code>&lt;items type="object"&gt;&lt;/items&gt;</code>, 29 bytes, when the old array has child fields;
	 * the child fields themselves are parts of the old file and are not counted;</li>
	 * <li>for each error condition that the converter adds to a response: its path, and the markup of its element, which
	 * is at least <code>&lt;errorIf path="" exists="true"/&gt;</code>, 32 bytes;</li>
	 * <li>for each place in a request that gets the default value of an element of an old pagination: the bytes of that
	 * text, which the same pagination of the root element gives again to the places of each operation that uses it;</li>
	 * <li>for each element {@code pagination} that the converter gives to an operation, also each one that the old
	 * pagination of the root element gives to another operation: its markup, which is at least
	 * <code>&lt;pagination/&gt;</code>, 13 bytes, and each attribute with its name, its value and 4 bytes of markup.</li>
	 * </ul>
	 * The XML form holds each of these parts, so it is at least as large as the count, with 2 exceptions:
	 * <ul>
	 * <li>A pagination that the second pass removes later: the first pass counts it, because only the rules of the
	 * check decide it.</li>
	 * <li>The default value of a query parameter that an old pagination replaces: the count of the parameter of the URL
	 * holds the old text <code>@\{x}</code>, and the count of the place holds the new value, but the XML form holds the
	 * new value only.</li>
	 * </ul>
	 * When the count passes the limit, the converter stops, and the conversion is too large: it has no
	 * converted invoker and no warning, because the warnings before the stop would depend on the order of the file. The
	 * count passes the limit only when it is larger than the limit.
	 * <p>
	 * The conversion has the changes that {@link #secondPass} still has to decide: a pagination that the converter kept,
	 * and an old test operation that became an authentication step.
	 *
	 * @param root        the root element of an old invoker file that is safe and well-formed XML
	 * @param maxXmlBytes the largest size of the XML form of the converted invoker in bytes
	 * @return the element tree of the converted invoker and the conversion warnings, or a conversion that is too large
	 */
	public Conversion convert(XmlElement root, long maxXmlBytes) {
		ConversionWarnings warnings = new ConversionWarnings();
		SizeLimit limit = new SizeLimit(maxXmlBytes);
		InvokerPartConversion conversion = new InvokerPartConversion(warnings, limit);
		XmlElement converted = conversion.convert(root);
		return limit.passed() ? Conversion.stoppedAtLimit()
				: Conversion.of(DocumentOrder.of(converted), warnings.all(), conversion.changes());
	}

	/**
	 * The second pass of the conversion, for the rules that need the check:
	 * <ul>
	 * <li>A pagination that breaks a rule of the pagination goes away, with the warning {@code pagination-removed} at
	 * its old {@code pagination}.</li>
	 * <li>When the old test operation became an authentication step, the first operation that a connector test can
	 * execute becomes the test operation, with the warning {@code test-operation-changed} at the old test operation, and
	 * without such an operation the invoker has no test operation, with the warning {@code test-operation-removed}.</li>
	 * </ul>
	 * The rules part decides both, so the answer is the rule of the check. Each warning goes to its place in the order of
	 * the file. The caller examines the converted invoker of the result again, because it can differ from the invoker of
	 * the conversion.
	 *
	 * @param conversion a conversion that made a converted invoker
	 * @param model      the invoker model of that converted invoker, with its origins; the tree has a correct structure
	 * @param rules      the rules of the check
	 * @return the conversion itself when the old file needs no second pass, else the conversion with the warnings and
	 *         with the converted invoker that the decisions change
	 */
	public Conversion secondPass(Conversion conversion, LocatedInvoker model, InvokerRules rules) {
		return SecondPass.apply(conversion, model, rules);
	}

}
