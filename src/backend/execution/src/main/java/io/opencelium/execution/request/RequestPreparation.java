package io.opencelium.execution.request;

public sealed interface RequestPreparation {

	record Prepared(PreparedRequest request) implements RequestPreparation {

	}

	record NoAddress() implements RequestPreparation {

	}

	record NewAddress(RequestAddress address) implements RequestPreparation {

	}

}
