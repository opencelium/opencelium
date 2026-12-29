package io.opencelium.core.invoker.model;

public record CheckError(Integer line, String path, CheckErrorCode code) {

	public static CheckError ofFile(CheckErrorCode code) {
		return new CheckError(null, null, code);
	}

}
