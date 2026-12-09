package io.opencelium.core.invoker;

/**
 * 1 invoker file of an upload, in memory. The array is not copied and nobody changes it after the constructor. The text
 * of the record shows only the number of bytes, because the file can hold a credential.
 *
 * @param name    the file name as the OpenCelium user gave it
 * @param content the bytes of the file
 */
record InvokerFile(String name, byte[] content) {

	@Override
	public String toString() {
		return "InvokerFile[bytes=" + content.length + "]";
	}

}
