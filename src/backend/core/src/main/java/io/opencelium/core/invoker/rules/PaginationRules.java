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

/**
 * The rules of the pagination of an operation: the attributes that its paging kind needs and permits, the 1 target,
 * the place of the target in the request with its start value, and the paths in the response. Only an operation of
 * {@code operations} has a pagination, because the structure check refuses one in an authentication step. A
 * pagination with an unknown paging kind has a structure error and reaches no rule set; the rule set skips it all the
 * same.
 * <ul>
 * <li>The paging kind gives the attributes. {@code offset} and {@code page} need a target and permit no {@code next}.
 * {@code cursor} needs a target and {@code next}. {@code link} needs {@code next} and permits no target. A target is 1
 * of {@code param}, {@code header} and {@code field}. An attribute that the kind does not permit has its own error at
 * the attribute, and no other error of the target rules.</li>
 * <li>A missing target is an error of the pagination as a whole, and a missing {@code next} is an error of the
 * attribute {@code next}. {@code items} is necessary for each kind, and the structure check requires it.</li>
 * <li>A pagination has 1 target. Each target after the first, in the order {@code param}, {@code header},
 * {@code field}, has its own error at its attribute, and it has no other target error.</li>
 * <li>The target is in the request of the operation. A {@code param} target names a parameter with the same name in
 * the same case, and the parameter is a query parameter: a path parameter has the error of a target that is not a
 * query parameter. A {@code header} target names a header, and the case of the name does not matter. A {@code field}
 * target names a field of the request body as {@link PaginationTarget} reads it.</li>
 * <li>A target that is there has a start value when the kind is {@code offset} or {@code page}: its type is
 * {@code integer} or none, and its default value is a whole number of 0 or more. A default value of a target without
 * a type is a text, so the text has the digits 0 to 9 only; the same holds for the value of a header. A placeholder
 * is no whole number. A {@code cursor} target can have any type and no default value.</li>
 * <li>Each path that the pagination gives, {@code items}, {@code next}, {@code total} and {@code more}, is a path of
 * the dialect of {@link InvokerPath} that names 1 place, a definite path: no wildcard, no deep scan, no filter, no
 * slice, no list of names or indexes and no function. A path outside the dialect has the error of the dialect and no
 * other path error. A path that is not definite has its own error, and so has an {@code items} path that reads the
 * headers, because the page array is in the body; a path of the headers with a wildcard has both errors. A
 * {@code next} that the paging kind does not permit has only the error of that attribute, and no path error.</li>
 * </ul>
 * The error of a target or of a path is at the attribute. The rule set reads each text a constant number of times, and
 * the errors hold no value of the file.
 */
final class PaginationRules implements RuleSet {

	private static final String QUERY = "query";

	private static final String INTEGER = ValueType.INTEGER.typeName();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		for (Operation operation : invoker.operations()) {
			examine(operation, errors);
		}
	}

	/**
	 * Tells whether the pagination of an operation breaks a rule of this rule set, by the same rules that {@link #examine}
	 * applies to a file, so the answer and the errors of the check always agree.
	 *
	 * @param model     the invoker model of a file whose structure is correct, with its origins
	 * @param operation an operation of the model, not an authentication step
	 * @return {@code true} when the operation has a pagination and the pagination breaks a rule; {@code false} when it
	 *         has none
	 */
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

	/** Examines each path that the pagination has and the kind permits. */
	private static void examinePaths(Pagination pagination, PagingKind kind, RuleErrors errors) {
		for (PathAttribute attribute : PathAttribute.values()) {
			String text = attribute.textIn(pagination);
			if (text != null && attribute.isPermittedBy(kind)) {
				examinePath(pagination, attribute, text, errors);
			}
		}
	}

	/** A path outside the dialect has no other error, because a path that is not read has no source and no steps. */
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

	/** Examines each target that the pagination has, and only the first one against the request. */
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

	/** @param numeric {@code true} when the target has a start value, as for {@code offset} and {@code page} */
	private static void examineTarget(Request request, Pagination pagination, Target target, boolean numeric,
			RuleErrors errors) {
		switch (target) {
			case PARAM -> examineParam(request, pagination, numeric, errors);
			case HEADER -> examineHeader(request, pagination, numeric, errors);
			case FIELD -> examineField(request, pagination, numeric, errors);
		}
	}

	/** The names of the parameters of a request are different, so the first parameter with the name is the only one. */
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

	/** The names of the headers of a request are different when the case does not count. */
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

	/**
	 * @param type  the name of the type of a parameter or a field; {@code null} when the file gives none
	 * @param value the default value in the JSON type of the type: a decimal for an integer, a text for a type that is
	 *              none or a string, and a text for a placeholder; {@code null} when the file gives none
	 * @return {@code true} when the type is {@code integer} or none and the default value is a whole number of 0 or
	 *         more
	 */
	private static boolean isStartValue(String type, Object value) {
		if (type == null) {
			return value instanceof String text && isWholeNumber(text);
		}
		return INTEGER.equals(type) && value instanceof BigDecimal number && number.signum() >= 0;
	}

	/** @return {@code true} when the text has 1 or more characters, and only the digits 0 to 9; else {@code false} */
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

	/** The paging kind. A target and {@code next} are each necessary or not permitted, as the kind says. */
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

		/** @return the kind with the text of the attribute {@code kind}; empty for a text that is no paging kind */
		static Optional<PagingKind> of(String value) {
			for (PagingKind kind : values()) {
				if (kind.value.equals(value)) {
					return Optional.of(kind);
				}
			}
			return Optional.empty();
		}

		/** @return {@code true} when the kind needs a target, and {@code false} when it permits none */
		boolean hasTarget() {
			return target;
		}

		/** @return {@code true} when the kind needs {@code next}, and {@code false} when it permits none */
		boolean hasNext() {
			return next;
		}

		/** @return {@code true} when the next value is a number that counts from the start value */
		boolean countsFromNumber() {
			return this == OFFSET || this == PAGE;
		}

	}

	/** The attributes that hold a path in the response of a page, in the order in which the rules read them. */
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

		/** @return the text of the attribute in the pagination; {@code null} when the pagination has none */
		String textIn(Pagination pagination) {
			return switch (this) {
				case ITEMS -> pagination.items();
				case NEXT -> pagination.next();
				case TOTAL -> pagination.total();
				case MORE -> pagination.more();
			};
		}

		/** @return {@code false} for {@code next} of a paging kind that has no {@code next}; else {@code true} */
		boolean isPermittedBy(PagingKind kind) {
			return this != NEXT || kind.hasNext();
		}

		/** @return {@code true} when the path must read the body of the response, as the page array is in the body */
		boolean readsBody() {
			return this == ITEMS;
		}

	}

	/** The attributes that name a target, in the order in which the rules read them. */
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

		/** @return the text of the attribute in the pagination; {@code null} when the pagination has none */
		String nameIn(Pagination pagination) {
			return switch (this) {
				case PARAM -> pagination.param();
				case HEADER -> pagination.header();
				case FIELD -> pagination.field();
			};
		}

	}

}
