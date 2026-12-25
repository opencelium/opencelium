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

/**
 * The conversion of the root element of an old invoker file: the invoker parts. The root element gets the attribute
 * {@code formatVersion} and loses the attribute {@code type}. {@code category_tags} becomes {@code tags}, with a
 * {@code tag} for each of its {@code item} children. {@code requiredData} becomes {@code config}, and
 * {@link ItemConversion} converts its items. {@code operations} becomes {@code operations} and, for the operations that
 * items name, {@code authentication}: {@link OperationConversion} converts them. {@code icon} goes away with a warning,
 * and {@code authType} goes away without one. The old {@code pagination} of the root element goes away without a
 * warning: its first one goes into each operation with {@code type="page"} that has no pagination of its own. Each
 * other child of the root element, for example the name, the description and the hint, stays as it is.
 * <p>
 * The items convert before the operations, because an item that names an operation makes it an authentication step. The
 * converted elements go into the invoker in the order of the old file, so the warnings go in that order too. The
 * conversion stops at the first child element after the count of the size limit passed the limit. A conversion makes 1
 * object: it holds the warnings and the count of its file.
 */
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

	/**
	 * @param warnings the collector of the warnings of the file
	 * @param limit    the count of the bytes that the conversion adds to the XML form; the conversion stops when it passes
	 *                 the limit
	 */
	InvokerPartConversion(ConversionWarnings warnings, SizeLimit limit) {
		this.warnings = warnings;
		this.limit = limit;
	}

	/**
	 * @param root the root element of an old invoker file
	 * @return the root element of the converted invoker; an incomplete tree when the count of the size limit passed the
	 *         limit, which the caller does not use
	 */
	XmlElement convert(XmlElement root) {
		String rootPath = "/" + root.name();
		OldOperations oldOperations = new OldOperations(root);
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

	/**
	 * @return what the second pass of the conversion still has to decide, in the order of the file: the old test
	 *         operation that became an authentication step, and each pagination that the conversion kept; empty when
	 *         there is none
	 */
	List<Conversion.Change> changes() {
		return changes;
	}

	/** @return the converted {@code config} of each {@code requiredData}, in the order of the file */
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

	/** @return the names of the items of the old file, in a set that nobody changes: what a placeholder can name */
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
		// Not Set.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashSet stays fast then.
		return Collections.unmodifiableSet(names);
	}

	/** The element {@code tags} with a {@code tag} for each {@code item}; another child element stays as it is. */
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
