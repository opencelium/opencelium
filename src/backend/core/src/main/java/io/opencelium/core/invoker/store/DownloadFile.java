package io.opencelium.core.invoker.store;

import io.opencelium.common.invoker.Invoker;

record DownloadFile(String fileName, Invoker invoker) {

	static final String EXTENSION = ".xml";

	/** Without the file name and the model: a log line can show this text, and both can hold a value of the file. */
	@Override
	public String toString() {
		return "DownloadFile[invoker=present]";
	}

}
