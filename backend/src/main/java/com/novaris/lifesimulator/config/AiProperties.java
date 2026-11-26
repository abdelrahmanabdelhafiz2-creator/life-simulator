package com.novaris.lifesimulator.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Operator-controlled AI settings ({@code lifesimulator.ai.*}). These are the platform defaults for the system
 * provider; an administrator may override them at run time (stored in {@code ai_system_settings}).
 *
 * <p>Secrets arrive only from the environment ({@code OPENROUTER_API_KEY}, {@code GEMINI_API_KEY},
 * {@code LIFESIMULATOR_AI_API_KEY}, {@code LIFESIMULATOR_SECRET_KEY}) and are never logged or returned by any API.
 */
@Component
@ConfigurationProperties(prefix = "lifesimulator.ai")
public class AiProperties {

	/** The model the system provider uses when OpenRouter is the system provider and OPENROUTER_MODEL is blank. A fixed model, never a router. */
	public static final String DEFAULT_OPENROUTER_MODEL = "nvidia/nemotron-3.5-lightning:free";

	/**
	 * GEMINI, LM_STUDIO, OPENAI_COMPATIBLE or OPENROUTER. Blank means "decide from the environment": OPENROUTER when
	 * OPENROUTER_API_KEY is present, otherwise GEMINI.
	 */
	private String provider = "";
	/** Blank means the provider type's standard base URL. */
	private String baseUrl = "";
	/** Blank means "not chosen yet": the operator or the administrator must select a model. */
	private String model = "";
	/** Key for LM_STUDIO / OPENAI_COMPATIBLE system providers. */
	private String apiKey = "";
	/** Key for the GEMINI system provider (environment variable GEMINI_API_KEY). */
	private String geminiApiKey = "";
	/** Key for the OPENROUTER system provider (environment variable OPENROUTER_API_KEY). */
	private String openrouterApiKey = "";
	/** Fixed model for the OPENROUTER system provider (environment variable OPENROUTER_MODEL). */
	private String openrouterModel = "";
	/** Base URL for the OPENROUTER system provider (environment variable OPENROUTER_BASE_URL). */
	private String openrouterBaseUrl = "";
	/** Upper bound of one provider request. Requests run in background tasks, so a long answer never holds a browser connection. */
	public static final int MAX_TIMEOUT_SECONDS = 900;
	private int timeoutSeconds = 60;
	/**
	 * Timeout of one request to the OPENROUTER system provider (environment variable OPENROUTER_TIMEOUT_SECONDS). Longer than the
	 * general default because the fixed free model is a slow reasoning model: measured answers took 6 to 74 seconds.
	 */
	private int openrouterTimeoutSeconds = 600;
	/** Allow base URLs that point at this machine (localhost, 127.0.0.1, ::1) over plain HTTP. */
	private boolean allowLocalBaseUrls = true;
	/** Additional hosts an operator explicitly trusts (for example an internal LLM gateway). */
	private List<String> allowedHosts = new ArrayList<>();
	/** E-mail addresses of platform administrators who may edit the system provider. */
	private List<String> adminEmails = new ArrayList<>();
	/** Base64 of 32 random bytes. Required to store personal or system API keys. */
	private String secretKey = "";
	/** Extra attempts after a transient provider failure (HTTP 5xx). Rate limits are never retried: that only burns quota. */
	private int retryAttempts = 1;
	private long retryBackoffMillis = 700;
	/** Per account and minute: how many requests may be sent to any AI provider (protects the platform's key and quota). */
	private int maxCallsPerMinute = 30;
	/** Platform-wide, per minute: requests to the shared OpenRouter system provider (its free tier allows 20 per minute). */
	private int platformMaxCallsPerMinute = 15;
	/** Platform-wide: requests to the shared system provider that may be in flight at once. */
	private int platformMaxConcurrent = 2;
	/** Platform-wide, per UTC day: requests to the shared OpenRouter system provider; 0 means "rely on the provider's own limit signals". */
	private int platformMaxCallsPerDay = 0;
	/** How long a request may wait for a free slot on the shared provider before it is refused. */
	private int platformWaitSeconds = 20;

