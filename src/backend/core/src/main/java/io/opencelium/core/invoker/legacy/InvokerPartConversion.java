package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

final class InvokerPartConversion {

	private static final String FORMAT_VERSION = "1";

	private static final String ICON = "icon";

	private static final String AUTH_TYPE = "authType";

	private static final String CATEGORY_TAGS = "category_tags";

	private static final String REQUIRED_DATA = "requiredData";

	private static final String ITEM = "item";

	private static final String OPERATIONS = "operations";

	private static final String PAGINATION = "pagination";

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	private final List<Conversion.Change> changes = new ArrayList<>();

	InvokerPartConversion(ConversionWarnings warnings, SizeLimit limit) {
		this.warnings = warnings;
		this.limit = limit;
	}

	XmlElement convert(XmlElement root) {
		String rootPath = "/" + root.name();
		OldOperations oldOperations = new OldOperations(root);
		// Before the operations: an item that names an operation makes it an authentication step.
		Iterator<XmlElement> configs = configs(root, oldOperations).iterator();
		Set<String> itemNames = itemNames(root);
		MessageConversion messages = new MessageConversion(itemNames, warnings, limit);
		RequestConversion requests = new RequestConversion(itemNames, messages, warnings, limit);
		ResponseConversion responses = new ResponseConversion(messages, warnings, limit);
		XmlElement rootPagination = root.child(PAGINATION);
		OldPagination oldPagination = rootPagination == null ? null
				: new OldPagination(rootPagination, rootPath + "/" + PAGINATION, itemNames);
		ElementBuilder invoker = new ElementBuilder(root.name(), root.line())
			.attribute(InvokerFormat.VERSION_ATTRIBUTE, FORMAT_VERSION)
			.attributesOf(root, attribute -> attribute.equals(InvokerFormat.TYPE_ATTRIBUTE) ? null : attribute)
			.text(root.text());
		for (XmlElement part : root.children()) {
			if (limit.passed()) {
				break;
			}
			switch (part.name()) {
				case ICON -> warnings.add(part, rootPath + "/" + ICON, WarningCode.ICON_REMOVED);
				case AUTH_TYPE, PAGINATION -> {
				}
				case CATEGORY_TAGS -> invoker.child(tags(part));
				case REQUIRED_DATA -> invoker.child(configs.next());
				case OPERATIONS -> {
					OperationConversion operations = new OperationConversion(part, rootPath + "/" + OPERATIONS,
							oldOperations, requests, responses, oldPagination, itemNames, warnings, limit);
					operations.convertInto(invoker);
					changes.addAll(operations.changes());
				}
				default -> invoker.child(part);
			}
		}
		return invoker.build();
	}

	List<Conversion.Change> changes() {
		return changes;
	}

	private List<XmlElement> configs(XmlElement root, OldOperations oldOperations) {
		List<XmlElement> configs = new ArrayList<>();
		for (XmlElement requiredData : root.children(REQUIRED_DATA)) {
			if (limit.passed()) {
				break;
			}
			configs.add(new ItemConversion(requiredData, limit, oldOperations).convert());
		}
		return configs;
	}

	private static Set<String> itemNames(XmlElement root) {
		Set<String> names = new HashSet<>();
		for (XmlElement requiredData : root.children(REQUIRED_DATA)) {
			for (XmlElement item : requiredData.children(ITEM)) {
				String name = item.attribute("name");
				if (name != null) {
					names.add(name);
				}
			}
		}
		// Not Set.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashSet stays fast
		// then.
		return Collections.unmodifiableSet(names);
	}

	private static XmlElement tags(XmlElement categoryTags) {
		ElementBuilder tags = new ElementBuilder("tags", categoryTags.line())
			.attributesOf(categoryTags, UnaryOperator.identity())
			.text(categoryTags.text());
		for (XmlElement part : categoryTags.children()) {
			tags.child(part.name().equals(ITEM) ? tag(part) : part);
		}
		return tags.build();
	}

	private static XmlElement tag(XmlElement item) {
		return new ElementBuilder("tag", item.line()).attributesOf(item, UnaryOperator.identity())
			.text(item.text())
			.children(item.children())
			.build();
	}

}
