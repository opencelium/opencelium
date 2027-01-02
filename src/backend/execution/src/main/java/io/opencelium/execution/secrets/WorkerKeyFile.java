package io.opencelium.execution.secrets;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import javax.crypto.KEM;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.host.DataDirectory;
import io.opencelium.execution.host.PrivateFiles;

public final class WorkerKeyFile {

	private static final Log log = LogFactory.getLog(WorkerKeyFile.class);

	private static final String FILE_NAME = "worker.keys";

	private static final int KEYS = 4;

	private final Path file;

	public WorkerKeyFile(Path dataDirectory) {
		this.file = dataDirectory.resolve(FILE_NAME);
	}

	public WorkerKeys loadOrCreate() {
		try {
			// Not "exists": when the file system cannot tell, new keys would replace the ones that identify the worker.
			return Files.notExists(file) ? create() : load();
		}
		catch (IOException ex) {
			throw refusal("The key file " + file + " of the worker cannot be read or written: " + ex, ex);
		}
		catch (GeneralSecurityException | IllegalArgumentException damaged) {
			// Without the cause: its text can hold a part of a key.
			throw refusal("The key file " + file + " of the worker is damaged.", null);
		}
	}

	private WorkerKeys create() throws IOException {
		WorkerKeys keys = WorkerKeys.generate();
		byte[] content = contentOf(keys);
		try {
			PrivateFiles.replace(file, content);
		}
		finally {
			Arrays.fill(content, (byte) 0);
		}
		if (!PrivateFiles.hideFromOtherUsers(file)) {
			log.warn("Cannot limit " + file + " to its owner on this file system; restrict access to it by hand.");
		}
		return keys;
	}

	private WorkerKeys load() throws IOException, GeneralSecurityException {
		PrivateFiles.hideFromOtherUsers(file);
		byte[] content = Files.readAllBytes(file);
		List<byte[]> encoded = new ArrayList<>();
		try {
			int start = 0;
			for (int end = 0; end < content.length; end++) {
				if (content[end] == '\n') {
					byte[] line = Arrays.copyOfRange(content, start, end);
					try {
						encoded.add(Base64.getDecoder().decode(line));
					}
					finally {
						Arrays.fill(line, (byte) 0);
					}
					start = end + 1;
				}
			}
			// A file that was cut off has no line feed at its end.
			if (encoded.size() != KEYS || start != content.length) {
				throw new InvalidKeyException("The file does not have 1 line for each key.");
			}
			WorkerKeys keys = new WorkerKeys(pairOf(WorkerKeys.ENCRYPTION, encoded.get(0), encoded.get(1)),
					pairOf(WorkerKeys.SIGNATURE, encoded.get(2), encoded.get(3)));
			if (!fit(keys)) {
				throw new InvalidKeyException("A private key does not fit its public key.");
			}
			return keys;
		}
		finally {
			Arrays.fill(content, (byte) 0);
			encoded.forEach(key -> Arrays.fill(key, (byte) 0));
		}
	}

	private static KeyPair pairOf(String algorithm, byte[] privateKey, byte[] publicKey)
			throws GeneralSecurityException {
		KeyFactory factory = KeyFactory.getInstance(algorithm);
		return new KeyPair(factory.generatePublic(new X509EncodedKeySpec(publicKey)),
				factory.generatePrivate(new PKCS8EncodedKeySpec(privateKey)));
	}

	/// A changed character can leave a text that is still a key. Then core would ignore the worker without an error.
	private static boolean fit(WorkerKeys keys) throws GeneralSecurityException {
		byte[] probe = {};
		Signature check = Signature.getInstance(WorkerKeys.SIGNATURE);
		check.initVerify(keys.signature().getPublic());
		check.update(probe);
		KEM kem = KEM.getInstance("DHKEM");
		KEM.Encapsulated sent = kem.newEncapsulator(keys.encryption().getPublic()).encapsulate();
		byte[] received = kem.newDecapsulator(keys.encryption().getPrivate())
			.decapsulate(sent.encapsulation())
			.getEncoded();
		return check.verify(keys.sign(probe)) && Arrays.equals(received, sent.key().getEncoded());
	}

	private static byte[] contentOf(WorkerKeys keys) {
		List<byte[]> lines = new ArrayList<>();
		try {
			for (Key key : List.of(keys.encryption().getPrivate(), keys.encryption().getPublic(),
					keys.signature().getPrivate(), keys.signature().getPublic())) {
				byte[] encoded = key.getEncoded();
				try {
					lines.add(Base64.getEncoder().encode(encoded));
				}
				finally {
					Arrays.fill(encoded, (byte) 0);
				}
			}
			// 1 array of the exact size, because a buffer that grows leaves copies of the keys behind.
			ByteBuffer content = ByteBuffer.allocate(lines.stream().mapToInt(line -> line.length + 1).sum());
			lines.forEach(line -> content.put(line).put((byte) '\n'));
			return content.array();
		}
		finally {
			lines.forEach(line -> Arrays.fill(line, (byte) 0));
		}
	}

	private static BootstrapPropertyException refusal(String message, @Nullable Throwable cause) {
		return new BootstrapPropertyException(DataDirectory.PROPERTY, message,
				"Give the system user of the worker access to the file, or restore the file from a backup. With a new"
						+ " data directory, the worker makes new keys: it is then a new worker, which an admin must add.",
				cause);
	}

}
