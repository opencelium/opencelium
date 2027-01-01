package io.opencelium.core.workflow.legacy;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.NodeRequest;
import io.opencelium.execution.data.RequestPart;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.data.WebhookRequest;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.PreparationResult;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The results in `condition-results.json` are those of OpenCelium 5.3.1. Never change one by hand: a result must come
/// from the old engine. The fields of a value are the body of the response, the body of the webhook call and the global
/// variables.
class ConditionResultTest {

	private static final Map<String, List<String>> JSON_HEADERS = Map.of("Content-Type", List.of("application/json"));

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final TypeReference<Map<String, Object>> GLOBAL_VARIABLES = new TypeReference<>() {
	};

	private static final Calculation CALCULATION = new Calculation();

	@AutoClose
	private static final EvaluationThreads EVALUATIONS = new EvaluationThreads();

	@ParameterizedTest(name = "{0}")
	@MethodSource("conditionsWithTheSameResult")
	void convertGivesAnExpressionWithTheResultsOfTheOldEngineWhenTheConditionHasARule(String old, JsonNode row) {
		PreparedExpression expression = expressionOf(row);

		for (String result : List.of("true", "false")) {
			assertThat(row.get(result)).allSatisfy(values -> assertThat(resultOf(expression, values))
				.as("the result for %s", values)
				.isEqualTo(result));
		}
	}

	static Stream<Arguments> conditionsWithTheSameResult() {
		return rows("sameResult");
	}

	/// Each accepted risk of a condition. The run stops at the new result `error`.
	@ParameterizedTest(name = "{0}")
	@MethodSource("conditionsWithAnAcceptedRisk")
	void convertGivesAnExpressionWithAnotherResultThanTheOldEngineWhenTheRiskIsAccepted(String old, JsonNode row) {
		PreparedExpression expression = expressionOf(row);

		assertThat(row.get("results")).isNotEmpty().allSatisfy(result -> {
			JsonNode values = result.get("values");
			assertThat(resultOf(expression, values)).as("the result for %s", values)
				.isEqualTo(result.get("newResult").asString())
				.isNotEqualTo(result.get("oldResult").asString());
		});
	}

	static Stream<Arguments> conditionsWithAnAcceptedRisk() {
		return rows("acceptedRisks");
	}

	private static Stream<Arguments> rows(String part) {
		try (InputStream file = ConditionResultTest.class.getResourceAsStream("condition-results.json")) {
			JsonNode rows = JSON.readTree(file).get(part);
			assertThat(rows).as("the rows of %s", part).isNotEmpty();
			return rows.valueStream().map(row -> arguments(row.get("old").asString(), row));
		}
		catch (IOException failure) {
			throw new UncheckedIOException(failure);
		}
	}

	private static PreparedExpression expressionOf(JsonNode row) {
		String expression = ConvertedCondition.expressionOf(row.get("old").asString());
		ConditionForm.assertSame(expression, ConvertedCondition.newText(row.get("converted").asString()));
		PreparationResult prepared = PreparedExpression.prepare(expression);
		assertThat(prepared).isInstanceOf(PreparationResult.Prepared.class);
		return ((PreparationResult.Prepared) prepared).expression();
	}

	/// The run of a workflow up to its IF, after the response of `tickets_read_1`.
	private static String resultOf(PreparedExpression expression, JsonNode values) {
		RunStart start = new RunStart(new PathLimits(20, 5, 1000),
				List.of(new OrderEntry.Step("tickets_read_1"), new OrderEntry.If("if_1", List.of(), List.of())),
				Map.of("if_1", expression.references()), Map.of(),
				Optional.of(new WebhookRequest(Map.of(), JSON_HEADERS, values.toString())),
				JSON.convertValue(values, GLOBAL_VARIABLES), Map.of(), Map.of());
		RequestPart none = new RequestPart.None();
		try (ExecutionData data = new ExecutionData(EVALUATIONS, start)) {
			data.nodeEnded("tickets_read_1", List.of(), new NodeRequest(none, none, none, none),
					new ReceivedResponse(200, JSON_HEADERS, values.toString()));
			return switch (CALCULATION.condition(expression, data.viewOf("if_1", List.of()),
					new CalculationLimits(500, 5))) {
				case CalculationResult.Calculated<Boolean>(Boolean value, _) -> value.toString();
				case CalculationResult.Failed<Boolean> _ -> "error";
			};
		}
	}

}
