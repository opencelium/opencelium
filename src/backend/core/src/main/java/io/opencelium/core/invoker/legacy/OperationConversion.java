package io.opencelium.core.invoker.legacy;

import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.WarningCode;
import io.opencelium.core.invoker.XmlElement;

/**
 * The conversion of the old element {@code operations}, with its operations in the order of the file.
 * <ul>
 * <li>An operation gets its ID from {@link OldOperations}, and it keeps its name. Its attributes {@code type},
 * {@code method} and {@code protocol} go away, and another attribute and another child element, for example the
 * description, stay as they are. {@link RequestConversion} converts its {@code request}, and the element
 * {@code response} becomes {@code responses} with 1 {@code response} for each of its {@code success} and {@code fail},
 * which keeps the attributes (the status among them), the text and the child elements of the old element.</li>
 * <li>An operation that an item names becomes an authentication step, in the element {@code authentication}, with the
 * line of its first step. Another operation stays in {@code operations}.</li>
 * <li>The first operation with {@code type="test"} is the test operation, and each other one gives the warning
 * {@link WarningCode#EXTRA_TEST_OPERATION}. When the first one is an authentication step, the converted invoker has no
 * test operation yet: {@link #testOperationChange()} tells it, and the second pass chooses another operation, because
 * it needs the rules of the check.</li>
 * </ul>
 * The converted elements go into the invoker in the order of the old file, so the warnings go in that order too. A
 * conversion makes 1 object: it holds the first old test operation that became an authentication step.
 */
final class OperationConversion {

	private static final String OPERATIONS = "operations";

	private static final String OPERATION = "operation";

	private static final String AUTHENTICATION = "authentication";

	private static final String TEST = "test";

	private static final String ID = "id";

	private static final String REQUEST = "request";

	private static final String RESPONSE = "response";

	private static final String RESPONSES = "responses";

	private static final String SUCCESS = "success";

	private static final String FAIL = "fail";

	private final XmlElement operations;

	private final String operationsPath;

	private final OldOperations oldOperations;

	private final RequestConversion requests;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	private Conversion.TestOperationChange testOperationChange;

	/**
	 * @param operations     the old element {@code operations}
	 * @param operationsPath the element path of the old element, in the XPath form
	 * @param oldOperations  the IDs of the operations of the old file, and the operations that items name
	 * @param requests       the conversion of the requests
	 * @param warnings       the collector of the warnings of the file
	 * @param limit          the count of the bytes that the conversion adds to the XML form
	 */
	OperationConversion(XmlElement operations, String operationsPath, OldOperations oldOperations,
			RequestConversion requests, ConversionWarnings warnings, SizeLimit limit) {
		this.operations = operations;
		this.operationsPath = operationsPath;
		this.oldOperations = oldOperations;
		this.requests = requests;
		this.warnings = warnings;
		this.limit = limit;
	}

	/**
	 * Gives the invoker the element {@code authentication}, when an operation is a step, and the element
	 * {@code operations}. The elements are incomplete when the count passed the size limit.
	 */
	void convertInto(ElementBuilder invoker) {
		ElementBuilder converted = new ElementBuilder(OPERATIONS, operations.line())
			.attributesOf(operations, UnaryOperator.identity())
			.text(operations.text());
		ElementBuilder steps = null;
		boolean testFound = false;
		int position = 0;
		for (XmlElement part : operations.children()) {
			if (limit.passed()) {
				break;
			}
			if (!part.name().equals(OPERATION)) {
				converted.child(part);
				continue;
			}
			position++;
			String oldPath = OldPath.child(operationsPath, OPERATION, position);
			String id = oldOperations.idOf(part);
			boolean step = oldOperations.isStep(id);
			if (TEST.equals(part.attribute(InvokerFormat.TYPE_ATTRIBUTE))) {
				if (testFound) {
					warnings.add(part, oldPath, WarningCode.EXTRA_TEST_OPERATION);
				}
				else if (step) {
					testOperationChange = new Conversion.TestOperationChange(part.line(), oldPath, warnings.count());
				}
				else {
					converted.attribute(TEST, id);
				}
				testFound = true;
			}
			XmlElement operation = operation(part, id, oldPath);
			if (step) {
				steps = steps == null ? new ElementBuilder(AUTHENTICATION, part.line()) : steps;
				steps.child(operation);
			}
			else {
				converted.child(operation);
			}
		}
		if (steps != null) {
			invoker.child(steps.build());
		}
		invoker.child(converted.build());
	}

	/**
	 * @return the old test operation that became an authentication step; {@code null} when the first old test operation
	 *         is not a step, or when the file has no test operation
	 */
	Conversion.TestOperationChange testOperationChange() {
		return testOperationChange;
	}

	private XmlElement operation(XmlElement old, String id, String oldPath) {
		ElementBuilder operation = new ElementBuilder(OPERATION, old.line()).attribute(ID, id)
			.attributesOf(old, OperationConversion::convertedAttribute)
			.text(old.text());
		for (XmlElement part : old.children()) {
			if (limit.passed()) {
				break;
			}
			switch (part.name()) {
				case REQUEST -> operation.child(requests.convert(part, oldPath + "/" + REQUEST));
				case RESPONSE -> operation.child(responses(part));
				default -> operation.child(part);
			}
		}
		return operation.build();
	}

	/** @return the name of an attribute of an old operation in the converted one; {@code null} drops the attribute */
	private static String convertedAttribute(String attribute) {
		return switch (attribute) {
			case InvokerFormat.TYPE_ATTRIBUTE, "method", "protocol" -> null;
			default -> attribute;
		};
	}

	private static XmlElement responses(XmlElement old) {
		ElementBuilder responses = new ElementBuilder(RESPONSES, old.line())
			.attributesOf(old, UnaryOperator.identity())
			.text(old.text());
		for (XmlElement part : old.children()) {
			responses.child(part.name().equals(SUCCESS) || part.name().equals(FAIL) ? response(part) : part);
		}
		return responses.build();
	}

	/**
	 * @return a response with the attributes, the text and the child elements of the old {@code success} or
	 *         {@code fail}: the attribute {@code status} is the status of the response, and each part that no rule names
	 *         stays as it is, so that the check names it
	 */
	private static XmlElement response(XmlElement old) {
		return new ElementBuilder(RESPONSE, old.line()).attributesOf(old, UnaryOperator.identity())
			.text(old.text())
			.children(old.children())
			.build();
	}

}
