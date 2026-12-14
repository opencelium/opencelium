package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The conversion of the old element {@code operations}, with its operations in the order of the file.
 * <ul>
 * <li>An operation gets its ID from {@link OldOperations}, and it keeps its name. Its attributes {@code type},
 * {@code method} and {@code protocol} go away, and another attribute and another child element, for example the
 * description, stay as they are. {@link RequestConversion} converts its {@code request}, and
 * {@link ResponseConversion} converts its {@code response} into {@code responses}.</li>
 * <li>An operation that an item names becomes an authentication step, in the element {@code authentication}, with the
 * line of its first step. Another operation stays in {@code operations}.</li>
 * <li>The first operation with {@code type="test"} is the test operation, and each other one gives the warning
 * {@link WarningCode#EXTRA_TEST_OPERATION}. When the first one is an authentication step, the converted invoker has no
 * test operation yet: {@link #changes()} tells it, and the second pass chooses another operation, because it needs the
 * rules of the check.</li>
 * <li>{@link OperationPagination} converts the old {@code pagination} of an operation, or removes it. The old
 * {@code pagination} of the root element goes into each operation with {@code type="page"} that has none of its own.
 * Each pagination that the conversion keeps is a change for the second pass, which removes it when it breaks a rule of
 * the check.</li>
 * </ul>
 * The converted elements go into the invoker in the order of the old file, so the warnings go in that order too. A
 * conversion makes 1 object: it holds the changes that the second pass still has to decide, in the order of the file.
 */
final class OperationConversion {

	private static final String OPERATIONS = "operations";

	private static final String OPERATION = "operation";

	private static final String AUTHENTICATION = "authentication";

	private static final String TEST = "test";

	private static final String PAGE = "page";

	private static final String ID = "id";

	private static final String REQUEST = "request";

	private static final String RESPONSE = "response";

	private static final String PAGINATION = "pagination";

	private final XmlElement operations;

	private final String operationsPath;

	private final OldOperations oldOperations;

	private final RequestConversion requests;

	private final ResponseConversion responses;

	private final OldPagination rootPagination;

	private final Set<String> itemNames;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	private final List<Conversion.Change> changes = new ArrayList<>();

	/**
	 * @param operations     the old element {@code operations}
	 * @param operationsPath the element path of the old element, in the XPath form
	 * @param oldOperations  the IDs of the operations of the old file, and the operations that items name
	 * @param requests       the conversion of the requests
	 * @param responses      the conversion of the responses
	 * @param rootPagination the old {@code pagination} of the root element; {@code null} when the old file has none
	 * @param itemNames      the names of the items of the old file; a set that nobody changes
	 * @param warnings       the collector of the warnings of the file
	 * @param limit          the count of the bytes that the conversion adds to the XML form
	 */
	OperationConversion(XmlElement operations, String operationsPath, OldOperations oldOperations,
			RequestConversion requests, ResponseConversion responses, OldPagination rootPagination,
			Set<String> itemNames, ConversionWarnings warnings, SizeLimit limit) {
		this.operations = operations;
		this.operationsPath = operationsPath;
		this.oldOperations = oldOperations;
		this.requests = requests;
		this.responses = responses;
		this.rootPagination = rootPagination;
		this.itemNames = itemNames;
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
					changes.add(new Conversion.TestOperationChange(part.line(), oldPath, warnings.count()));
				}
				else {
					converted.attribute(TEST, id);
				}
				testFound = true;
			}
			boolean page = !step && PAGE.equals(part.attribute(InvokerFormat.TYPE_ATTRIBUTE));
			XmlElement operation = operation(part, id, oldPath, page);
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
	 * @return what the second pass still has to decide, in the order of the file: the old test operation that became an
	 *         authentication step, and each pagination that the conversion kept; empty when there is none
	 */
	List<Conversion.Change> changes() {
		return changes;
	}

	private XmlElement operation(XmlElement old, String id, String oldPath, boolean page) {
		ElementBuilder operation = new ElementBuilder(OPERATION, old.line()).attribute(ID, id)
			.attributesOf(old, OperationConversion::convertedAttribute)
			.text(old.text());
		OperationPagination pagination = new OperationPagination(id, old, oldPath, page, rootPagination, itemNames,
				warnings, limit, changes);
		for (XmlElement part : old.children()) {
			if (limit.passed()) {
				break;
			}
			switch (part.name()) {
				case REQUEST -> pagination.request(requests.convert(part, oldPath + "/" + REQUEST), operation);
				case RESPONSE -> operation.child(responses.convert(part, oldPath + "/" + RESPONSE));
				case PAGINATION -> pagination.pagination(part, oldPath + "/" + PAGINATION, operation);
				default -> operation.child(part);
			}
		}
		pagination.finish(operation);
		return operation.build();
	}

	/** @return the name of an attribute of an old operation in the converted one; {@code null} drops the attribute */
	private static String convertedAttribute(String attribute) {
		return switch (attribute) {
			case InvokerFormat.TYPE_ATTRIBUTE, "method", "protocol" -> null;
			default -> attribute;
		};
	}

}