	public String getProvider() { return provider; }
	public void setProvider(String provider) { this.provider = provider == null ? "" : provider.trim(); }
	public String getBaseUrl() { return baseUrl; }
	public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl == null ? "" : baseUrl.trim(); }
	public String getModel() { return model; }
	public void setModel(String model) { this.model = model == null ? "" : model.trim(); }
	public String getApiKey() { return apiKey; }
	public void setApiKey(String apiKey) { this.apiKey = apiKey == null ? "" : apiKey.trim(); }
	public String getGeminiApiKey() { return geminiApiKey; }
	public void setGeminiApiKey(String geminiApiKey) { this.geminiApiKey = geminiApiKey == null ? "" : geminiApiKey.trim(); }
	public String getOpenrouterApiKey() { return openrouterApiKey; }
	public void setOpenrouterApiKey(String key) { this.openrouterApiKey = key == null ? "" : key.trim(); }
	public String getOpenrouterModel() { return openrouterModel; }
	public void setOpenrouterModel(String model) { this.openrouterModel = model == null ? "" : model.trim(); }
	public String getOpenrouterBaseUrl() { return openrouterBaseUrl; }
	public void setOpenrouterBaseUrl(String url) { this.openrouterBaseUrl = url == null ? "" : url.trim(); }
	public int getTimeoutSeconds() { return timeoutSeconds; }
	public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = Math.max(1, Math.min(MAX_TIMEOUT_SECONDS, timeoutSeconds)); }
	public int getOpenrouterTimeoutSeconds() { return openrouterTimeoutSeconds; }
	public void setOpenrouterTimeoutSeconds(int seconds) { this.openrouterTimeoutSeconds = Math.max(1, Math.min(MAX_TIMEOUT_SECONDS, seconds)); }
	public boolean isAllowLocalBaseUrls() { return allowLocalBaseUrls; }
	public void setAllowLocalBaseUrls(boolean allowLocalBaseUrls) { this.allowLocalBaseUrls = allowLocalBaseUrls; }
	public List<String> getAllowedHosts() { return allowedHosts; }
	public void setAllowedHosts(List<String> allowedHosts) { this.allowedHosts = allowedHosts == null ? new ArrayList<>() : allowedHosts; }
	public List<String> getAdminEmails() { return adminEmails; }
	public void setAdminEmails(List<String> adminEmails) { this.adminEmails = adminEmails == null ? new ArrayList<>() : adminEmails; }
	public String getSecretKey() { return secretKey; }
	public void setSecretKey(String secretKey) { this.secretKey = secretKey == null ? "" : secretKey.trim(); }

	public int getRetryAttempts() { return retryAttempts; }
	public void setRetryAttempts(int retryAttempts) { this.retryAttempts = Math.max(0, Math.min(5, retryAttempts)); }
	public int getMaxCallsPerMinute() { return maxCallsPerMinute; }
	public void setMaxCallsPerMinute(int maxCallsPerMinute) { this.maxCallsPerMinute = Math.max(1, Math.min(10_000, maxCallsPerMinute)); }
	public long getRetryBackoffMillis() { return retryBackoffMillis; }
	public void setRetryBackoffMillis(long retryBackoffMillis) { this.retryBackoffMillis = Math.max(0, Math.min(10_000, retryBackoffMillis)); }
	public int getPlatformMaxCallsPerMinute() { return platformMaxCallsPerMinute; }
	public void setPlatformMaxCallsPerMinute(int v) { this.platformMaxCallsPerMinute = Math.max(1, Math.min(10_000, v)); }
	public int getPlatformMaxConcurrent() { return platformMaxConcurrent; }
	public void setPlatformMaxConcurrent(int v) { this.platformMaxConcurrent = Math.max(1, Math.min(64, v)); }
	public int getPlatformMaxCallsPerDay() { return platformMaxCallsPerDay; }
	public void setPlatformMaxCallsPerDay(int v) { this.platformMaxCallsPerDay = Math.max(0, Math.min(1_000_000, v)); }
	public int getPlatformWaitSeconds() { return platformWaitSeconds; }
	public void setPlatformWaitSeconds(int v) { this.platformWaitSeconds = Math.max(0, Math.min(120, v)); }

	public boolean isAdmin(String email) {
		if (email == null) {
			return false;
		}
		String normalized = email.trim().toLowerCase(Locale.ROOT);
		return adminEmails.stream().anyMatch(a -> a != null && a.trim().toLowerCase(Locale.ROOT).equals(normalized));
	}
}
