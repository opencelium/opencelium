package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

final class OperationPagination {

	private static final String PAGINATION = "pagination";

	private static final String LINK = "link";

	/** The bytes of {@code <pagination/>}. */
	private static final int TAG_BYTES = 13;

	/** The bytes of the space, the {@code ="} and the {@code "} of an attribute. */
	private static final int ATTRIBUTE_MARKUP_BYTES = 4;

	private final String operationId;

	private final OldPagination source;

	private final boolean fromRoot;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	private final List<Conversion.Change> changes;

	private final PaginationPlaces places;

	/**
	 * For an old pagination before the old request: the conversion needs the request first, but the warnings must stay
	 * in the order of the file.
	 */
	private ConversionWarnings.Slot slot;

	private boolean requestSeen;

	private boolean paginationSeen;

	private boolean converted;

	OperationPagination(String operationId, XmlElement old, String oldPath, boolean page, OldPagination root,
			Set<String> itemNames, ConversionWarnings warnings, SizeLimit limit, List<Conversion.Change> changes) {
		XmlElement own = old.child(PAGINATION);
		this.operationId = operationId;
		this.fromRoot = page && own == null && root != null;
		this.source = !page ? null : own != null ? new OldPagination(own, oldPath + "/" + PAGINATION, itemNames)
				: root;
		this.warnings = warnings;
		this.limit = limit;
		this.changes = changes;
		this.places = source == null ? null
				: new PaginationPlaces(source.values(), source.hasForm() && !source.kind().equals(LINK) ? source.kind() : null,
						limit);
	}

	void request(XmlElement request, ElementBuilder operation) {
		operation.child(places == null ? request : places.rewrite(request));
		requestSeen = true;
		if (fromRoot || paginationSeen) {
			convert(operation, slot != null ? slot : warnings.slot());
		}
	}

	void pagination(XmlElement old, String oldPath, ElementBuilder operation) {
		if (source == null || old != source.element()) {
			warnings.add(old, oldPath, WarningCode.PAGINATION_REMOVED);
			return;
		}
		paginationSeen = true;
		if (requestSeen) {
			convert(operation, warnings.slot());
		}
		else {
			slot = warnings.slot();
		}
	}

	void finish(ElementBuilder operation) {
		if (source != null) {
			convert(operation, slot != null ? slot : warnings.slot());
		}
	}

	private void convert(ElementBuilder operation, ConversionWarnings.Slot slot) {
		if (converted || limit.passed()) {
			return;
		}
		converted = true;
		if (!source.hasForm()) {
			slot.add(source.element(), source::path, WarningCode.PAGINATION_REMOVED);
		}
		partWarnings(slot);
		if (source.hasForm()) {
			XmlElement pagination = pagination();
			if (limit.add(bytesOf(pagination))) {
				operation.child(pagination);
				changes.add(new Conversion.PaginationChange(operationId, source.element().line(), source.path(),
						slot.start()));
			}
		}
	}

	/**
	 * The old pagination of the root element can have very many elements, and each operation that uses it comes here.
	 * So the work depends on the room for warnings and on the places of the request, and not on the number of the
	 * elements.
	 */
	private void partWarnings(ConversionWarnings.Slot slot) {
		int room = slot.room();
		if (room == 0) {
			return;
		}
		List<XmlElement> removed = new ArrayList<>();
		int names = 0;
		for (Map.Entry<String, List<XmlElement>> group : source.requestPartGroups().entrySet()) {
			if (places.has(group.getKey())) {
				continue;
			}
			List<XmlElement> elements = group.getValue();
			removed.addAll(elements.subList(0, Math.min(room, elements.size())));
			names++;
			if (names == room) {
				break;
			}
		}
		removed.sort(Comparator.comparingInt(XmlElement::order));
		for (XmlElement part : removed) {
			slot.add(part, () -> source.path() + "/" + part.name(), WarningCode.PAGINATION_PART_REMOVED);
		}
	}

	private XmlElement pagination() {
		String kind = source.kind();
		ElementBuilder pagination = new ElementBuilder(PAGINATION, source.element().line()).attribute("kind", kind);
		PaginationPlaces.Target target = places.target();
		// Each kind but link needs a target: without one, the second pass removes the pagination.
		if (target != null && target.name() != null) {
			pagination.attribute(target.attribute(), target.name());
		}
		optional(pagination, "next", source.next());
		pagination.attribute("items", source.items());
		optional(pagination, "total", source.total());
		optional(pagination, "more", source.more());
		return pagination.build();
	}

	private static void optional(ElementBuilder pagination, String attribute, String value) {
		if (value != null) {
			pagination.attribute(attribute, value);
		}
	}

	private static long bytesOf(XmlElement pagination) {
		long bytes = TAG_BYTES;
		for (int i = 0; i < pagination.attributeCount(); i++) {
			bytes += ATTRIBUTE_MARKUP_BYTES + pagination.attributeName(i).length()
					+ SizeLimit.bytesOf(pagination.attributeValue(i));
		}
		return bytes;
	}

}
