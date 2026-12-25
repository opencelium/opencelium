package io.opencelium.core.testsupport.fake;

import java.util.List;

import com.mongodb.internal.dns.JndiDnsClient;
import com.mongodb.spi.dns.DnsClient;
import com.mongodb.spi.dns.DnsClientProvider;
import com.mongodb.spi.dns.DnsException;
import com.mongodb.spi.dns.DnsWithResponseCodeException;

/**
 * The DNS client of the MongoDB driver in the tests: a lookup for {@link #FAILING_HOST} fails as a DNS server failure
 * would, a lookup for {@link #UNKNOWN_HOST} finds no such name, a lookup for {@link #HOSTILE_HOST} gives a record
 * with a control character, and every other lookup goes to the driver's own JNDI client, so a real
 * {@code mongodb+srv} server still works. The driver finds the provider through {@code META-INF/services} in the test
 * resources.
 * <p>
 * The first two hosts fail at different places: the driver reads the TXT record while it parses a {@code mongodb+srv}
 * URI. A server failure there stops the parse, but an unknown name does not, and then the SRV lookup of the client
 * fails. Neither asks the network, whose DNS server can answer an unknown name with one or the other.
 */
public final class FailingDnsClientProvider implements DnsClientProvider {

	/** A reserved name for which each lookup fails with an error of the DNS server. */
	public static final String FAILING_HOST = "dns-fails.opencelium.invalid";

	/** A reserved name for which each lookup answers that the name does not exist. */
	public static final String UNKNOWN_HOST = "dns-unknown.opencelium.invalid";

	/** A reserved name whose record is an option that the driver does not permit there, with an escape sequence. */
	public static final String HOSTILE_HOST = "dns-hostile.opencelium.invalid";

	private static final String HOSTILE_RECORD = "\u001B[2J=1";

	/** The DNS response code of a name that does not exist (NXDOMAIN). */
	private static final int NO_SUCH_NAME = 3;

	@Override
	public DnsClient create() {
		DnsClient real = new JndiDnsClient();
		return (name, type) -> {
			if (name.endsWith(FAILING_HOST)) {
				throw new DnsException("the test DNS server fails for " + name, null);
			}
			if (name.endsWith(UNKNOWN_HOST)) {
				throw new DnsWithResponseCodeException("the test DNS server does not know " + name, NO_SUCH_NAME, null);
			}
			if (name.endsWith(HOSTILE_HOST)) {
				return List.of(HOSTILE_RECORD);
			}
			return real.getResourceRecordData(name, type);
		};
	}

}
