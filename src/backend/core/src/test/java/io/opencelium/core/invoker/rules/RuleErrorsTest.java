package io.opencelium.core.invoker.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.invoker.check.InvokerCheckRun;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The collector of the errors that the rule sets report keeps the first errors of the file, as many as its limit, in
 * the order of the file. The order is the order of the start tags of the elements that the parts come from, and not the
 * order of the reports: a rule set can walk the model in another order than the file has. Errors of 1 element stay in
 * the order of their reports. The model of each test has 1 part for each element, and the element number n has the
 * order n.
 */
class RuleErrorsTest {

	private static final int LIMIT = 100;

	private static final Invoker NO_INVOKER = new Invoker(1, "Desk", null, null, null, null, List.of(), null,
			null, null, List.of());

	@Test
	void inFileOrderKeepsTheFirstErrorsWhenMoreErrorsComeInTheOrderOfTheFile() {
		Parts parts = new Parts(1000);
		RuleErrors errors = new RuleErrors(parts.model(), LIMIT);

		for (int order = 0; order < 1000; order++) {
			errors.add(parts.part(order), CheckErrorCode.UNKNOWN_ITEM);
		}

		assertThat(orders(errors)).containsExactlyElementsOf(IntStream.range(0, LIMIT).boxed().toList());
	}

	/** The rule set reports the config after the operations, so the later elements of the file come first. */
	@Test
	void inFileOrderKeepsTheFirstErrorsWhenMoreErrorsComeInTheReverseOrderOfTheFile() {
		Parts parts = new Parts(1000);
		RuleErrors errors = new RuleErrors(parts.model(), LIMIT);

		for (int order = 999; order >= 0; order--) {
			errors.add(parts.part(order), CheckErrorCode.UNKNOWN_ITEM);
		}

		assertThat(orders(errors)).containsExactlyElementsOf(IntStream.range(0, LIMIT).boxed().toList());
	}

	@Test
	void inFileOrderKeepsTheFirstErrorsWhenTheErrorsComeInAnyOrder() {
		Parts parts = new Parts(5000);
		List<Integer> reportOrder = new ArrayList<>(IntStream.range(0, 5000).boxed().toList());
		Collections.shuffle(reportOrder, new Random(42));
		RuleErrors errors = new RuleErrors(parts.model(), LIMIT);

		reportOrder.forEach(order -> errors.add(parts.part(order), CheckErrorCode.INVALID_PLACEHOLDER));

		assertThat(orders(errors)).containsExactlyElementsOf(IntStream.range(0, LIMIT).boxed().toList());
	}

	@Test
	void inFileOrderGivesAllErrorsWhenThereAreFewerErrorsThanTheLimit() {
		Parts parts = new Parts(10);
		RuleErrors errors = new RuleErrors(parts.model(), LIMIT);

		errors.add(parts.part(7), CheckErrorCode.INVALID_ID);
		errors.add(parts.part(2), CheckErrorCode.UNKNOWN_ITEM);

		assertThat(orders(errors)).containsExactly(2, 7);
	}

	@Test
	void inFileOrderKeepsTheOrderOfTheReportsWhenErrorsAreOfOneElement() {
		Parts parts = new Parts(3);
		RuleErrors errors = new RuleErrors(parts.model(), LIMIT);

		errors.add(parts.part(1), "url", CheckErrorCode.INVALID_PLACEHOLDER);
		errors.add(parts.part(0), CheckErrorCode.INVALID_ID);
		errors.add(parts.part(1), "url", CheckErrorCode.QUERY_IN_URL);
		errors.add(parts.part(1), CheckErrorCode.UNKNOWN_ITEM);

		assertThat(errors.inFileOrder()).extracting(RuleErrors.Reported::code)
			.containsExactly(CheckErrorCode.INVALID_ID, CheckErrorCode.INVALID_PLACEHOLDER,
					CheckErrorCode.QUERY_IN_URL, CheckErrorCode.UNKNOWN_ITEM);
	}

	@Test
	void inFileOrderGivesTheAttributeOfTheErrorWhenTheErrorNamesOne() {
		Parts parts = new Parts(2);
		RuleErrors errors = new RuleErrors(parts.model(), LIMIT);

		errors.add(parts.part(0), "name", CheckErrorCode.INVALID_ITEM_NAME);
		errors.add(parts.part(1), CheckErrorCode.ITEM_VALUE_NOT_ALLOWED);

		assertThat(errors.inFileOrder()).extracting(RuleErrors.Reported::attribute).containsExactly("name", null);
	}

	/** The error of the later report is later in the file than the kept errors of its element. */
	@Test
	void inFileOrderDropsALaterReportOfTheLastKeptElementWhenTheCollectorIsFull() {
		Parts parts = new Parts(5);
		RuleErrors errors = new RuleErrors(parts.model(), 2);

		errors.add(parts.part(1), CheckErrorCode.INVALID_ID);
		errors.add(parts.part(1), CheckErrorCode.UNKNOWN_ITEM);
		errors.add(parts.part(1), CheckErrorCode.QUERY_IN_URL);

		assertThat(errors.inFileOrder()).extracting(RuleErrors.Reported::code)
			.containsExactly(CheckErrorCode.INVALID_ID, CheckErrorCode.UNKNOWN_ITEM);
	}

