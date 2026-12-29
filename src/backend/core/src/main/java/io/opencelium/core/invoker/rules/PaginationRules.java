package io.opencelium.core.invoker.rules;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.PaginationTarget;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PathSource;

final class PaginationRules implements RuleSet {

	private static final String QUERY = "query";

	private static final String INTEGER = ValueType.INTEGER.typeName();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : invoker.operations()) {
			examine(operation, errors);
		}
	}

	static boolean breaksARule(LocatedInvoker model, Operation operation) {
		RuleErrors errors = new RuleErrors(model, 1);
		examine(operation, errors);
		return !errors.inFileOrder().isEmpty();
	}

	private static void examine(Operation operation, RuleErrors errors) {
		Pagination pagination = operation.pagination();
		Optional<PagingKind> kind = pagination == null ? Optional.empty() : PagingKind.of(pagination.kind());
		if (kind.isPresent()) {
			examine(operation.request(), pagination, kind.get(), errors);
		}
	}

	private static void examine(Request request, Pagination pagination, PagingKind kind, RuleErrors errors) {
		examineTargets(request, pagination, kind, errors);
		if (pagination.next() != null && !kind.hasNext()) {
			errors.add(pagination, PathAttribute.NEXT.attribute(), CheckErrorCode.PAGINATION_ATTRIBUTE_NOT_ALLOWED);
		}
		if (pagination.next() == null && kind.hasNext()) {
			errors.add(pagination, PathAttribute.NEXT.attribute(), CheckErrorCode.MISSING_NEXT);
		}
		examinePaths(pagination, kind, errors);
	}

	private static void examinePaths(Pagination pagination, PagingKind kind, RuleErrors errors) {
		for (PathAttribute attribute : PathAttribute.values()) {
			String text = attribute.textIn(pagination);
			if (text != null && attribute.isPermittedBy(kind)) {
				examinePath(pagination, attribute, text, errors);
			}
		}
	}

	private static void examinePath(Pagination pagination, PathAttribute attribute, String text, RuleErrors errors) {
		InvokerPath path;
		try {
			path = InvokerPath.parse(text);
		}
		catch (IllegalArgumentException outsideTheDialect) {
			errors.add(pagination, attribute.attribute(), CheckErrorCode.INVALID_PATH);
			return;
		}
		if (!path.isDefinite()) {
			errors.add(pagination, attribute.attribute(), CheckErrorCode.INDEFINITE_PATH);
		}
		if (attribute.readsBody() && path.source() != PathSource.BODY) {
			errors.add(pagination, attribute.attribute(), CheckErrorCode.ITEMS_NOT_BODY_PATH);
		}
	}

	private static void examineTargets(Request request, Pagination pagination, PagingKind kind, RuleErrors errors) {
		int targets = 0;
		for (Target target : Target.values()) {
			if (target.nameIn(pagination) == null) {
				continue;
			}
			if (!kind.hasTarget()) {
				errors.add(pagination, target.attribute(), CheckErrorCode.PAGINATION_ATTRIBUTE_NOT_ALLOWED);
			}
			else if (targets > 0) {
				errors.add(pagination, target.attribute(), CheckErrorCode.EXTRA_TARGET);
			}
			else {
				examineTarget(request, pagination, target, kind.countsFromNumber(), errors);
			}
			targets++;
		}
		if (kind.hasTarget() && targets == 0) {
			errors.add(pagination, CheckErrorCode.MISSING_TARGET);
		}
	}

	private static void examineTarget(Request request, Pagination pagination, Target target, boolean numeric,
			RuleErrors errors) {
		switch (target) {
			case PARAM -> examineParam(request, pagination, numeric, errors);
			case HEADER -> examineHeader(request, pagination, numeric, errors);
			case FIELD -> examineField(request, pagination, numeric, errors);
		}
	}

	private static void examineParam(Request request, Pagination pagination, boolean numeric, RuleErrors errors) {
		Parameter target = null;
		for (Parameter parameter : request.params() == null ? List.<Parameter>of() : request.params()) {
			if (pagination.param().equals(parameter.name())) {
				target = parameter;
				break;
			}
		}
		if (target == null) {
			errors.add(pagination, Target.PARAM.attribute(), CheckErrorCode.UNKNOWN_TARGET);
		}
		else if (!QUERY.equals(target.in())) {
			errors.add(pagination, Target.PARAM.attribute(), CheckErrorCode.TARGET_NOT_QUERY);
		}
		else if (numeric && !isStartValue(target.type(), target.value())) {
			errors.add(pagination, Target.PARAM.attribute(), CheckErrorCode.INVALID_START_VALUE);
		}
	}

	private static void examineHeader(Request request, Pagination pagination, boolean numeric, RuleErrors errors) {
		Header target = null;
		for (Header header : request.headers() == null ? List.<Header>of() : request.headers()) {
			if (pagination.header().equalsIgnoreCase(header.name())) {
				target = header;
				break;
			}
		}
		if (target == null) {
			errors.add(pagination, Target.HEADER.attribute(), CheckErrorCode.UNKNOWN_TARGET);
		}
		else if (numeric && !isWholeNumber(target.value())) {
			errors.add(pagination, Target.HEADER.attribute(), CheckErrorCode.INVALID_START_VALUE);
		}
	}

	private static void examineField(Request request, Pagination pagination, boolean numeric, RuleErrors errors) {
		Optional<Field> target = PaginationTarget.fieldOf(request, pagination.field());
		if (target.isEmpty()) {
			errors.add(pagination, Target.FIELD.attribute(), CheckErrorCode.UNKNOWN_TARGET);
		}
		else if (numeric && !isStartValue(target.get().type(), target.get().value())) {
			errors.add(pagination, Target.FIELD.attribute(), CheckErrorCode.INVALID_START_VALUE);
		}
	}

	private static boolean isStartValue(String type, Object value) {
		if (type == null) {
			return value instanceof String text && isWholeNumber(text);
		}
		return INTEGER.equals(type) && value instanceof BigDecimal number && number.signum() >= 0;
	}

	private static boolean isWholeNumber(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character < '0' || character > '9') {
				return false;
			}
		}
		return true;
	}

	private enum PagingKind {

		OFFSET("offset", true, false),

		PAGE("page", true, false),

		CURSOR("cursor", true, true),

		LINK("link", false, true);

		private final String value;

		private final boolean target;

		private final boolean next;

		PagingKind(String value, boolean target, boolean next) {
			this.value = value;
			this.target = target;
			this.next = next;
		}

		static Optional<PagingKind> of(String value) {
			for (PagingKind kind : values()) {
				if (kind.value.equals(value)) {
					return Optional.of(kind);
				}
			}
			return Optional.empty();
		}

		boolean hasTarget() {
			return target;
		}

		boolean hasNext() {
			return next;
		}

		boolean countsFromNumber() {
			return this == OFFSET || this == PAGE;
		}

	}

	private enum PathAttribute {

		ITEMS("items"),

		NEXT("next"),

		TOTAL("total"),

		MORE("more");

		private final String attribute;

		PathAttribute(String attribute) {
			this.attribute = attribute;
		}

		String attribute() {
			return attribute;
		}

		String textIn(Pagination pagination) {
			return switch (this) {
				case ITEMS -> pagination.items();
				case NEXT -> pagination.next();
				case TOTAL -> pagination.total();
				case MORE -> pagination.more();
			};
		}

		boolean isPermittedBy(PagingKind kind) {
			return this != NEXT || kind.hasNext();
		}

		boolean readsBody() {
			return this == ITEMS;
		}

	}

	private enum Target {

		PARAM("param"),

		HEADER("header"),

		FIELD("field");

		private final String attribute;

		Target(String attribute) {
			this.attribute = attribute;
		}

		String attribute() {
			return attribute;
		}

		String nameIn(Pagination pagination) {
			return switch (this) {
				case PARAM -> pagination.param();
				case HEADER -> pagination.header();
				case FIELD -> pagination.field();
			};
		}

	}

}
