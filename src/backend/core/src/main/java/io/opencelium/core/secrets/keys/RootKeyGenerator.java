package io.opencelium.core.secrets.keys;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "root-key", propagate = false)
public final class RootKeyGenerator {

	private static final Log log = LogFactory.getLog(RootKeyGenerator.class);

	private final SecureRandom random;

	public RootKeyGenerator() {
		this(new SecureRandom());
	}

	RootKeyGenerator(SecureRandom random) {
		this.random = random;
	}

	public void write(Path file) throws IOException {
		generate(file).close();
	}

	RootKey generate(Path file) throws IOException {
		byte[] material = new byte[RootKey.LENGTH];
		random.nextBytes(material);
		byte[] encoded = Base64.getEncoder().encode(material);
		try {
			createOwnerOnly(file);
			try {
				Files.write(file, encoded, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
			}
			catch (IOException ex) {
				Files.deleteIfExists(file);
				throw ex;
			}
		}
		catch (IOException ex) {
			Arrays.fill(material, (byte) 0);
			throw ex;
		}
		finally {
			Arrays.fill(encoded, (byte) 0);
		}
		return new RootKey(RootKey.INITIAL_ID, RootKeySource.GENERATED, material);
	}

	/**
	 * The permissions come with the creation, so that no other user can read the file, not even for a moment. A file
	 * that exists is an error: a master key must never be replaced.
	 */
	private static void createOwnerOnly(Path file) throws IOException {
		try {
			Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
		}
		catch (UnsupportedOperationException ex) {
			// Not a POSIX file system (Windows): the file gets the directory's access rules.
			Files.createFile(file);
			log.warn("Cannot limit " + file + " to its owner on this file system; restrict access to it by hand.");
		}
	}

}
