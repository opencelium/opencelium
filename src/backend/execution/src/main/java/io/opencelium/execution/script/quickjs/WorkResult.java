package io.opencelium.execution.script.quickjs;

sealed interface WorkResult<T> {

	record Done<T>(T value) implements WorkResult<T> {

	}

	record AboveTime<T>() implements WorkResult<T> {

	}

	record NotStarted<T>() implements WorkResult<T> {

	}

}
