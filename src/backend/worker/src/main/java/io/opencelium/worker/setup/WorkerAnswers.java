package io.opencelium.worker.setup;

import java.util.List;
import java.util.Objects;

import io.opencelium.startup.setup.steps.SetupAnswers;
import io.opencelium.startup.setup.values.Answer;
import io.opencelium.startup.setup.values.ValueSource;

public final class WorkerAnswers extends SetupAnswers {

	private String name;

	WorkerAnswers(ValueSource values) {
		super(values);
	}

	String name() {
		return Objects.requireNonNull(name, "The worker step did not run.");
	}

	void setName(String name) {
		this.name = name;
	}

	/// Replaces the empty answer: no file gets the property, so the worker uses the CA certificates of Java.
	void useCaCertificatesOfJava(String question) {
		add(Answer.inNoFile(question, "the CA certificates of Java", List.of()));
	}

}
