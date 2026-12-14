package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The conversion of the old {@code pagination} of 1 old operation. Only an operation with {@code type="page"} that is
 * no authentication step gets a pagination: its own old {@code pagination}, which is the first child element
 * {@code pagination} of the operation, and else the old {@code pagination} of the root element. Each other old
 * {@code pagination} of the operation, and the old {@code pagination} of an operation without {@code type="page"} and of
 * an authentication step, goes away with the warning {@code pagination-removed}. A step has no pagination in the invoker
 * format, and an operation has 1 at most.
 * <p>
 * The pagination of the invoker format needs the converted request, because its target is the place of the placeholder
 * of its paging kind in that request. So the conversion follows the children of the old operation: it gives the
 * converted request its default values ({@link PaginationPlaces}) at the request, and it converts the pagination when it
 * has both, at the later of the old {@code pagination} and the old {@code request}. The pagination of the root element
 * has no place in the operation, so it comes right after the request. The warnings of a pagination are 1 group at
 * the place of the old {@code pagination} in the order of the file. When the old {@code pagination} stands before the
 * old {@code request}, the conversion takes that place when it meets the pagination, and it adds the warnings when it
 * has the request, so the warnings of the request come after them. The warnings of the pagination of the root element
 * come after the warnings of the request. The warnings are:
 * <ul>
 * <li>An old pagination that has no form, which {@link OldPagination#hasForm()} says, gives the warning
 * {@code pagination-removed} at the old {@code pagination}, and no pagination.</li>
 * <li>Each element that is a part of the request and has no place in the request gives the warning
 * {@code pagination-part-removed} at the old element, and its text goes nowhere.</li>
 * <li>Else the element {@code pagination} has the paging kind, the target of the first place of the placeholder of that
 * kind, the paths of the old {@code ref} attributes, and no attribute {@code action}. A paging kind {@code link} has no
 * target. A pagination without a place for its paging kind has no target, which the rules of the check refuse, so the
 * second pass removes it with its warning.</li>
 * </ul>
 * The warning of the old {@code pagination} of the root element has the line and the element path of that element, also
 * when it is the warning of the operation that uses it, so the root element gives its warning once for each operation.
 * The converted pagination counts against the size limit of the conversion with the bytes of its attributes, which each
 * operation that uses the pagination of the root element adds again.
 * <p>
 * A conversion makes 1 object for 1 old operation: it holds the places of its request.
 */
final class OperationPagination {

	private static final String PAGINATION = "pagination";

	private static final String LINK = "link";

	/** The bytes of {@code <pagination} and {@code />}, the start and the end of an element without a content. */
	private static final int TAG_BYTES = 13;

	/** The bytes of the space, the {@code ="} and the {@code "} of an attribute, without its name and its value. */
	private static final int ATTRIBUTE_MARKUP_BYTES = 4;

	private final String operationId;

	private final OldPagination source;

	private final boolean fromRoot;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	private final List<Conversion.Change> changes;

	private final PaginationPlaces places;

	/** The place of the warnings of an old {@code pagination} that stands before the old {@code request}. */
	private ConversionWarnings.Slot slot;

	private boolean requestSeen;

	private boolean paginationSeen;

	private boolean converted;

	/**
	 * @param operationId the ID of the converted operation
	 * @param old         the old operation
	 * @param oldPath     the element path of the old operation
	 * @param page        {@code true} when the old operation has {@code type="page"} and is no authentication step
	 * @param root        the old {@code pagination} of the root element; {@code null} when the old file has none
	 * @param itemNames   the names of the items of the old file; a set that nobody changes
	 * @param warnings    the collector of the warnings of the file
	 * @param limit       the count of the bytes that the conversion adds to the XML form
	 * @param changes     the list that gets the pagination that the second pass still has to examine
	 */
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

	/**
	 * Gives the operation the converted request, with the default values of the old pagination, and the pagination when
	 * it comes after the request.
	 *
	 * @param request   the converted request
	 * @param operation the builder of the converted operation
	 */
	void request(XmlElement request, ElementBuilder operation) {
		operation.child(places == null ? request : places.rewrite(request));
		requestSeen = true;
		if (fromRoot || paginationSeen) {
			convert(operation, slot != null ? slot : warnings.slot());
		}
	}

	/**
	 * Handles an old {@code pagination} child of the operation: it converts the one that applies, as soon as the request
	 * is converted, and it removes each other, with a warning.
	 *
	 * @param old     the old element {@code pagination}
	 * @param oldPath the element path of that element
	 */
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

	/** Converts the pagination for an old operation that has no old {@code request}. */
	void finish(ElementBuilder operation) {
		if (source != null) {
			convert(operation, slot != null ? slot : warnings.slot());
		}
	}

	/** @param slot the place of the warnings of the pagination in the order of the file */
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
	 * Gives the slot the warning {@code pagination-part-removed} for each element of the request parts that has no place
	 * in the request, in the order of the file, as far as the slot has room. The old pagination of the root element can
	 * have very many elements, also of 1 name, and each operation that uses it asks this, so the work for 1 operation
	 * must not grow with the number of the elements:
	 * <ul>
	 * <li>A name is decided once, for all its elements, and a name with a place costs 1 lookup. A name with a place has a
	 * place in the request of the operation, so the lookups are at most the places of that request.</li>
	 * <li>A name without a place gives a warning with each of its elements, so the walk over the names stops after the
	 * number of names that the slot has room for: the first element of each of them comes before each element of a later
	 * name, so the elements of the names after them cannot be among the warnings that the slot keeps.</li>
	 * <li>From a name without a place, the first elements as many as the room are enough, and the candidates of all names
	 * are sorted by their place in the file, so the warnings have the order of the file. The slot keeps the first ones.
	 * A slot without room does no work.</li>
	 * </ul>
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

	/** @return the bytes that the element has in the XML form at least: its tags, and its attributes without an escape */
	private static long bytesOf(XmlElement pagination) {
		long bytes = TAG_BYTES;
		for (int i = 0; i < pagination.attributeCount(); i++) {
			bytes += ATTRIBUTE_MARKUP_BYTES + pagination.attributeName(i).length()
					+ SizeLimit.bytesOf(pagination.attributeValue(i));
		}
		return bytes;
	}

}
