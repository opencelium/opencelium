package io.opencelium.core.invoker.upload;

public record InvokerFile(String name, byte[] content) {

	/** Without the name: a log line can show this text, and a name can hold a value of the file. */
	@Override
	public String toString() {
		return "InvokerFile[bytes=" + content.length + "]";
	}

}
