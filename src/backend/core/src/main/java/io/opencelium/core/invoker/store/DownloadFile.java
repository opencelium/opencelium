package io.opencelium.core.invoker.store;

import io.opencelium.common.invoker.Invoker;

/**
 * 1 file of a download: the file name that the file has in the download, and the model of the invoker for its content.
 * The text of the value shows no file name and no model, because a log line can show it and the invoker name in the
 * file name can hold a value of the file.
 *
 * @param fileName the file name in the form of {@link DownloadFileNames}
 * @param invoker  the invoker model
 */
record DownloadFile(String fileName, Invoker invoker) {

	@Override
	public String toString() {
		return "DownloadFile[invoker=present]";
	}

}
