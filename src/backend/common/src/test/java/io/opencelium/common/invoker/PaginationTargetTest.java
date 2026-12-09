package io.opencelium.common.invoker;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A {@code field} target names a field of the request body. The names of its parent fields come before its name, with
 * {@code .} between them, for example {@code variables.after}. The reader cuts the target at each {@code .}, and each
 * part names a field with a name, from the body down; a {@code .} at the end gives an empty last part. Thus a field
 * with {@code .} in its name, an indexed field, and a field below an indexed field or below {@code items}, is never a
 * target, and a request without a body has no target field.
 */
class PaginationTargetTest {

	@Test
	void fieldNamesGivesTheNamesFromTheBodyDownWhenTheTargetHasAParentField() {
		assertEquals(List.of("variables", "after"), PaginationTarget.fieldNames("variables.after"));
	}

	@Test
	void fieldNamesGivesEachNameInTheOrderOfTheTargetWhenTheTargetHasTwoParentFields() {
		assertEquals(List.of("data", "page", "cursor"), PaginationTarget.fieldNames("data.page.cursor"));
	}

	@Test
	void fieldNamesGivesTheOneNameWhenTheTargetIsATopLevelField() {
		assertEquals(List.of("cursor"), PaginationTarget.fieldNames("cursor"));
	}

	/** The reader cuts at each {@code .}, so a {@code .} at the end gives an empty last name. */
	@Test
	void fieldNamesGivesAnEmptyLastNameWhenTheTargetEndsWithADot() {
		assertEquals(List.of("variables", "after", ""), PaginationTarget.fieldNames("variables.after."));
	}

	@Test
	void fieldOfGivesTheChildFieldWhenTheTargetIsVariablesAfterOfAGraphqlBody() {
		Field after = field("after", "string");
		Request request = request(new Body("application/json", null, true,
				List.of(field("query", "string"), object("variables", after)), null));

		assertSame(after, PaginationTarget.fieldOf(request, "variables.after").orElseThrow());
	}

	@Test
	void fieldOfGivesTheTopLevelFieldWhenTheTargetHasNoParentField() {
		Field cursor = field("cursor", "string");
		Request request = request(body(field("limit", "integer"), cursor));

		assertSame(cursor, PaginationTarget.fieldOf(request, "cursor").orElseThrow());
	}

	@Test
	void fieldOfIsEmptyWhenTheParentFieldHasNoChildWithTheName() {
		Request request = request(body(object("variables", field("after", "string"))));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "variables.before"));
	}

	@Test
	void fieldOfIsEmptyWhenTheTargetEndsWithADotAfterTheNameOfAField() {
		Request request = request(body(object("variables", field("after", "string"))));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "variables.after."));
	}

	@Test
	void fieldOfIsEmptyWhenTheBodyHasNoFieldWithTheFirstName() {
		Request request = request(body(object("variables", field("after", "string"))));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "input.after"));
	}

	@Test
	void fieldOfIsEmptyWhenTheRequestHasNoBody() {
		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request(null), "cursor"));
	}

	@Test
	void fieldOfIsEmptyWhenTheTargetIsTheNameOfAFieldWithADotInItsName() {
		Request request = request(body(field("page.after", "string")));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "page.after"));
	}

	/** The target {@code page.after} names the child field, never the top-level field with the same text as name. */
	@Test
	void fieldOfGivesTheChildFieldWhenAFieldWithADotInItsNameHasTheTextOfTheTarget() {
		Field after = field("after", "string");
		Request request = request(body(field("page.after", "string"), object("page", after)));

		assertSame(after, PaginationTarget.fieldOf(request, "page.after").orElseThrow());
	}

	@Test
	void fieldOfIsEmptyWhenTheFieldIsBelowTheItemsOfAnArrayField() {
		Field filters = new Field("filters", null, "array", null, null, null, null,
				new Items("object", null, null, List.of(field("after", "string")), null), null);
		Request request = request(body(filters));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "filters.after"));
	}

	@Test
	void fieldOfIsEmptyWhenTheFieldIsBelowTheItemsOfAnArrayBody() {
		Request request = request(new Body("application/json", "array", null, null,
				new Items("object", null, null, List.of(field("after", "string")), null)));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "after"));
	}

	@Test
	void fieldOfIsEmptyWhenTheFieldIsBelowAnIndexedFieldWithoutAName() {
		Field indexed = new Field(null, 0, "object", null, null, null, List.of(field("after", "string")), null, null);
		Field pairs = new Field("pairs", null, "array", null, null, null, List.of(indexed),
				new Items("object", null, null, null, null), null);
		Request request = request(body(pairs));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "pairs.after"));
	}

	/** In an XML body an indexed field has a name, and still no field below it is a target. */
	@Test
	void fieldOfIsEmptyWhenTheFieldIsBelowAnIndexedFieldWithAName() {
		Field indexed = new Field("item", 0, "object", null, null, null, List.of(field("after", "string")), null,
				null);
		Field pairs = new Field("pairs", null, "array", null, null, null, List.of(indexed),
				new Items("object", null, null, null, null), null);
		Request request = request(new Body("application/xml", null, null, List.of(object("root", pairs)), null));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "root.pairs.item.after"));
	}

	/**
	 * In an XML body an indexed field has a name, and 2 indexed fields of 1 array can share it, so the name of an
	 * indexed field is never a target.
	 */
	@Test
	void fieldOfIsEmptyWhenTheLastNameOfTheTargetNamesAnIndexedFieldOfAnXmlBody() {
		Field indexed = new Field("item", 0, "string", null, null, null, null, null, null);
		Field pairs = new Field("pairs", null, "array", null, null, null, List.of(indexed),
				new Items("string", null, null, null, null), null);
		Request request = request(new Body("application/xml", null, null, List.of(object("root", pairs)), null));

		assertEquals(Optional.empty(), PaginationTarget.fieldOf(request, "root.pairs.item"));
	}

	private static Field field(String name, String type) {
		return new Field(name, null, type, null, null, null, null, null, null);
	}

	private static Field object(String name, Field... children) {
		return new Field(name, null, "object", null, null, null, List.of(children), null, null);
	}

	private static Body body(Field... fields) {
		return new Body("application/json", null, null, List.of(fields), null);
	}

	private static Request request(Body body) {
		return new Request("POST", "{url}/things", null, null, body);
	}

}
