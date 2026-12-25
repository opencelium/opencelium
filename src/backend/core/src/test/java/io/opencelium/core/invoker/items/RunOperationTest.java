package io.opencelium.core.invoker.items;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The owner of a workflow can have no access to the invoker, and a text of an operation can be a credential. So a run gets
 * only what the engine reads: the pagination, the part of the request with its start value, and the error conditions of
 * each response. The query parameter as the target is in {@code JobMessageConnectorIntegrationTest}.
 */
class RunOperationTest {

	private static final List<Response> NO_CONDITION = List.of(new Response("200", null, null, null));

	/** The name of a header has no upper case and lower case for HTTP. */
	@Test
	void ofKeepsOnlyTheHeaderOfThePaginationWhenTheRequestHasACredentialInAnotherHeader() {
		Pagination pagination = new Pagination("cursor", null, "x-next", null, "header.$.X-Next", "body.$.items", null, null);
		Header target = new Header("X-Next", null, "first");
		Operation operation = new Operation("list", "List", "All items.",
				new Request("GET", "{url}/items", List.of(aParameter()),
						List.of(new Header("X-Api-Key", null, "secret-4711"), target), aBody(List.of())),
				pagination, NO_CONDITION);

		assertThat(RunOperation.of(operation)).contains(new Operation("list", null, null,
				new Request(null, null, null, List.of(target), null), pagination, NO_CONDITION));
	}

	@Test
	void ofKeepsOnlyThePathToTheFieldOfThePaginationWhenTheBodyHasOtherFields() {
		Pagination pagination = new Pagination("page", null, null, "page.number", null, "body.$.items", null, null);
		Field number = aField("number", null, new BigDecimal("1"));
		Operation operation = new Operation("list", "List", null,
				new Request("POST", "{url}/items", null, null,
						aBody(List.of(aField("password", null, "secret-4711"),
								aField("page", List.of(aField("size", null, new BigDecimal("50")), number), null)))),
				pagination, NO_CONDITION);

		assertThat(RunOperation.of(operation)).contains(new Operation("list", null, null,
				new Request(null, null, null, null, aBody(List.of(aField("page", List.of(number), null)))), pagination,
				NO_CONDITION));
	}

	/** Without the status 200, the engine would use the conditions of {@code default} for a response with this status. */
	@Test
	void ofKeepsTheStatusOfAResponseWithoutAnErrorConditionWhenAnotherResponseHasOne() {
		List<ErrorCondition> conditions = List.of(new ErrorCondition(null, null, null, "expired"));
		Operation operation = new Operation("list", "List", null, new Request("GET", "{url}/items", null, null, null), null,
				List.of(new Response("200", List.of(new Header("X-Id", null, null)), aBody(List.of()), null),
						new Response("default", null, null, conditions)));

		assertThat(RunOperation.of(operation)).contains(new Operation("list", null, null, null, null,
				List.of(new Response("200", null, null, null), new Response("default", null, null, conditions))));
	}

	@Test
	void ofGivesNothingWhenTheOperationHasNoPaginationAndNoErrorCondition() {
		assertThat(RunOperation.of(new Operation("list", "List", null,
				new Request("GET", "{url}/items", null, null, null), null, NO_CONDITION))).isEmpty();
	}

	private static Parameter aParameter() {
		return new Parameter("limit", "query", "integer", null, null, null, null, null, new BigDecimal("10"));
	}

	private static Body aBody(List<Field> fields) {
		return new Body("application/json", "object", null, fields, null);
	}

	private static Field aField(String name, List<Field> fields, Object value) {
		return new Field(name, null, null, null, null, null, fields, null, value);
	}

}
