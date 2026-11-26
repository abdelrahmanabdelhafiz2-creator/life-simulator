package com.novaris.lifesimulator.service.ai;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;

/**
 * Encrypts provider API keys at rest with AES-256-GCM. The key comes only from {@code LIFESIMULATOR_SECRET_KEY}
 * (Base64 of exactly 32 random bytes); nothing is generated or embedded in source. Each value gets a fresh random IV
 * and is bound to a context string (the owning account) as additional authenticated data, so a stored ciphertext
 * copied to another row or account does not decrypt.
 *
 * <p>Stored format: {@code v1:} + Base64(IV[12] || ciphertext || tag).
 */
@Component
public class SecretCipher {

	private static final String PREFIX = "v1:";
	private static final int IV_BYTES = 12;
	private static final int TAG_BITS = 128;

	private final SecretKeySpec key;
	private final SecureRandom random = new SecureRandom();

	public SecretCipher(AiProperties properties) {
		String configured = properties.getSecretKey();
		if (configured == null || configured.isBlank()) {
			this.key = null;
			return;
		}
		byte[] raw;
		try {
			raw = Base64.getDecoder().decode(configured.trim());
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException("LIFESIMULATOR_SECRET_KEY must be Base64 of exactly 32 bytes.");
		}
		if (raw.length != 32) {
			throw new IllegalStateException("LIFESIMULATOR_SECRET_KEY must be Base64 of exactly 32 bytes.");
		}
		this.key = new SecretKeySpec(raw, "AES");
	}

	public boolean isAvailable() {
		return key != null;
	}

	public String encrypt(String plain, String context) {
		requireKey();
		try {
			byte[] iv = new byte[IV_BYTES];
			random.nextBytes(iv);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
			cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
			byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
			byte[] out = new byte[iv.length + sealed.length];
			System.arraycopy(iv, 0, out, 0, iv.length);
			System.arraycopy(sealed, 0, out, iv.length, sealed.length);
			return PREFIX + Base64.getEncoder().encodeToString(out);
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("Encryption failed.");
		}
	}

	public String decrypt(String stored, String context) {
		requireKey();
		if (stored == null || !stored.startsWith(PREFIX)) {
			throw new LlmException(Failure.NOT_CONFIGURED, "The stored credential has an unknown format. Enter the API key again.");
		}
		try {
			byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
			if (all.length <= IV_BYTES) {
				throw new GeneralSecurityException("too short");
			}
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
			cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
			return new String(cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8);
		}
		catch (GeneralSecurityException | IllegalArgumentException e) {
			throw new LlmException(Failure.NOT_CONFIGURED,
					"The stored credential cannot be decrypted (the server key changed). Enter the API key again.");
		}
	}

	private void requireKey() {
		if (key == null) {
			throw new LlmException(Failure.NOT_CONFIGURED,
					"Storing API keys is disabled because LIFESIMULATOR_SECRET_KEY is not configured on the server.");
		}
	}
}