	@Test
	void inFileOrderReplacesTheLastKeptErrorWhenAnEarlierErrorComesAndTheCollectorIsFull() {
		Parts parts = new Parts(5);
		RuleErrors errors = new RuleErrors(parts.model(), 2);

		errors.add(parts.part(3), CheckErrorCode.INVALID_ID);
		errors.add(parts.part(4), CheckErrorCode.INVALID_ID);
		errors.add(parts.part(0), CheckErrorCode.UNKNOWN_ITEM);

		assertThat(orders(errors)).containsExactly(0, 3);
	}

	/**
	 * The rule set of the IDs and items walks the config first, and the config of this file comes after the operations,
	 * so the errors are reported in another order than the file has. The check result has the first 100 errors of the
	 * file: the 60 operations and the first 40 items. The operation i is on the line 3 + i, and the item j on the line
	 * 65 + j.
	 */
	@Test
	void checkGivesTheFirst100ErrorsOfTheFileWhenTheConfigWithErrorsComesAfterTheOperationsWithErrors() {
		StringBuilder file = new StringBuilder("<invoker formatVersion=\"1\">\n  <name>Late Config Desk</name>\n");
		file.append("  <operations>\n");
		for (int i = 1; i <= 60; i++) {
			file.append("    <operation id=\"1x").append(i).append("\" name=\"Other\">")
				.append("<request method=\"GET\" url=\"http://a\"/>")
				.append("<responses><response status=\"200\"/></responses></operation>\n");
		}
		file.append("  </operations>\n  <config>\n");
		for (int j = 1; j <= 60; j++) {
			file.append("    <item name=\"#i").append(j).append("\" access=\"public\"/>\n");
		}
		file.append("  </config>\n</invoker>\n");

		List<InvokerCheckRun.Found> expected = new ArrayList<>();
		IntStream.rangeClosed(1, 60)
			.forEach(i -> expected.add(new InvokerCheckRun.Found(3 + i, "/invoker/operations/operation[" + i + "]/@id",
					"invalid-id")));
		IntStream.rangeClosed(1, 40)
			.forEach(j -> expected.add(
					new InvokerCheckRun.Found(65 + j, "/invoker/config/item[" + j + "]/@name", "invalid-item-name")));
		assertThat(InvokerCheckRun.errorsOf(file.toString())).containsExactlyElementsOf(expected);
	}

	/**
	 * The whole file is on 1 line, so the line cannot tell the errors apart. The rule set of the IDs reports before the
	 * rule set of the placeholders, but the URL of the first operation comes before the ID of the second one in the
	 * file.
	 */
	@Test
	void checkGivesTheErrorsInTheOrderOfTheFileWhenTheWholeFileIsOnOneLineAndTheErrorsComeFromTwoRuleSets() {
		String file = InvokerCheckRun.example("url=\"{url}/tickets/:ticketId\"", "url=\"{host}/tickets/:ticketId\"");
		file = InvokerCheckRun.changed(file, "<operation id=\"createTicket\"", "<operation id=\"2createTicket\"")
			.replace("\n", "");

		assertThat(InvokerCheckRun.errorsOf(file)).containsExactly(
				new InvokerCheckRun.Found(1, "/invoker/operations/operation[1]/request/@url", "unknown-item"),
				new InvokerCheckRun.Found(1, "/invoker/operations/operation[2]/@id", "invalid-id"));
	}

	@Test
	void constructorRefusesTheLimitWhenTheLimitIsLessThanOne() {
		assertThatThrownBy(() -> new RuleErrors(new Parts(1).model(), 0)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void addRefusesThePartWhenThePartIsNotAPartOfTheModel() {
		RuleErrors errors = new RuleErrors(new Parts(1).model(), LIMIT);

		assertThatThrownBy(() -> errors.add(new Object(), CheckErrorCode.INVALID_ID))
			.isInstanceOf(IllegalArgumentException.class);
	}

	/** The model holds the values of the file, which can be credentials. */
	@Test
	void toStringShowsNoValueWhenTheModelIsPrinted() {
		assertThat(new Parts(3).model().toString()).isEqualTo("LocatedInvoker[parts=3]");
	}

	private static List<Integer> orders(RuleErrors errors) {
		return errors.inFileOrder().stream().map(error -> error.element().order()).toList();
	}

	/** A model with 1 part for each of n elements; the element number i has the order i. */
	private static final class Parts {

		private final Object[] parts;

		private final Map<Object, XmlElement> origins = new IdentityHashMap<>();

		Parts(int count) {
			parts = new Object[count];
			for (int order = 0; order < count; order++) {
				parts[order] = new Object();
				origins.put(parts[order], new XmlElement("e", order + 1, order, new String[0], "", new XmlElement[0]));
			}
		}

		Object part(int order) {
			return parts[order];
		}

		LocatedInvoker model() {
			return new LocatedInvoker(NO_INVOKER, new IdentityHashMap<>(origins));
		}

	}

}
