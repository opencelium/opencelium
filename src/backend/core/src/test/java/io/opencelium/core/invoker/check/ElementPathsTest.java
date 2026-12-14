package io.opencelium.core.invoker.check;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.ElementPaths;
import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The element order and the element path of the elements of a file. The order is the number of the start tag among all
 * start tags of the file, from 0, also for elements on 1 line. The path of an element is found from the root by the
 * order, and has the form of the structure check: a position from 1 for an element that the format permits more than 1
 * time at its place. An authentication step is an operation in the element {@code authentication}, and its path is
 * below that element.
 */
class ElementPathsTest {

	private final InvokerFileParser parser = new InvokerFileParser();

	private final InvokerFormat format = InvokerFormat.version1();

	@Test
	void orderCountsTheStartTagsInTheOrderOfTheFileWhenTheElementsStandOnOneLine() {
		XmlElement a = root("<a><b/><c><d/></c><e/></a>");

		List<Integer> orders = new ArrayList<>();
		collect(a, orders);

		assertThat(orders).containsExactly(0, 1, 2, 3, 4);
	}

	@Test
	void ofGivesTheRootPathWhenTheElementIsTheRoot() {
		XmlElement root = root(InvokerFiles.example());

		assertThat(ElementPaths.of(format, root, root)).isEqualTo("/invoker");
	}

	@Test
	void ofGivesAPositionForAListElementAndNoneForAnElementThatTheFormatPermitsOnce() {
		XmlElement root = root(InvokerFiles.example());
		XmlElement operation2 = root.child("operations").children("operation").get(1);
		XmlElement request = operation2.child("request");

		assertThat(ElementPaths.of(format, root, operation2)).isEqualTo("/invoker/operations/operation[2]");
		assertThat(ElementPaths.of(format, root, request)).isEqualTo("/invoker/operations/operation[2]/request");
		assertThat(ElementPaths.of(format, root, request.child("body").children("field").get(1)))
			.isEqualTo("/invoker/operations/operation[2]/request/body/field[2]");
	}

	/** The error conditions come after the other children of the response, and they are counted by their name. */
	@Test
	void ofCountsOnlyTheSiblingsWithTheSameNameWhenTheElementHasSiblingsWithOtherNames() {
		XmlElement root = root(InvokerFiles.example());
		XmlElement response = root.child("operations").children("operation").get(0).child("responses")
			.children("response").get(0);

		assertThat(ElementPaths.of(format, root, response.children("errorIf").get(1)))
			.isEqualTo("/invoker/operations/operation[1]/responses/response[1]/errorIf[2]");
	}

	@Test
	void ofGivesThePathBelowTheAuthenticationWhenTheElementIsInAnAuthenticationStep() {
		XmlElement root = root(InvokerFiles.authenticationExample());
		XmlElement step2 = root.child("authentication").children("operation").get(1);
		XmlElement request = step2.child("request");

		assertThat(ElementPaths.of(format, root, step2)).isEqualTo("/invoker/authentication/operation[2]");
		assertThat(ElementPaths.of(format, root, request.child("headers").children("header").get(0)))
			.isEqualTo("/invoker/authentication/operation[2]/request/headers/header[1]");
		assertThat(ElementPaths.of(format, root, request.child("body").children("field").get(0)))
			.isEqualTo("/invoker/authentication/operation[2]/request/body/field[1]");
	}

	/** Each element of a wide level is found, also the first and the last one. */
	@Test
	void ofFindsEachElementWhenTheLevelHasThousandsOfChildren() {
		int count = 5000;
		StringBuilder fields = new StringBuilder();
		IntStream.range(0, count).forEach(i -> fields.append("<field name=\"f").append(i).append("\"/>"));
		XmlElement root = root(InvokerFiles.example().replace("<field name=\"priority\" type=\"integer\">3</field>",
				fields.toString()));
		XmlElement body = root.child("operations").children("operation").get(1).child("request").child("body");
		List<XmlElement> children = body.children("field");

		assertThat(children).hasSize(count + 1);
		for (int index : new int[] { 0, 1, 2, 777, count - 1, count }) {
			assertThat(ElementPaths.of(format, root, children.get(index)))
				.isEqualTo("/invoker/operations/operation[2]/request/body/field[" + (index + 1) + "]");
		}
	}

	@Test
	void ofFindsTheElementWhenTheElementIsAtTheDepthLimit() {
		StringBuilder fields = new StringBuilder();
		int depth = 58;
		fields.append("<field name=\"f\">".repeat(depth)).append("</field>".repeat(depth));
		XmlElement root = root(InvokerFiles.example().replace("<field name=\"priority\" type=\"integer\">3</field>",
				fields.toString()));
		XmlElement deepest = root.child("operations").children("operation").get(1).child("request").child("body")
			.children("field").get(1);
		for (int i = 1; i < depth; i++) {
			deepest = deepest.child("field");
		}

		assertThat(ElementPaths.of(format, root, deepest))
			.isEqualTo("/invoker/operations/operation[2]/request/body/field[2]" + "/field[1]".repeat(depth - 1));
	}

	private XmlElement root(String file) {
		return ((ParsedFile.Tree) parser.read(file.getBytes(StandardCharsets.UTF_8))).root();
	}

	private static void collect(XmlElement element, List<Integer> orders) {
		orders.add(element.order());
		element.children().forEach(child -> collect(child, orders));
	}

}
