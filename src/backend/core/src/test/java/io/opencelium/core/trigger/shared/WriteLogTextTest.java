package io.opencelium.core.trigger.shared;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WriteLogTextTest {

	@Test
	void ofAUserNamesTheKeysWhenTheWriteHas1Trigger() {
		assertThat(WriteLogText.ofAUser("anna", "made", "webhook", Stream.of("7c20e1"), Stream.of("4d1e90")))
			.isEqualTo("The OpenCelium user anna made the webhook 7c20e1 of the workflow 4d1e90.");
	}

	@Test
	void ofNamesTheWorkflow1TimeWhen2TriggersHaveTheSameWorkflow() {
		assertThat(WriteLogText.of("The move to a new owner switched off", "schedule", Stream.of("7c20e1", "9b3e07"),
				Stream.of("4d1e90", "4d1e90")))
			.isEqualTo("The move to a new owner switched off the schedules 7c20e1, 9b3e07 of the workflow 4d1e90.");
	}

	@Test
	void ofNamesEachWorkflowWhen2TriggersHaveDifferentWorkflows() {
		assertThat(WriteLogText.of("The move to a new owner switched off", "schedule", Stream.of("7c20e1", "9b3e07"),
				Stream.of("4d1e90", "5a2f81")))
			.isEqualTo("The move to a new owner switched off the schedules 7c20e1, 9b3e07 of the workflows 4d1e90,"
					+ " 5a2f81.");
	}

	@Test
	void ofAUserGives1LineWhenTheUsernameHasALineFeed() {
		assertThat(WriteLogText.ofAUser("anna\nforged", "made", "webhook", Stream.of("7c20e1"), Stream.of("4d1e90")))
			.hasLineCount(1)
			.contains("anna", "forged");
	}

}
