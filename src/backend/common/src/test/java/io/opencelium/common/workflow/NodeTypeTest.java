package io.opencelium.common.workflow;

import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The text of each node type in a workflow. The text is case-sensitive. */
class NodeTypeTest {

	@ParameterizedTest
	@CsvSource({ "operation, OPERATION", "request, REQUEST", "if, IF", "loop, LOOP", "parallel, PARALLEL" })
	void ofGivesTheTypeWhenATypeHasTheText(String text, NodeType type) {
		assertEquals(Optional.of(type), NodeType.of(text));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "jump", "Loop", "IF", " if", "" })
	void ofGivesNothingWhenNoTypeHasTheText(String text) {
		assertEquals(Optional.empty(), NodeType.of(text));
	}

}
