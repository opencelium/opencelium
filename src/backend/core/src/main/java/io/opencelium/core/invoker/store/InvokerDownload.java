package io.opencelium.core.invoker.store;

import java.util.List;

/**
 * What a download finds. The service finds each invoker of a download before it gives the result, so that a result
 * with files stands for invokers that exist and a download names no file of an unknown invoker key. The text of a
 * result shows no invoker name and no value of an invoker, because a log line can show it and a name can hold a value
 * of the file.
 */
sealed interface InvokerDownload {

	/**
	 * The download is 1 invoker.
	 *
	 * @param file the file of the invoker, with its model
	 */
	record Single(DownloadFile file) implements InvokerDownload {
	}

	/**
	 * The download is 2 or more invokers. The files are a sequence in the order of the entries of the ZIP file, and the
	 * sequence reads the model of an invoker only when it reaches the file of that invoker, so that only 1 model is in
	 * memory at a time. Each pass over the sequence reads the invokers again. A read that fails, for example because
	 * the invoker is gone, stops the pass with an exception.
	 *
	 * @param files the files in the order of the entries, each with a file name that no other file has, not
	 *              case-sensitive
	 */
	record Many(Iterable<DownloadFile> files) implements InvokerDownload {

		@Override
		public String toString() {
			return "Many[files=present]";
		}

	}

	/**
	 * The download names invoker keys that no invoker of the OpenCelium user has.
	 *
	 * @param keys the unknown invoker keys, each 1 time, in the order of the request
	 */
	record NotFound(List<String> keys) implements InvokerDownload {

		public NotFound {
			keys = List.copyOf(keys);
		}

	}

	/** The download is of each invoker of the OpenCelium user, and the OpenCelium user has none. */
	record NoInvokers() implements InvokerDownload {
	}

}
