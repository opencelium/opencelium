package io.opencelium.execution.node;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.path.BodyPlace;
import io.opencelium.execution.reference.SourceLists;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

final class NodePreparation {

	private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

	private final NodeInput input;

	private final NodeFields fields;

	private final NodeErrors errors;

	private final NodeTexts texts;

	private NodePreparation(NodeInput input) {
		this.input = input;
		this.fields = new NodeFields(input);
		this.errors = new NodeErrors(input.alias(), input.path(), List.of());
		this.texts = NodeTexts.ofAPreparation(fields.placeholders(), errors);
	}

	static NodePreparationResult of(NodeInput input) {
		NodePreparation preparation = new NodePreparation(input);
		return preparation.fields.areOfAnOperation() ? preparation.operationNode() : preparation.requestNode();
	}

	private NodePreparationResult requestNode() {
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, texts, errors);
		ListSplit split = listSplit();
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		boolean hasOwnTimeLimit = input.timeLimit() != null;
		RequestLimits limits = new RequestLimits(hasOwnTimeLimit ? input.timeLimit() : TIME_LIMIT, true,
				input.limits().maxResponseBytes());
		// An open field without an effect, for example a media type without a body, also needs its examination at the
		// fill.
		// A node with split needs the fill too, which examines its list.
		return fields.areOpen() || split != null
				? new OpenRequestNode(input.alias(), input.path(), fields, limits, hasOwnTimeLimit, input.retry(),
						input.calculationLimits(), split)
				: new PreparedRequestNode(input.alias(), input.path(), request.orElseThrow(), fields.filledRequest(texts),
						limits, hasOwnTimeLimit, input.retry());
	}

	private NodePreparationResult operationNode() {
		OperationExamination.of(fields, null, input.connector(), texts, errors);
		if (input.split() != null && fields.pagination().isPresent()) {
			errors.splitWithPaging();
		}
		ListSplit split = listSplit();
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return new PreparedOperationNode(input.alias(), input.path(), fields, input.connector(), input.limits(),
				input.calculationLimits(), input.maxPages(), input.timeLimit(), input.retry(), split);
	}

	/**
	 * A split that no save accepts is a defect, so it stops the run and is no error of the node. Call it after the
	 * examination of the request, which finds the format of the body.
	 */
	private @Nullable ListSplit listSplit() {
		NodeSplit split = input.split();
		if (split == null) {
			return null;
		}
		Optional<BodyPlace.Found> found = BodyPlace.of(split.list())
			.filter(_ -> fields.hasBody())
			.flatMap(place -> place.in(fields.body(), _ -> false));
		if (found.isEmpty() || hasAFormatThatNoSaveAccepts()) {
			throw splitThatNoSaveAccepts();
		}
		Object list = found.get().value();
		ListSplit listSplit = new ListSplit(found.get().names(), split.maxItems(), split.maxBytes(), split.onError(),
				split.whenEmpty(), list instanceof List<?> form ? referencesOfTheElementForm(form) : List.of());
		// The value of a placeholder is always a text, so only an open value or a description of 1 element can still give
		// a list.
		if (list != null && !(list instanceof OpenValue || list instanceof List<?>)) {
			errors.noListToDivide(listSplit.field());
		}
		return listSplit;
	}

	/**
	 * The references of the description of 1 element, and the {@code failed} of each node whose rounds or requests are
	 * their source list.
	 */
	private List<WorkflowReference> referencesOfTheElementForm(List<?> form) {
		if (form.size() != 1) {
			throw splitThatNoSaveAccepts();
		}
		List<WorkflowReference> references = OpenValue.allIn(form)
			.stream()
			.flatMap(open -> open.references().stream())
			.collect(Collectors.toCollection(ArrayList::new));
		SourceLists lists = input.sourceLists();
		if (lists == null) {
			return references;
		}
		if (!lists.nameOneList(input.alias(), references)) {
			throw splitThatNoSaveAccepts();
		}
		references.addAll(references.stream()
			.map(reference -> lists.failedOf(input.alias(), reference))
			.flatMap(Optional::stream)
			.toList());
		return references;
	}

	private IllegalStateException splitThatNoSaveAccepts() {
		return new IllegalStateException("The node " + input.alias() + " has a split that no save accepts.");
	}

	/**
	 * A save does not know the items of a connector, so it accepts a media type with any placeholder. Only a format
	 * without one, which a save reads as a run does, shows a defect.
	 */
	private boolean hasAFormatThatNoSaveAccepts() {
		if (!errors.has(NodeErrorCode.SPLIT_BODY_FORMAT)) {
			return false;
		}
		Object field = fields.contentType();
		boolean theFieldGivesTheFormat = field instanceof String text && BodyKind.of(text).isPresent();
		return !hasAPlaceholder(field)
				&& (theFieldGivesTheFormat || !hasAPlaceholder(fields.headers().value(NodeHeaders.CONTENT_TYPE)));
	}

	private boolean hasAPlaceholder(@Nullable Object value) {
		return fields.areOfAnOperation() && value instanceof String text
				&& !PlaceholderText.positionsIn(text).isEmpty();
	}

}
