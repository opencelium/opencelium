package io.opencelium.core.invoker.upload;

/**
 * 1 invoker file of an upload, in memory. The array is not copied and nobody changes it after the constructor. The text
 * of the record shows only the number of bytes, because the file can hold a credential.
 *
 * @param name    the file name as the OpenCelium user gave it, or the path of the entry in a ZIP file
 * @param content the bytes of the file. For an entry of a ZIP file that is larger than the largest value of the
 *                setting of the file size, only its first bytes: they are 1 byte more than that largest value. This
 *                is enough, because the invoker service refuses a file by its length, and these bytes are always
 *                longer than the limit of the setting. Thus core holds no large entry in memory.
 */
public record InvokerFile(String name, byte[] content) {

	@Override
	public String toString() {
		return "InvokerFile[bytes=" + content.length + "]";
	}

}
