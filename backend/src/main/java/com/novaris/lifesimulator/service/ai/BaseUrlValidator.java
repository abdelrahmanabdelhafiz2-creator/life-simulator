package com.novaris.lifesimulator.service.ai;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;

/**
 * SSRF protection for provider base URLs. A user can type any URL into the personal provider settings, and the server
 * will call it, so the URL must not be able to reach internal infrastructure.
 *
 * <ul>
 * <li>Only {@code http} and {@code https}; no credentials in the URL, no query string, no fragment.</li>
 * <li>Every address the host resolves to is checked. Private (RFC 1918), link-local (including the cloud metadata
 * address 169.254.169.254), carrier-grade NAT, unique-local IPv6, wildcard and multicast addresses are refused.</li>
 * <li>Loopback (localhost, 127.0.0.0/8, ::1) is allowed for local development (LM Studio) unless the operator turns
 * it off with {@code lifesimulator.ai.allow-local-base-urls=false}. Plain {@code http} is accepted only there.</li>
 * <li>Everything else must use {@code https}. An operator may list trusted internal hosts in
 * {@code lifesimulator.ai.allowed-hosts}.</li>
 * </ul>
 *
 * <p>The check runs when settings are saved and again right before every call. Redirects are disabled in
 * {@link LlmHttp}. A DNS answer that changes between this check and the connection (DNS rebinding) cannot be excluded
 * by the JDK client; the second check shortens that window and is documented as a residual risk.
 */
@Component
public class BaseUrlValidator {

	private final AiProperties properties;

	public BaseUrlValidator(AiProperties properties) {
		this.properties = properties;
	}

	/** Returns the normalized base URL (no trailing slash) or throws {@link LlmException} with {@code BLOCKED_URL}. */
	public String validate(String raw) {
		if (raw == null || raw.isBlank()) {
			throw blocked("A base URL is required.");
		}
		String text = raw.trim();
		if (text.length() > 500) {
			throw blocked("The base URL is too long.");
		}
		URI uri;
		try {
			uri = URI.create(text);
		}
		catch (IllegalArgumentException e) {
			throw blocked("The base URL is not a valid URL.");
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (!scheme.equals("http") && !scheme.equals("https")) {
			throw blocked("Only http and https base URLs are allowed.");
		}
		String host = uri.getHost();
		if (host == null || host.isBlank()) {
			throw blocked("The base URL must contain a host name.");
		}
		if (uri.getUserInfo() != null) {
			throw blocked("The base URL must not contain credentials.");
		}
		if (uri.getQuery() != null || uri.getFragment() != null) {
			throw blocked("The base URL must not contain a query string or fragment.");
		}
		if (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535)) {
			throw blocked("The base URL has an invalid port.");
		}

		boolean trustedHost = properties.getAllowedHosts().stream()
				.anyMatch(h -> h != null && h.trim().equalsIgnoreCase(host));
		InetAddress[] addresses;
		try {
			addresses = InetAddress.getAllByName(host);
		}
		catch (UnknownHostException e) {
			throw blocked("The host name of the base URL cannot be resolved.");
		}
		boolean allLoopback = true;
		for (InetAddress address : addresses) {
			InetAddress effective = unmap(address);
			boolean loopback = effective.isLoopbackAddress();
			if (!loopback) {
				allLoopback = false;
			}
			if (trustedHost) {
				continue;
			}
			if (loopback) {
				if (!properties.isAllowLocalBaseUrls()) {
					throw blocked("Local addresses are not allowed on this server.");
				}
				continue;
			}
			if (isInternal(effective)) {
				throw blocked("The base URL points at a private or internal network address, which is not allowed.");
			}
		}
		if (scheme.equals("http") && !trustedHost && !(allLoopback && properties.isAllowLocalBaseUrls())) {
			throw blocked("External base URLs must use https.");
		}
		String normalized = text;
		while (normalized.endsWith("/")) {
			normalized = normalized.substring(0, normalized.length() - 1);
		}
		return normalized;
	}

	private static InetAddress unmap(InetAddress address) {
		if (address instanceof Inet6Address v6) {
			byte[] b = v6.getAddress();
			boolean mapped = true;
			for (int i = 0; i < 10; i++) {
				if (b[i] != 0) {
					mapped = false;
				}
			}
			if (mapped && b[10] == (byte) 0xff && b[11] == (byte) 0xff) {
				try {
					return InetAddress.getByAddress(new byte[] {b[12], b[13], b[14], b[15]});
				}
				catch (UnknownHostException e) {
					return address;
				}
			}
		}
		return address;
	}

	private static boolean isInternal(InetAddress address) {
		if (address.isAnyLocalAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()
				|| address.isMulticastAddress()) {
			return true;
		}
		byte[] b = address.getAddress();
		if (address instanceof Inet4Address) {
			int first = b[0] & 0xff;
			int second = b[1] & 0xff;
			return first == 0 // "this network"
					|| (first == 100 && second >= 64 && second <= 127) // carrier-grade NAT
					|| (first == 192 && second == 0 && (b[2] & 0xff) == 0) // IETF protocol assignments
					|| first >= 240; // reserved and broadcast
		}
		return (b[0] & 0xfe) == 0xfc; // unique-local IPv6 (fc00::/7)
	}

	private static LlmException blocked(String message) {
		return new LlmException(Failure.BLOCKED_URL, message);
	}
}
