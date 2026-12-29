package io.opencelium.core.invoker.store;

import java.util.List;

sealed interface InvokerDownload {

	record Single(DownloadFile file) implements InvokerDownload {
	}

	/**
	 * The files come 1 at a time, so that only 1 invoker model is in memory. Each pass reads the invokers again, and a
	 * read that fails stops the pass with an exception.
	 */
	record Many(Iterable<DownloadFile> files) implements InvokerDownload {

		@Override
		public String toString() {
			return "Many[files=present]";
		}

	}

	record NotFound(List<String> keys) implements InvokerDownload {

		public NotFound {
			keys = List.copyOf(keys);
		}

	}

	record NoInvokers() implements InvokerDownload {
	}

}
